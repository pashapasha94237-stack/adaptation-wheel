package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.slf4j.LoggerFactory;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.MovementAdaptations;

import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SmeltingDistanceAuditGameTest {
    @GameTest(template = "empty", batch = "audit_smelting_distance", timeoutTicks = 80)
    public static void cachedFurnaceBoostStopsAsSoonAsPlayerLeavesRange(GameTestHelper h) {
        var world = h.getLevel();
        var column = h.absolutePos(new BlockPos(1, 2, 1));
        var pos = column.atY(110);
        var previousBlock = world.getBlockState(pos);
        h.assertTrue(previousBlock.isAir(), "Fixture needs empty space");
        world.setBlock(pos, Blocks.FURNACE.defaultBlockState(), 3);
        if (!(world.getBlockEntity(pos) instanceof AbstractFurnaceBlockEntity furnace)) {
            world.setBlock(pos, previousBlock, 3);
            h.fail("Fixture needs a vanilla furnace");
            return;
        }

        var player = new ServerPlayer(world.getServer(), world, new GameProfile(UUID.randomUUID(), "SmeltAudit"));
        player.connection = new ServerGamePacketListenerImpl(world.getServer(), new Connection(PacketFlow.SERVERBOUND), player);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        player.setPos(pos.getX() + 0.5, pos.getY() - 3, pos.getZ() + 0.5);
        AdaptationEvents.state(player).setStage(MetaMechanic.SMELTING.key, 4, AdaptationProfile.ENVIRONMENT);
        furnace.setItem(0, new ItemStack(Items.RAW_IRON, 4));
        furnace.setItem(1, new ItemStack(Items.COAL));

        player.tickCount = 20;
        int near = extraWork(player, furnace);
        try {
            h.assertTrue(near == 2, "Stage IV should add two ticks on the nearby sample");
            player.setPos(pos.getX() + 0.5, pos.getY() - 20, pos.getZ() + 0.5);
            h.assertTrue(pos.distToCenterSqr(player.position()) > 64 && world.hasChunkAt(pos),
                    "The furnace is still loaded at a distance above eight blocks");
        } catch (RuntimeException | AssertionError failure) {
            world.setBlock(pos, previousBlock, 3);
            throw failure;
        }

        h.runAfterDelay(1, () -> {
            try {
                player.tickCount = 21;
                int far = extraWork(player, furnace);
                player.tickCount = 40;
                int refreshed = extraWork(player, furnace);
                h.assertTrue(far == 0 && refreshed == 0,
                        "A distant furnace must receive no extra ticks before or after refreshing the cache: "
                                + far + " / " + refreshed);
                LoggerFactory.getLogger(SmeltingDistanceAuditGameTest.class).info(
                        "SMELTING AUDIT extraNear={} extraFar={} extraAfterRefresh={} distance={}",
                        near, far, refreshed, Math.sqrt(pos.distToCenterSqr(player.position())));
            } finally {
                world.setBlock(pos, previousBlock, 3);
            }
            h.succeed();
        });
    }

    private static int extraWork(ServerPlayer player, AbstractFurnaceBlockEntity furnace) {
        int before = furnace.saveWithoutMetadata().getShort("CookTime");
        MovementAdaptations.playerTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
        return furnace.saveWithoutMetadata().getShort("CookTime") - before;
    }
}
