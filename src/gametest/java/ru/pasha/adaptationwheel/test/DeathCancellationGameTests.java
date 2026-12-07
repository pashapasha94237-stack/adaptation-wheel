package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.slf4j.LoggerFactory;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.server.AdaptationEvents;

import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DeathCancellationGameTests {
    private static final String FALL = "damage:minecraft:fall";

    @GameTest(template = "empty", batch = "followup_death_hooks", timeoutTicks = 60)
    public static void lateDeathCancellationPreservesRunningStage(GameTestHelper h) {
        var player = player(h);
        player.hurt(player.damageSources().fall(), 2);
        tickWheel(player);
        var state = AdaptationEvents.state(player);
        for (int i = 0; i < 25; i++) state.tick();
        var before = state.snapshot(FALL);
        h.assertTrue(before != null && before.running() && before.work() == 25, "An ordinary adaptation must be underway");

        var listener = new LateCancellation(player, true);
        MinecraftForge.EVENT_BUS.register(listener);
        try {
            player.invulnerableTime = 0;
            player.hurt(player.damageSources().genericKill(), 100);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
        }
        var after = state.snapshot(FALL);
        h.assertTrue(listener.seen && player.isAlive() && player.getHealth() == 4, "The late listener preserved the player");
        h.assertTrue(after != null && after.work() == 25 && after.running(), "Canceled death cannot clear adaptation work");
        LoggerFactory.getLogger(DeathCancellationGameTests.class).info(
                "FOLLOWUP DEATH canceled={} alive={} hp={} fallWork={} -> {}",
                listener.seen, player.isAlive(), player.getHealth(), before.work(), after.work());
        h.succeed();
    }

    @GameTest(template = "empty", batch = "followup_death_hooks", timeoutTicks = 60)
    public static void lateVoidCancellationDoesNotStartAdaptation(GameTestHelper h) {
        var player = player(h);
        var state = AdaptationEvents.state(player);
        String key = MetaMechanic.VOID_FALL.key;
        h.assertTrue(state.snapshot(key) == null, "The wheel must have no prior void adaptation");

        var listener = new LateCancellation(player, false);
        MinecraftForge.EVENT_BUS.register(listener);
        float before = player.getHealth();
        try {
            player.hurt(player.damageSources().fellOutOfWorld(), 4);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
        }
        tickWheel(player);
        var after = state.snapshot(key);
        h.assertTrue(listener.seen && player.getHealth() == before, "The late listener prevented all health loss");
        h.assertTrue(after == null, "A canceled void hit must not start a timer");
        LoggerFactory.getLogger(DeathCancellationGameTests.class).info(
                "FOLLOWUP VOID canceled={} hp={} -> {} running={}", listener.seen, before, player.getHealth(), after != null);
        h.succeed();
    }

    public static final class LateCancellation {
        private final ServerPlayer player;
        private final boolean cancelDeath;
        private boolean seen;

        private LateCancellation(ServerPlayer player, boolean cancelDeath) {
            this.player = player;
            this.cancelDeath = cancelDeath;
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void death(LivingDeathEvent event) {
            if (cancelDeath && event.getEntity() == player) {
                seen = true;
                player.setHealth(4);
                event.setCanceled(true);
            }
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void damage(LivingDamageEvent event) {
            if (!cancelDeath && event.getEntity() == player && event.getSource().is(DamageTypes.FELL_OUT_OF_WORLD)) {
                seen = true;
                event.setCanceled(true);
            }
        }
    }

    private static ServerPlayer player(GameTestHelper h) {
        var level = h.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "DeathFollowup"));
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player);
        for (int i = 0; i < 60; i++) player.tick();
        var pos = h.absolutePos(new BlockPos(1, 3, 1));
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return player;
    }

    private static void tickWheel(ServerPlayer player) {
        player.tickCount++;
        MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
    }
}