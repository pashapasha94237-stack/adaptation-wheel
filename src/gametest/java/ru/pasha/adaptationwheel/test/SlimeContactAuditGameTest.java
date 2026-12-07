package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationState;
import ru.pasha.adaptationwheel.server.AdaptationEvents;

import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SlimeContactAuditGameTest {
    private static final String SLIME = "mob:minecraft:slime";

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void slimeRetryWindowAndDistanceControl(GameTestHelper h) {
        var player = new ServerPlayer(h.getLevel().getServer(), h.getLevel(),
                new GameProfile(UUID.randomUUID(), "SlimeAudit"));
        player.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(),
                new Connection(PacketFlow.SERVERBOUND), player);
        for (int i = 0; i < 60; i++) player.tick();
        player.setPos(0, 100, 0);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        var slime = EntityType.SLIME.create(h.getLevel());
        slime.setSize(2, true);
        slime.setPos(0.1, 100, 0);
        slime.playerTouch(player);
        tickWheel(player);

        var first = snapshot(player);
        float health = player.getHealth();
        check(h, health < player.getMaxHealth() && first != null && first.hits() == 0,
                "Baseline requires one real slime hit, with no speed bonus");

        for (int i = 0; i < 9; i++) {
            player.invulnerableTime--;
            slime.playerTouch(player);
            tickWheel(player);
        }
        var overlapped = snapshot(player);
        check(h, overlapped.hits() == 0 && Math.abs(overlapped.speed() - 1.0) < 1E-8,
                "Nine rejected slime attempts leave the timer at x1.00");
        check(h, player.getHealth() == health, "No extra health loss during the nine retries");

        slime.setPos(5, 100, 0);
        for (int i = 0; i < 12; i++) {
            if (player.invulnerableTime > 0) player.invulnerableTime--;
            slime.playerTouch(player);
            tickWheel(player);
        }
        var outOfRange = snapshot(player);
        check(h, outOfRange.hits() == overlapped.hits() && player.getHealth() == health,
                "Being out of slime damage range does not increment the counter");

        slime.setSize(1, true);
        slime.setPos(0.1, 100, 0);
        for (int i = 0; i < 5; i++) {
            slime.playerTouch(player);
            tickWheel(player);
        }
        var harmless = snapshot(player);
        check(h, harmless.hits() == outOfRange.hits() && player.getHealth() == health,
                "Touching a harmless size-one slime does not increment the counter");

        slime.setSize(2, true);
        slime.playerTouch(player);
        tickWheel(player);
        var secondDamage = snapshot(player);
        check(h, secondDamage.hits() == 1 && Math.abs(secondDamage.speed() - 1.30) < 1E-8 && player.getHealth() < health,
                "A later successful slime hit adds a single bonus");
        org.slf4j.LoggerFactory.getLogger(SlimeContactAuditGameTest.class).info("SLIME AUDIT first hp={} hits={} rate={}; nine retries hp={} hits={} rate={}; distant hits={}; tiny hits={}; later hp={} hits={}",
                health, first.hits(), first.speed(), health, overlapped.hits(), overlapped.speed(),
                outOfRange.hits(), harmless.hits(), player.getHealth(), secondDamage.hits());
        h.succeed();
    }

    private static AdaptationState.Snapshot snapshot(ServerPlayer player) {
        return AdaptationEvents.state(player).snapshot(SLIME);
    }

    private static void tickWheel(ServerPlayer player) {
        player.tickCount++;
        MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
    }

    private static void check(GameTestHelper helper, boolean condition, String detail) {
        if (!condition) helper.fail(detail);
    }
}