package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.DarknessLight;
import ru.pasha.adaptationwheel.server.MetaServer;
import ru.pasha.adaptationwheel.server.MovementAdaptations;
import ru.pasha.adaptationwheel.server.TravelAdaptations;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** World interactions reported against 4.52.4. Weather, spawner and border fixtures own their batches. */
@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WorldUtilityRegressionGameTests {
    private static final String BATCH = "world_utility_recheck";

    @GameTest(template = "empty", batch = BATCH)
    public static void fullCobwebAdaptationPreservesMomentum(GameTestHelper h) {
        var level = h.getLevel();
        var pos = high(h);
        var web = Blocks.COBWEB.defaultBlockState();
        h.assertTrue(level.getBlockState(pos).isAir(), "Need an empty movement lane");
        var air = wearer(level, "AirMotion", MetaMechanic.STICKY, 4);
        var full = wearer(level, "FullWeb", MetaMechanic.STICKY, 4);
        var off = wearer(level, "OffWeb", MetaMechanic.STICKY, 4);
        AdaptationEvents.state(off).setCategoryEnabled(MetaMechanic.STICKY.key, false);
        var airSteps = steps(air, pos);
        try {
            level.setBlock(pos, web, 2);
            var fullSteps = steps(full, pos);
            var offSteps = steps(off, pos);
            h.assertTrue(airSteps.matches(1, 1, 1), "Air must carry the impulse through both steps: " + airSteps);
            h.assertTrue(offSteps.matches(.25, 0, 0), "Disabled wheel must give vanilla web motion: " + offSteps);
            h.assertTrue(fullSteps.matches(1, 1, 1), "Stage IV must preserve both steps and the impulse: " + fullSteps);
        } finally {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
        h.succeed();
    }

    private record Steps(double first, double speedAfterFirst, double second) {
        boolean matches(double a, double v, double b) {
            return Math.abs(first - a) < 1e-5 && Math.abs(speedAfterFirst - v) < 1e-5 && Math.abs(second - b) < 1e-5;
        }
    }

    private static Steps steps(ServerPlayer p, BlockPos pos) {
        p.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        // A zero move runs vanilla's block-inside callbacks once before the sampled impulse.
        p.move(MoverType.SELF, Vec3.ZERO);
        p.setDeltaMovement(1, 0, 0);
        double start = p.getX();
        p.move(MoverType.SELF, p.getDeltaMovement());
        double next = p.getX(), speed = p.getDeltaMovement().x;
        p.move(MoverType.SELF, p.getDeltaMovement());
        return new Steps(next - start, speed, p.getX() - next);
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void sixteenIdleFurnacesDoNotDisplaceAWorkingFurnace(GameTestHelper h) {
        var level = h.getLevel();
        var base = high(h);
        var target = base.east(6);
        var p = wearer(level, "SmeltCap", MetaMechanic.SMELTING, 4);
        p.setPos(base.getX() + .5, base.getY() + .5, base.getZ() + .5);
        var placed = new ArrayList<BlockPos>();
        try {
            var furnace = placeFurnace(h, target, placed);
            furnace.setItem(0, new ItemStack(Items.RAW_IRON, 4));
            furnace.setItem(1, new ItemStack(Items.COAL));
            for (int i = 0; i < 16; i++) placeFurnace(h, base.offset(i % 4 - 2, -2, i / 4 - 2), placed);
            h.assertTrue(target.distToCenterSqr(p.position()) == 36, "Active furnace must be exactly six blocks away");
            AbstractFurnaceBlockEntity.serverTick(level, target, level.getBlockState(target), furnace);
            h.assertTrue(furnace.saveWithoutMetadata().getShort("CookTime") > 0, "Control furnace must be cooking");
            h.assertTrue(extraCook(p, furnace) == 2, "Stage IV must give the working furnace both extra ticks");
        } finally {
            for (var at : placed) {
                if (level.getBlockEntity(at) instanceof AbstractFurnaceBlockEntity f) f.clearContent();
                level.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
            }
        }
        h.succeed();
    }

    private static AbstractFurnaceBlockEntity placeFurnace(GameTestHelper h, BlockPos pos, List<BlockPos> placed) {
        var level = h.getLevel();
        h.assertTrue(level.getBlockState(pos).isAir(), "Furnace fixture occupied at " + pos);
        level.setBlock(pos, Blocks.FURNACE.defaultBlockState(), 2);
        placed.add(pos);
        return (AbstractFurnaceBlockEntity) level.getBlockEntity(pos);
    }

    private static int extraCook(ServerPlayer p, AbstractFurnaceBlockEntity f) {
        int before = f.saveWithoutMetadata().getShort("CookTime");
        p.tickCount = 20;
        MovementAdaptations.playerTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, p));
        return f.saveWithoutMetadata().getShort("CookTime") - before;
    }

    @GameTest(template = "empty", batch = "world_utility_border")
    public static void borderPassStartsAtTheAdvertisedSixteenBlocks(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var border = level.getWorldBorder();
        var saved = border.createSettings();
        var floor = high(h);
        var p = wearer(level, "BorderWidth", MetaMechanic.BORDER, 4);
        h.assertTrue(level.getBlockState(floor).isAir(), "Need a clear landing column");
        double east = floor.getX() + .5 - 4, z = floor.getZ() + .5;
        try {
            level.setBlock(floor, Blocks.STONE.defaultBlockState(), 2);
            p.setPos(east - 1, floor.getY() + 1, z);
            var from = p.position();
            for (String locale : List.of("en_us", "ru_ru")) {
                String path = "/assets/adaptationwheel/lang/" + locale + ".json";
                try (var reader = new InputStreamReader(WorldUtilityRegressionGameTests.class.getResourceAsStream(path),
                        StandardCharsets.UTF_8)) {
                    String hint = JsonParser.parseReader(reader).getAsJsonObject().get(MetaMechanic.BORDER.hintKey()).getAsString();
                    h.assertTrue(hint.contains("16"), locale + " must give the border's minimum size");
                }
            }
            for (int width : new int[]{15, 16}) {
                border.setCenter(east - width * .5, z);
                border.setSize(width);
                h.assertTrue(MetaServer.full(p, MetaMechanic.BORDER) && MetaServer.distanceToBorder(p) == 1,
                        "Both samples need IV and the same east face one block away");
                MetaServer.cross(p);
                h.assertTrue(width == 15 ? p.position().equals(from)
                                : p.blockPosition().equals(floor.above()) && MetaServer.outside(p),
                        "Expected no passage at 15 and the same safe east landing at 16");
                p.tickCount += 20;
            }
        } finally {
            border.applySettings(saved);
            level.setBlock(floor, Blocks.AIR.defaultBlockState(), 2);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "world_utility_sleep")
    public static void onlyAnAddedVanillaPhantomStartsInsomniaForItsPlayer(GameTestHelper h) {
        var level = h.getLevel();
        var players = level.players();
        h.assertTrue(players.isEmpty(), "This isolated spawner test needs an empty player list");
        h.assertTrue(level.getGameRules().getBoolean(GameRules.RULE_DOINSOMNIA), "Vanilla insomnia must be enabled");
        var underground = wearer(level, "BelowSea", MetaMechanic.INSOMNIA, 0);
        var outside = wearer(level, "NightSky", MetaMechanic.INSOMNIA, 0);
        var pos = high(h);
        var stat = Stats.CUSTOM.get(Stats.TIME_SINCE_REST);
        String key = MetaMechanic.INSOMNIA.key;
        var world = level.getServer().getWorldData();
        var difficulty = world.getDifficulty();
        long time = level.getDayTime();
        var observed = new PhantomJoins(level);
        MinecraftForge.EVENT_BUS.register(observed);
        try {
            world.setDifficulty(Difficulty.HARD);
            level.setDayTime(18000);
            level.updateSkyBrightness();
            h.assertTrue(level.getSkyDarken() >= 5 && level.canSeeSky(pos), "Need a dark night and an open spawn column");
            underground.setPos(pos.getX() + .5, level.getSeaLevel() - 4, pos.getZ() + .5);
            underground.getStats().setValue(underground, stat, 72000);
            players.add(underground);
            h.assertTrue(new PhantomSpawner().tick(level, true, true) == 0, "No phantom should spawn underground");
            h.assertTrue(!AdaptationEvents.state(underground).pending().containsKey(key), "An underground attempt started insomnia");

            outside.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
            outside.getStats().setValue(outside, stat, Integer.MAX_VALUE);
            players.add(outside);
            for (int i = 0; i < 128 && observed.attempts.isEmpty(); i++) new PhantomSpawner().tick(level, true, true);
            h.assertTrue(!observed.attempts.isEmpty(), "Vanilla must reach an actual phantom insertion");
            h.assertTrue(observed.attempts.stream().noneMatch(p -> level.getEntity(p.getUUID()) == p),
                    "A cancelled phantom appeared in the world");
            h.assertTrue(!AdaptationEvents.state(outside).pending().containsKey(key), "A cancelled spawn started insomnia");

            observed.cancel = false;
            observed.attempts.clear();
            for (int i = 0; i < 128 && observed.attempts.isEmpty(); i++) new PhantomSpawner().tick(level, true, true);
            h.assertTrue(observed.attempts.stream().anyMatch(p -> level.getEntity(p.getUUID()) == p),
                    "Vanilla must add a live phantom to the world");
            h.assertTrue(AdaptationEvents.state(outside).pending().containsKey(key), "Successful spawn did not start insomnia");
            h.assertTrue(!AdaptationEvents.state(underground).pending().containsKey(key), "Another player's phantom started insomnia");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(observed);
            for (var phantom : observed.attempts) if (level.getEntity(phantom.getUUID()) == phantom) phantom.discard();
            players.remove(outside);
            players.remove(underground);
            world.setDifficulty(difficulty);
            level.setDayTime(time);
            level.updateSkyBrightness();
        }
        h.succeed();
    }

    public static final class PhantomJoins {
        private final ServerLevel level;
        private final List<Phantom> attempts = new ArrayList<>();
        private boolean cancel = true;

        PhantomJoins(ServerLevel level) { this.level = level; }

        @SubscribeEvent public void onJoin(EntityJoinLevelEvent e) {
            if (e.getLevel() == level && e.getEntity() instanceof Phantom phantom) {
                attempts.add(phantom);
                if (cancel) e.setCanceled(true);
            }
        }
    }

    @GameTest(template = "empty", batch = "world_utility_rain")
    public static void wetRiptideFollowsTheExchangedTrident(GameTestHelper h) {
        var level = h.getLevel();
        var pos = high(h);
        var wet = wearer(level, "RainRiptide", MetaMechanic.RIPTIDE, 2);
        var dry = wearer(level, "DryRiptide", MetaMechanic.RIPTIDE, 2);
        var rainyTrident = trident();
        var dryTrident = trident();
        var roof = pos.above(3);
        h.assertTrue(level.getBlockState(roof).isAir(), "Need an open sky column");
        float rain = level.getRainLevel(1);
        try {
            wet.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
            wet.setItemInHand(InteractionHand.MAIN_HAND, rainyTrident);
            dry.setItemInHand(InteractionHand.OFF_HAND, dryTrident);
            level.setRainLevel(1);
            h.assertTrue(wet.isInWaterOrRain(), "Fixture biome must have rain under open sky");
            TravelAdaptations.playerTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, wet));
            level.setBlock(roof, Blocks.STONE.defaultBlockState(), 3);
            dry.setPos(wet.getX(), wet.getY(), wet.getZ());
            wet.setItemInHand(InteractionHand.MAIN_HAND, dryTrident);
            dry.setItemInHand(InteractionHand.OFF_HAND, rainyTrident);
            h.assertTrue(!wet.isInWaterOrRain() && !dry.isInWaterOrRain(), "Both tridents must be used under the roof");
            var neverWet = dryTrident.use(level, wet, InteractionHand.MAIN_HAND).getResult();
            var justWet = rainyTrident.use(level, dry, InteractionHand.OFF_HAND).getResult();
            h.assertTrue(neverWet == InteractionResult.FAIL, "A dry replacement trident inherited wet time");
            h.assertTrue(justWet == InteractionResult.CONSUME, "Transferred wet trident did not charge in the off hand");
            dry.setDeltaMovement(Vec3.ZERO);
            dry.setOnGround(false);
            rainyTrident.releaseUsing(level, dry, rainyTrident.getUseDuration() - 10);
            h.assertTrue(Math.abs(dry.getDeltaMovement().length() - 1.5) < .01, "Transferred wet trident lost its full dash");
        } finally {
            level.setRainLevel(rain);
            level.setBlock(roof, Blocks.AIR.defaultBlockState(), 3);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void gradualCameraTurnsKeepWearerVisible(GameTestHelper h) {
        var p = wearer(h.getLevel(), "SlowLook", MetaMechanic.AFK, 4);
        var pos = high(h);
        p.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        var zombie = h.spawn(EntityType.ZOMBIE, 1, 2, 1);
        zombie.setPos(p.getX() + 2, p.getY(), p.getZ());
        try {
            for (int i = 0; i <= 65; i++) {
                p.tickCount = (i + 1) * 20;
                p.setYRot(i * .4F);
                MetaServer.playerTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, p));
            }
            zombie.setTarget(p);
            h.assertTrue(zombie.getTarget() == p && MetaServer.meta(p).getLong("IdleTicks") <= 20,
                    "26 degrees of gradual turning activated idle protection");
            for (int i = 0; i < 65; i++) {
                p.tickCount += 20;
                MetaServer.playerTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, p));
            }
            h.assertTrue(zombie.getTarget() == null, "A nearby mob must drop its target after the wearer stands still");
            zombie.setTarget(p);
            h.assertTrue(zombie.getTarget() == null, "A stationary stage IV wearer must still be hidden");
        } finally {
            zombie.discard();
        }
        h.succeed();
    }

    private static ItemStack trident() {
        var trident = new ItemStack(Items.TRIDENT);
        trident.enchant(Enchantments.RIPTIDE, 1);
        return trident;
    }

    @GameTest(template = "empty", batch = "world_utility_light", timeoutTicks = 450)
    public static void caveSensorRespectsOpaqueFaceOfTopSlab(GameTestHelper h) {
        var level = h.getLevel();
        var base = high(h);
        var placed = new ArrayList<BlockPos>();
        var roofs = List.of(Blocks.STONE.defaultBlockState(), Blocks.STONE_SLAB.defaultBlockState()
                .setValue(SlabBlock.TYPE, SlabType.TOP), Blocks.GLASS.defaultBlockState());
        var probe = wearer(level, "LightFace", MetaMechanic.STICKY, 0);
        boolean waiting = false;
        try {
            for (int i = 0; i < roofs.size(); i++) {
                var feet = base.east(4 * i);
                for (BlockPos at : BlockPos.betweenClosed(feet.offset(-1, -1, -1), feet.offset(1, 2, 1))) {
                    if (at.equals(feet) || at.equals(feet.above())) continue;
                    put(h, at, at.equals(feet.above(2)) ? roofs.get(i) : Blocks.STONE.defaultBlockState(), placed);
                }
                put(h, feet.above(3), Blocks.GLOWSTONE.defaultBlockState(), placed);
            }
            h.startSequence().thenWaitUntil(() -> {
                var light = new ArrayList<Integer>();
                var sky = new ArrayList<Integer>();
                for (int i = 0; i < roofs.size(); i++) {
                    var head = base.east(4 * i).above();
                    light.add(level.getBrightness(LightLayer.BLOCK, head));
                    sky.add(level.getBrightness(LightLayer.SKY, head));
                }
                // GameTest ticks can run much faster than the server's threaded light engine.
                h.assertTrue(sky.stream().allMatch(v -> v <= 4) && light.get(0) == 0 && light.get(1) == 0 && light.get(2) > 4,
                        "Vanilla lighting controls: block=" + light + ", sky=" + sky);
            }).thenExecute(() -> {
                try {
                    var dark = new ArrayList<Boolean>();
                    for (int i = 0; i < roofs.size(); i++) {
                        var feet = base.east(4 * i);
                        probe.setPos(feet.getX() + .5, feet.getY(), feet.getZ() + .5);
                        dark.add(DarknessLight.isDark(probe));
                    }
                    h.assertTrue(dark.equals(List.of(true, true, false)), "Unexpected wheel darkness verdicts: " + dark);
                } finally {
                    DarknessLight.clear(probe);
                    clear(level, placed);
                }
            }).thenSucceed();
            waiting = true;
        } finally {
            if (!waiting) clear(level, placed);
        }
    }

    private static void put(GameTestHelper h, BlockPos at, BlockState block, List<BlockPos> placed) {
        var level = h.getLevel();
        h.assertTrue(level.getBlockState(at).isAir(), "Light fixture occupied at " + at);
        var pos = at.immutable();
        level.setBlock(pos, block, 3);
        placed.add(pos);
    }

    private static void clear(ServerLevel level, List<BlockPos> placed) {
        for (var at : placed) level.setBlock(at, Blocks.AIR.defaultBlockState(), 3);
    }

    private static BlockPos high(GameTestHelper h) {
        return h.absolutePos(new BlockPos(1, 1, 1)).atY(150);
    }

    private static ServerPlayer wearer(ServerLevel level, String name, MetaMechanic mechanic, int stage) {
        var p = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
        p.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), p);
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        if (stage > 0) AdaptationEvents.state(p).setStage(mechanic.key, stage, AdaptationProfile.ENVIRONMENT);
        return p;
    }
}
