package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.server.AdaptationEvents;

/** An unrelated switch must preserve the hit, and status must show effective protection. */
@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SettingsRegressionGameTests {
    private static final String CACTUS = "damage:minecraft:cactus";
    private static final String ZOMBIE = "mob:minecraft:zombie";

    @GameTest(template = "empty", batch = "audit4524_owner_settings")
    public static void unrelatedSwitchKeepsAcceptedCactusHit(GameTestHelper h) {
        var control = new Wearer(h, "SwitchControl");
        var changed = new Wearer(h, "SwitchChanged");
        // Both players take the same hit. Before END one reads info, the other disables zombies.
        // Both start with an enabled, unencountered cactus row.
        float controlLoss = cactus(control.player);
        float changedLoss = cactus(changed.player);
        h.assertTrue(controlLoss > 0 && controlLoss == changedLoss, "Both cactus hits must actually remove equal HP");
        control.command("info " + ZOMBIE);
        changed.command("disable " + ZOMBIE);
        end(control.player);
        end(changed.player);
        var ordinary = AdaptationEvents.state(control.player).snapshot(CACTUS);
        var switched = AdaptationEvents.state(changed.player);
        h.assertTrue(ordinary != null && ordinary.running(), "The control starts the cactus timer");
        h.assertTrue(!switched.categoryEnabled(ZOMBIE) && switched.categoryEnabled(CACTUS), "Only zombies were disabled");
        var kept = switched.snapshot(CACTUS);
        h.assertTrue(kept != null && kept.running() && kept.hits() == ordinary.hits(),
                "Disabling zombies must preserve the cactus hit in the same tick");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "audit4524_owner_settings")
    public static void statusReportsFullProtectionForDisabledCactus(GameTestHelper h) {
        var owner = new Wearer(h, "StatusCactus");
        var p = owner.player;
        AdaptationEvents.state(p).setStage(CACTUS, 4, null);
        h.assertTrue(cactus(p) == 0, "The enabled IV row must block this same cactus damage");
        owner.command("disable " + CACTUS);
        h.assertTrue(!AdaptationEvents.loadState(p).categoryEnabled(CACTUS), "The disable command must persist the switch");
        owner.command("status");
        var details = owner.chat.stream().map(Component::getContents)
                .filter(TranslatableContents.class::isInstance).map(TranslatableContents.class::cast)
                .filter(line -> line.getKey().equals("gui.adaptationwheel.detail")).toList();
        h.assertTrue(details.size() == 1, "Status must send exactly one source row for this player");
        String percentage = String.valueOf(details.get(0).getArgs()[1]);
        float loss = cactus(p);
        owner.command("enable " + CACTUS);
        p.invulnerableTime = 0;
        float restoredLoss = cactus(p);
        LogUtils.getLogger().info("SETTINGS_AUDIT status reportedPercent={} disabledDamage={} reenabledDamage={}",
                percentage, loss, restoredLoss);
        h.assertTrue(percentage.equals("0") && loss > 0 && restoredLoss == 0,
                "Chat must show zero effective protection while the row is disabled");
        h.succeed();
    }

    private static float cactus(ServerPlayer p) {
        float before = p.getHealth();
        p.hurt(p.damageSources().cactus(), 2);
        return before - p.getHealth();
    }

    private static void end(ServerPlayer p) {
        p.tickCount++;
        MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, p));
    }

    private static final class Wearer {
        final ServerPlayer player;
        final List<Component> chat = new ArrayList<>();

        Wearer(GameTestHelper h, String name) {
            var level = h.getLevel();
            player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
            player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
            for (int i = 0; i < 60; i++) player.tick();
            var pos = h.absolutePos(new BlockPos(1, 4, 1));
            player.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
            player.setHealth(20);
            player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundSystemChatPacket message && !message.overlay()) chat.add(message.content());
        }

        void command(String arguments) {
            chat.clear();
            int result = player.server.getCommands().performPrefixedCommand(
                    player.createCommandSourceStack().withPermission(0), "adaptation " + arguments);
            if (result < 1) throw new AssertionError("Owner command failed: " + arguments);
        }
    }
}
