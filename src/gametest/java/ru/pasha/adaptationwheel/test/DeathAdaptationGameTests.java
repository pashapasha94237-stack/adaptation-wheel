package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.server.AdaptationEvents;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DeathAdaptationGameTests {
    @GameTest(template = "empty")
    public static void voidProtectionReducesRealDamageAndOnlyBlocksVoid(GameTestHelper test) {
        ServerPlayer player = player(test);
        wear(player);
        var sources = player.damageSources();
        player.hurt(sources.fellOutOfWorld(), 4);
        AdaptationEvents.onTick(new net.minecraftforge.event.TickEvent.PlayerTickEvent(net.minecraftforge.event.TickEvent.Phase.END, player));
        var state = AdaptationEvents.state(player);
        test.assertTrue(state.pending().containsKey(MetaMechanic.VOID_FALL.key), "Real void damage should start the timer");
        for (int stage = 1; stage <= 4; stage++) {
            while (state.stage(MetaMechanic.VOID_FALL.key) < stage) state.tick();
            player.setHealth(20);
            player.invulnerableTime = 0;
            player.hurt(sources.fellOutOfWorld(), 10);
            float expected = switch (stage) { case 1 -> 12; case 2 -> 14; case 3 -> 17; default -> 20; };
            test.assertTrue(Math.abs(player.getHealth() - expected) < .01F, "Wrong void mitigation at stage " + stage);
        }
        player.invulnerableTime = 0;
        player.hurt(sources.fall(), 2);
        test.assertTrue(player.getHealth() < 20, "Void immunity cannot block ordinary fall damage");
        state.setCategoryEnabled(MetaMechanic.VOID_FALL.key, false);
        player.setHealth(20);
        player.invulnerableTime = 0;
        player.hurt(sources.fellOutOfWorld(), 4);
        test.assertTrue(player.getHealth() == 16, "The individual switch should disable the protection");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void fatalVoidStartsBothAdaptationsAndPreservesTheirTimers(GameTestHelper test) {
        ServerPlayer original = player(test);
        wear(original);
        original.getInventory().setItem(2, new ItemStack(Items.DIAMOND, 3));
        original.hurt(original.damageSources().fellOutOfWorld(), 100);
        ServerPlayer player = respawn(original);
        var state = AdaptationEvents.state(player);
        String voidKey = MetaMechanic.VOID_FALL.key;
        String itemsKey = MetaMechanic.KEEP_ITEMS.key;
        test.assertTrue(state.pending().containsKey(voidKey) && state.pending().containsKey(itemsKey), "First death in the void should start both timers");
        test.assertTrue(AdaptationEvents.equipped(player) && player.getInventory().getItem(2).isEmpty(), "First death should keep only the wheel");
        for (int tick = 0; tick < 25; tick++) state.tick();
        player.hurt(player.damageSources().fellOutOfWorld(), 100);
        var restored = AdaptationEvents.state(respawn(player));
        test.assertTrue(restored.snapshot(itemsKey).work() == 25 && restored.snapshot(voidKey).work() == 25, "An additional death must not erase earned work");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void masteredRetentionKeepsPersonalSlotsWithoutChangingGameRule(GameTestHelper test) {
        ServerPlayer player = player(test);
        wear(player);
        var state = AdaptationEvents.state(player);
        state.setStage(MetaMechanic.KEEP_ITEMS.key, 4, AdaptationProfile.ENVIRONMENT);
        state.setStage(MetaMechanic.POCKET.key, 4, AdaptationProfile.ENVIRONMENT);
        var stack = new ItemStack(Items.COBBLESTONE, 301);
        stack.getOrCreateTag().putString("Test", "preserve count and tag");
        player.getInventory().setItem(12, stack);
        player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        player.containerMenu.setCarried(new ItemStack(Items.EMERALD, 2));
        var helmet = new ItemStack(Items.IRON_LEGGINGS);
        helmet.enchant(Enchantments.VANISHING_CURSE, 1);
        player.setItemSlot(EquipmentSlot.LEGS, helmet);
        player.kill();
        ServerPlayer replacement = respawn(player);
        var kept = replacement.getInventory().getItem(12);
        test.assertTrue(AdaptationEvents.equipped(replacement) && kept.getCount() == 301
            && kept.getTag() != null && kept.getTag().getString("Test").equals("preserve count and tag")
            && replacement.getOffhandItem().is(Items.SHIELD)
            && replacement.getItemBySlot(EquipmentSlot.LEGS).is(Items.IRON_LEGGINGS), "IV must keep original slots, NBT, large stacks and cursed gear");
        test.assertTrue(replacement.getInventory().countItem(Items.EMERALD) == 2, "IV must also keep the item carried by the cursor");
        test.assertTrue(!test.getLevel().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY), "Personal retention must not change the shared gamerule");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void wheelInInventoryReturnsEvenWhenTurnedOffAndNotWorn(GameTestHelper test) {
        ServerPlayer player = player(test);
        var state = AdaptationEvents.state(player);
        state.setStage(MetaMechanic.KEEP_ITEMS.key, 4, AdaptationProfile.ENVIRONMENT);
        state.setEnabled(false);
        ItemStack wheel = new ItemStack(AdaptationWheel.WHEEL.get());
        wheel.enchant(Enchantments.VANISHING_CURSE, 1);
        player.getInventory().setItem(8, wheel);
        player.getInventory().setItem(4, new ItemStack(Items.EMERALD));
        player.hurt(player.damageSources().lava(), 100);
        ServerPlayer replacement = respawn(player);
        var kept = replacement.getInventory().getItem(8);
        test.assertTrue(ItemStack.isSameItemSameTags(wheel, kept) && kept.getCount() == 1, "Exactly one tagged wheel must return to its slot after lava death");
        test.assertTrue(replacement.getInventory().getItem(4).isEmpty(), "A wheel in the inventory must not grant full personal retention");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void standardKeepInventoryDoesNotStartTheAdaptation(GameTestHelper test) {
        var rule = test.getLevel().getGameRules().getRule(GameRules.RULE_KEEPINVENTORY);
        boolean originalValue = rule.get();
        rule.set(true, test.getLevel().getServer());
        try {
            ServerPlayer player = player(test);
            wear(player);
            player.getInventory().setItem(2, new ItemStack(Items.GOLD_INGOT, 3));
            player.kill();
            ServerPlayer replacement = respawn(player);
            test.assertTrue(AdaptationEvents.state(replacement).snapshot(MetaMechanic.KEEP_ITEMS.key) == null, "An enabled world rule must not teach the adaptation");
            test.assertTrue(replacement.getInventory().getItem(2).getCount() == 3, "Vanilla keepInventory stopped keeping items");
        } finally {
            rule.set(originalValue, test.getLevel().getServer());
        }
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void wheelOnCursorReturnsExactlyOnce(GameTestHelper test) {
        ServerPlayer player = player(test);
        var wheel = new ItemStack(AdaptationWheel.WHEEL.get());
        wheel.getOrCreateTag().putString("Test", "cursor wheel");
        player.containerMenu.setCarried(wheel);
        player.hurt(player.damageSources().fellOutOfWorld(), 100);
        test.assertTrue(player.containerMenu.getCarried().isEmpty(), "The protected cursor item must not be dropped");
        player.doCloseContainer();
        var replacement = respawn(player);
        test.assertTrue(replacement.getInventory().countItem(AdaptationWheel.WHEEL.get()) == 1
                && replacement.getInventory().contains(wheel), "The tagged cursor wheel must return exactly once");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void deathKeepsTheWorldRuleInEffectAtThatTime(GameTestHelper test) {
        var rule = test.getLevel().getGameRules().getRule(GameRules.RULE_KEEPINVENTORY);
        var server = test.getLevel().getServer();
        boolean originalValue = rule.get();
        try {
            rule.set(true, server);
            ServerPlayer player = player(test);
            wear(player);
            player.getInventory().setItem(2, new ItemStack(Items.GOLD_INGOT, 3));
            player.containerMenu.setCarried(new ItemStack(Items.DIAMOND, 2));
            player.kill();
            rule.set(false, server);
            player.doCloseContainer();
            var replacement = respawn(player);
            test.assertTrue(AdaptationEvents.equipped(replacement)
                    && replacement.getInventory().getItem(2).getCount() == 3
                    && replacement.getInventory().countItem(Items.DIAMOND) == 2,
                    "Changing the world rule after death must not lose protected items");
            test.assertTrue(AdaptationEvents.state(replacement).snapshot(MetaMechanic.KEEP_ITEMS.key) == null,
                    "A death with keepInventory on must not teach the adaptation");
        } finally {
            rule.set(originalValue, server);
        }
        test.succeed();
    }

    private static void wear(ServerPlayer player) {
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
    }

    private static ServerPlayer player(GameTestHelper test) {
        var level = test.getLevel();
        var p = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "WheelDeathTest"));
        p.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), p);
        for (int tick = 0; tick < 60; tick++) p.tick();
        var pos = test.absolutePos(new net.minecraft.core.BlockPos(1, 3, 1));
        p.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        return p;
    }

    private static ServerPlayer respawn(ServerPlayer original) {
        var replacement = new ServerPlayer(original.server, original.serverLevel(), original.getGameProfile());
        replacement.connection = original.connection;
        replacement.restoreFrom(original, false);
        return replacement;
    }
}
