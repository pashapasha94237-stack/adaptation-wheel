package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.MetaServer;
import ru.pasha.adaptationwheel.server.MovementAdaptations;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class EnvironmentFollowupAuditGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger(EnvironmentFollowupAuditGameTests.class);

    @GameTest(template = "empty", batch = "followup_environment", timeoutTicks = 40)
    public static void borderCornerCrossReturnsInsideBothFaces(GameTestHelper h) {
        var level = h.getLevel();
        var player = wearer(level, "BorderAudit", MetaMechanic.BORDER, 4);
        var border = level.getWorldBorder();
        var settings = border.createSettings();
        var base = h.absolutePos(new BlockPos(1, 8, 1));
        double east = base.getX() + 0.5;
        double south = base.getZ() + 0.5;
        int y = level.getMaxBuildHeight() - 10;
        var exit = BlockPos.containing(east + 4, y, south - 3);
        var partialReturn = BlockPos.containing(east - 4, y, south + 2);
        var cornerReturn = BlockPos.containing(east - 4, y, south - 4);
        var landings = List.of(exit, partialReturn, cornerReturn);
        for (var landing : landings) {
            h.assertTrue(level.getBlockState(landing.below()).isAir()
                            && level.getBlockState(landing).isAir() && level.getBlockState(landing.above()).isAir(),
                    "Test setup requires clear landing columns");
        }

        try {
            for (var landing : landings) level.setBlock(landing.below(), Blocks.STONE.defaultBlockState(), 2);
            border.setCenter(east - 16, south - 16);
            border.setSize(32);
            player.setPos(east - 1, y, south - 3);
            h.assertTrue(MetaServer.full(player, MetaMechanic.BORDER) && !MetaServer.outside(player),
                    "Test setup requires a fully adapted player starting inside the border");

            MetaServer.cross(player);
            var meta = MetaServer.meta(player);
            h.assertTrue(player.blockPosition().equals(exit) && MetaServer.outside(player) && meta.getBoolean("Outside"),
                    "The outward crossing must reach the east platform and set Outside");

            // Move around the corner before attempting the return. The east face is still the nearest face.
            player.setPos(east + 1, y, south + 2);
            player.tickCount += 20;
            h.assertTrue(MetaServer.outside(player) && meta.getBoolean("Outside"),
                    "The return must start outside both faces with Outside still set");

            MetaServer.cross(player);
            boolean outside = MetaServer.outside(player);
            boolean marked = meta.getBoolean("Outside");
            LOGGER.info("ENVIRONMENT AUDIT border return position={} distance={} outside={} Outside={}",
                    player.position(), MetaServer.distanceToBorder(player), outside, marked);
            h.assertTrue(player.blockPosition().equals(cornerReturn) && !outside && !marked,
                    "Corner return must land inside both faces and clear Outside");
        } finally {
            border.applySettings(settings);
            for (var landing : landings) level.setBlock(landing.below(), Blocks.AIR.defaultBlockState(), 2);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "audit_nether_water_replace", timeoutTicks = 120)
    public static void permanentSourceSurvivesEarlierWaterDeadline(GameTestHelper h) {
        var server = h.getLevel().getServer();
        var nether = server.getLevel(Level.NETHER);
        if (nether == null) {
            h.fail("Test setup requires the Nether");
            return;
        }

        var pos = new BlockPos(180, 200, 4);
        var walls = List.of(pos.below(), pos.north(), pos.south(), pos.east(), pos.west());
        var chunk = new ChunkPos(pos);
        var temporaryOwner = wearer(nether, "TempWaterAudit", MetaMechanic.NETHER_WATER, 1);
        var permanentOwner = wearer(nether, "NewWaterAudit", MetaMechanic.NETHER_WATER, 4);
        var waterBucket = (BucketItem) Items.WATER_BUCKET;
        boolean wasForced = nether.getForcedChunks().contains(chunk.toLong());
        h.assertTrue(nether.getBlockState(pos).isAir() && !MovementAdaptations.pending(nether.dimension(), pos),
                "Test needs an empty, untracked cell");
        for (var wall : walls) h.assertTrue(nether.getBlockState(wall).isAir(), "Test needs space for the basin walls");

        Runnable cleanup = () -> {
            try {
                MovementAdaptations.cancel(server, nether.dimension(), pos);
                nether.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                for (var wall : walls) nether.setBlock(wall, Blocks.AIR.defaultBlockState(), 2);
            } finally {
                if (!wasForced) nether.setChunkForced(chunk.x, chunk.z, false);
            }
        };

        boolean awaitingExpiry = false;
        try {
            if (!wasForced) nether.setChunkForced(chunk.x, chunk.z, true);
            for (var wall : walls) nether.setBlock(wall, Blocks.STONE.defaultBlockState(), 2);
            h.assertTrue(waterBucket.emptyContents(temporaryOwner, nether, pos, null, new ItemStack(waterBucket))
                            && nether.getFluidState(pos).isSource()
                            && MovementAdaptations.pending(nether.dimension(), pos),
                    "A stage I bucket must set a temporary source");
            permanentOwner.setPos(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
            permanentOwner.setXRot(90);
            permanentOwner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            var pickup = Items.BUCKET.use(nether, permanentOwner, InteractionHand.MAIN_HAND);
            h.assertTrue(pickup.getObject().is(Items.WATER_BUCKET) && nether.getBlockState(pos).isAir(),
                    "A second player must be able to collect the original source");
            h.assertTrue(waterBucket.emptyContents(permanentOwner, nether, pos, null, new ItemStack(waterBucket))
                            && nether.getFluidState(pos).isSource()
                            && !MovementAdaptations.pending(nether.dimension(), pos),
                    "The new stage IV source must have no timer");

            h.runAfterDelay(80, () -> {
                try {
                    boolean source = nether.getFluidState(pos).isSource();
                    boolean pending = MovementAdaptations.pending(nether.dimension(), pos);
                    LOGGER.info("NETHER WATER REPLACE AUDIT stageIV sourceAfterOldDeadline={} timerPending={}", source, pending);
                    h.assertTrue(source && !pending, "The new stage IV source must survive the old water's deadline");
                } finally {
                    cleanup.run();
                }
                h.succeed();
            });
            awaitingExpiry = true;
        } finally {
            if (!awaitingExpiry) cleanup.run();
        }
    }

    @GameTest(template = "empty", batch = "followup_environment", timeoutTicks = 120)
    public static void netherWaterBucketPickupCancelsTimerWithoutExposure(GameTestHelper h) throws ReflectiveOperationException {
        var server = h.getLevel().getServer();
        var nether = server.getLevel(Level.NETHER);
        if (nether == null) {
            h.fail("Test setup requires the Nether");
            return;
        }
        // A separate one-block basin above the Nether roof, following the MovementGameTests water fixture.
        var pos = new BlockPos(148, 200, 4);
        var stale = pos.south(3);
        var walls = List.of(pos.below(), pos.north(), pos.south(), pos.east(), pos.west());
        var player = wearer(nether, "BucketAudit", MetaMechanic.NETHER_WATER, 1);
        var state = AdaptationEvents.state(player);
        var key = MetaMechanic.NETHER_WATER.key;
        var chunk = new ChunkPos(pos);
        var owners = playersByUuid(server.getPlayerList());
        boolean wasForced = nether.getForcedChunks().contains(chunk.toLong());
        for (var cell : List.of(pos, stale)) {
            h.assertTrue(nether.getBlockState(cell).isAir() && !MovementAdaptations.pending(nether.dimension(), cell),
                    "Test setup requires empty, untracked water cells");
        }
        for (var wall : walls) {
            h.assertTrue(nether.getBlockState(wall).is(Blocks.AIR), "Test setup requires space for the basin walls");
        }

        Runnable cleanup = () -> {
            owners.remove(player.getUUID(), player);
            try {
                MovementAdaptations.cancel(server, nether.dimension(), pos);
                MovementAdaptations.cancel(server, nether.dimension(), stale);
                nether.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                for (var wall : walls) nether.setBlock(wall, Blocks.AIR.defaultBlockState(), 2);
            } finally {
                if (!wasForced) nether.setChunkForced(chunk.x, chunk.z, false);
            }
        };
        boolean awaitingExpiry = false;
        try {
            if (!wasForced) nether.setChunkForced(chunk.x, chunk.z, true);
            for (var wall : walls) nether.setBlock(wall, Blocks.STONE.defaultBlockState(), 2);
            var waterBucket = (BucketItem) Items.WATER_BUCKET;
            h.assertTrue(waterBucket.emptyContents(player, nether, pos, null, new ItemStack(waterBucket))
                            && nether.getFluidState(pos).isSource() && nether.getFluidState(pos).is(FluidTags.WATER)
                            && MovementAdaptations.pending(nether.dimension(), pos),
                    "Real bucket placement must leave a timed water source at stage I");

            player.setPos(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            player.setXRot(-90);
            var miss = Items.BUCKET.use(nether, player, InteractionHand.MAIN_HAND);
            h.assertTrue(!miss.getResult().consumesAction() && MovementAdaptations.pending(nether.dimension(), pos),
                    "A missed bucket use must leave the live timer in place");
            player.setXRot(90);
            var pickup = Items.BUCKET.use(nether, player, InteractionHand.MAIN_HAND);
            boolean filled = pickup.getObject().is(Items.WATER_BUCKET);
            boolean airAfterPickup = nether.getBlockState(pos).isAir();
            boolean timerAfterPickup = MovementAdaptations.pending(nether.dimension(), pos);
            boolean adaptingAfterPickup = state.pending().containsKey(key);
            LOGGER.info("ENVIRONMENT AUDIT nether water pickup result={} filled={} air={} timerPending={} adapting={}",
                    pickup.getResult(), filled, airAfterPickup, timerAfterPickup, adaptingAfterPickup);
            h.assertTrue(pickup.getResult().consumesAction() && filled && airAfterPickup,
                    "Manual bucket use must return a water bucket and remove the source");
            h.assertTrue(!timerAfterPickup && !adaptingAfterPickup,
                    "A successful pickup must cancel the timer immediately without starting the next stage");

            // Expiry resolves the owner by UUID. Leave the fixture out of the ticked player list and world entities.
            h.assertTrue(owners.putIfAbsent(player.getUUID(), player) == null
                            && server.getPlayerList().getPlayer(player.getUUID()) == player,
                    "The timer must be able to resolve the test player by UUID");
            h.assertTrue(MovementAdaptations.track(server, nether.dimension(), stale, player.getUUID(),
                            MovementAdaptations.clock(server) + MovementAdaptations.waterTicks(1)),
                    "Test setup must be able to reproduce an older save's timer with no source");
            h.runAfterDelay(MovementAdaptations.waterTicks(1) + 10, () -> {
                try {
                    boolean air = nether.getBlockState(pos).isAir();
                    boolean timerPending = MovementAdaptations.pending(nether.dimension(), pos);
                    boolean adapting = state.pending().containsKey(key);
                    int stage = state.stage(key);
                    LOGGER.info("ENVIRONMENT AUDIT nether water expiry air={} timerPending={} stage={} adapting={}",
                            air, timerPending, stage, adapting);
                    h.assertTrue(air && !timerPending, "The collected source must remain gone past its old deadline");
                    h.assertTrue(!MovementAdaptations.pending(nether.dimension(), stale),
                            "The server must discard the older timer for the empty cell");
                    h.assertTrue(stage == 1 && !adapting,
                            "Neither a pickup nor a timer without a source may start adaptation toward stage II");
                } finally {
                    cleanup.run();
                }
                h.succeed();
            });
            awaitingExpiry = true;
        } finally {
            if (!awaitingExpiry) cleanup.run();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, ServerPlayer> playersByUuid(PlayerList players) throws ReflectiveOperationException {
        var field = PlayerList.class.getDeclaredField("playersByUUID");
        field.setAccessible(true);
        return (Map<UUID, ServerPlayer>) field.get(players);
    }

    private static ServerPlayer wearer(ServerLevel level, String name, MetaMechanic mechanic, int stage) {
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        AdaptationEvents.state(player).setStage(mechanic.key, stage, AdaptationProfile.ENVIRONMENT);
        return player;
    }
}
