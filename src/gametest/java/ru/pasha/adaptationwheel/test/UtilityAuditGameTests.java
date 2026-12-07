package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.slf4j.LoggerFactory;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.MetaConfig;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.MetaServer;

import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class UtilityAuditGameTests {
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void switchedOffUtilityPausesWithoutHealing(GameTestHelper h) {
        var player = player(h);
        var mechanic = MetaMechanic.STICKY;
        var toggle = MetaConfig.ENABLED.get(mechanic);
        boolean was = toggle.get();
        var state = AdaptationEvents.state(player);
        try {
            toggle.set(true);
            MetaServer.expose(player, mechanic);
            var first = state.snapshot(mechanic.key);
            h.assertTrue(first != null && first.running() && first.stage() == 0, "Stage begins while enabled");
            for (int i = first.remaining(); i > 1; i--) state.tick();
            toggle.set(false);
            h.assertTrue(!MetaServer.active(player, mechanic), "Server toggle applied");
            player.setHealth(3);
            player.tickCount++;
            MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
            int stage = state.stage(mechanic.key);
            h.assertTrue(stage == 0 && player.getHealth() == 3,
                    "The disabled adaptation pauses without healing");
            toggle.set(true);
            player.tickCount++;
            MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END,player));
            h.assertTrue(state.stage(mechanic.key) == 1, "Re-enabling resumes the saved progress");
            LoggerFactory.getLogger(UtilityAuditGameTests.class).info(
                    "UTILITY AUDIT sticky_blocks enabled=false stage={} health=3 -> {}", stage, player.getHealth());
        } finally {
            toggle.set(was);
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void compactionCountsMoreThanIntegerMaxValue(GameTestHelper h) {
        var player = player(h);
        AdaptationEvents.state(player).setStage(MetaMechanic.POCKET.key, 4,
                ru.pasha.adaptationwheel.core.AdaptationProfile.ENVIRONMENT);
        var inventory = player.getInventory();
        var items = new net.minecraft.world.item.Item[] {
                net.minecraft.world.item.Items.COBBLESTONE,
                net.minecraft.world.item.Items.DIRT,
                net.minecraft.world.item.Items.SAND
        };
        for (int i = 0; i < items.length; i++) {
            inventory.setItem(9 + i * 2, new ItemStack(items[i], 1));
            inventory.setItem(10 + i * 2, new ItemStack(items[i], 999_999_999));
        }
        long moved = ru.pasha.adaptationwheel.server.InventoryPressure.compact(player);
        for (int i = 0; i < items.length; i++) {
            h.assertTrue(inventory.getItem(9 + i * 2).getCount() == 1_000_000_000
                    && inventory.getItem(10 + i * 2).isEmpty(), "Stacks were merged without item loss");
        }
        h.assertTrue(moved == 2_999_999_997L, "Count must include all transferred items: " + moved);
        LoggerFactory.getLogger(UtilityAuditGameTests.class).info(
                "UTILITY AUDIT compaction moved=2999999997 reported={}", moved);
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void unequippedPlayerTickDoesNotRequestLightSample(GameTestHelper h) throws Exception {
        var player = player(h);
        player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        var field = ru.pasha.adaptationwheel.server.DarknessLight.class.getDeclaredField("SAMPLES");
        field.setAccessible(true);
        var samples = (java.util.Map<?, ?>) field.get(null);
        player.tickCount++;
        MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END,player));
        h.assertTrue(!samples.containsKey(player), "No darkness sample for a player without a wheel");

        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        ru.pasha.adaptationwheel.server.DarknessLight.isDark(player);
        Object sample = samples.get(player);
        h.assertTrue(sample != null, "A wearer has a darkness sample");
        ru.pasha.adaptationwheel.server.DarknessLight.update(player);
        h.assertTrue(samples.get(player) == sample, "A stage-zero wearer reuses the sample before glow unlock");
        h.succeed();
    }

    private static ServerPlayer player(GameTestHelper h) {
        var level = h.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "UtilityAudit"));
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player);
        player.setPos(0, 100, 0);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return player;
    }
}
