package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.server.AdaptationEvents;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DeathAuditGameTests {
    private static final String RETAINED = "adaptationwheel_retained_items";

    @GameTest(template = "empty", batch = "death_retention")
    public static void spectatorItemsReturnOnceWhenRuleChanges(GameTestHelper test) {
        var original = player(test);
        var rule = original.level().getGameRules().getRule(GameRules.RULE_KEEPINVENTORY);
        boolean previous = rule.get();
        try {
            rule.set(true, original.server);
            original.setGameMode(GameType.SPECTATOR);
            original.getInventory().setItem(2, new ItemStack(Items.GOLD_INGOT, 3));
            original.kill();
            test.assertTrue(original.isDeadOrDying() && original.isSpectator(), "Must die while spectating");
            rule.set(false, original.server);
            var replacement = respawn(original);
            test.assertTrue(replacement.getInventory().getItem(2).getCount() == 3
                    && replacement.getInventory().countItem(Items.GOLD_INGOT) == 3,
                    "The spectator's three ingots must return exactly once");
        } finally {
            rule.set(previous, original.server);
        }
        test.succeed();
    }

    @GameTest(template = "empty", batch = "death_retention")
    public static void personalCraftGridInputsReturnWithRetainedInventory(GameTestHelper test) {
        var original = player(test);
        var rule = original.level().getGameRules().getRule(GameRules.RULE_KEEPINVENTORY);
        boolean previous = rule.get();
        try {
            rule.set(false, original.server);
            AdaptationEvents.state(original).setStage(MetaMechanic.KEEP_ITEMS.key, 4, AdaptationProfile.ENVIRONMENT);
            original.getInventory().setItem(2, new ItemStack(Items.EMERALD));
            var ingredient = new ItemStack(Items.OAK_LOG, 3);
            ingredient.getOrCreateTag().putLong("DeathAudit", 2L);
            original.inventoryMenu.getSlot(InventoryMenu.CRAFT_SLOT_START).set(ingredient);
            test.assertTrue(original.inventoryMenu.getSlot(InventoryMenu.RESULT_SLOT).getItem().is(Items.OAK_PLANKS),
                    "The personal grid must contain a real recipe with an output preview");

            original.kill();
            test.assertTrue(original.inventoryMenu.getSlot(InventoryMenu.RESULT_SLOT).getItem().isEmpty(),
                    "Removing the retained inputs must invalidate the preview");
            original.doCloseContainer();
            var replacement = respawn(original);
            test.assertTrue(replacement.getInventory().countItem(Items.EMERALD) == 1
                    && replacement.getInventory().countItem(Items.OAK_LOG) == 3
                    && replacement.getInventory().contains(ingredient)
                    && replacement.getInventory().countItem(Items.OAK_PLANKS) == 0,
                    "Retention must restore the real inputs with their tags and keep the preview out of inventory");
            test.assertTrue(original.level().getEntitiesOfClass(ItemEntity.class, original.getBoundingBox().inflate(2),
                    drop -> ItemStack.isSameItemSameTags(drop.getItem(), ingredient)).isEmpty(),
                    "Closing the dead player's menu must not also drop the retained ingredients");
        } finally {
            rule.set(previous, original.server);
        }
        test.succeed();
    }

    @GameTest(template = "empty", batch = "death_retention")
    public static void creativeRespawnQueuesProtectedCursorUntilSpaceIsAvailable(GameTestHelper test) {
        var original = player(test);
        var rule = original.level().getGameRules().getRule(GameRules.RULE_KEEPINVENTORY);
        boolean previous = rule.get();
        try {
            rule.set(true, original.server);
            original.setGameMode(GameType.CREATIVE);
            for (int slot = 0; slot < 36; slot++) {
                original.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
            }
            var sword = new ItemStack(Items.IRON_SWORD);
            sword.setDamageValue(7);
            sword.getOrCreateTag().putString("DeathAudit", "cursor");
            original.containerMenu.setCarried(sword);
            original.inventoryMenu.getSlot(InventoryMenu.CRAFT_SLOT_START).set(new ItemStack(Items.COBBLESTONE, 3));
            original.kill();
            test.assertTrue(original.isDeadOrDying() && original.containerMenu.getCarried().isEmpty(),
                    "Death must clear the protected cursor for container close");
            original.doCloseContainer();
            var replacement = respawn(original);
            var inventory = replacement.getInventory();
            test.assertTrue(replacement.isCreative() && inventory.countItem(Items.COBBLESTONE) == 2304,
                    "Clone must inherit creative mode and all 36 full slots");
            test.assertTrue(inventory.countItem(Items.IRON_SWORD) == 0 && queue(replacement).size() == 2,
                    "The cursor and crafting input must wait while the inventory is full");

            inventory.getItem(0).shrink(1);
            retryRetention(replacement);
            test.assertTrue(inventory.getItem(0).getCount() == 64 && queue(replacement).size() == 2
                    && queue(replacement).getCompound(1).getInt("Count") == 2,
                    "A partial merge must keep the remaining items queued");

            inventory.removeItemNoUpdate(4);
            inventory.removeItemNoUpdate(5);
            retryRetention(replacement);
            retryRetention(replacement);
            test.assertTrue(inventory.countItem(Items.IRON_SWORD) == 1 && inventory.contains(sword)
                    && inventory.countItem(Items.COBBLESTONE) == 2178
                    && !replacement.getPersistentData().contains(RETAINED),
                    "Freeing space must return each remaining item exactly once");
        } finally {
            rule.set(previous, original.server);
        }
        test.succeed();
    }

    @GameTest(template = "empty", batch = "death_retention")
    public static void absentItemRegistrationPreservesExactRetentionRecord(GameTestHelper test) {
        var original = player(test);
        var tags = new ListTag();
        var recorded = new CompoundTag();
        recorded.putString("id", "wheel_audit_missing:temporary_item");
        recorded.putInt("Count", 301);
        recorded.putInt("Slot", -1);
        var itemTag = new CompoundTag();
        itemTag.putLong("Marker", 15L);
        recorded.put("tag", itemTag);
        var capabilities = new CompoundTag();
        capabilities.putByteArray("wheel_audit_missing:data", new byte[] {1, 0, -1});
        recorded.put("ForgeCaps", capabilities);
        tags.add(recorded);
        var known = new ItemStack(Items.GOLD_INGOT, 2).save(new CompoundTag());
        known.putInt("Slot", 7);
        tags.add(known);
        original.getPersistentData().put(RETAINED, tags);
        var expected = recorded.copy();

        retryRetention(original);
        test.assertTrue(original.getInventory().getItem(7).is(Items.GOLD_INGOT)
                && original.getInventory().getItem(7).getCount() == 2
                && queue(original).size() == 1 && queue(original).getCompound(0).equals(expected),
                "A retry must leave the unresolved compound intact and deliver the readable record");
        original.kill();
        var replacement = respawn(original);
        retryRetention(replacement);
        test.assertTrue(queue(replacement).size() == 1 && queue(replacement).getCompound(0).equals(expected),
                "Respawn and subsequent retries must preserve the unresolved NBT exactly");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "death_retention")
    public static void workbenchWheelSurvivesOnlyAnAcceptedDeath(GameTestHelper test) {
        for (GameType mode : new GameType[] {GameType.SURVIVAL, GameType.CREATIVE}) {
            var original = player(test);
            original.setGameMode(mode);
            original.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            var wheel = new ItemStack(AdaptationWheel.WHEEL.get());
            wheel.getOrCreateTag().putUUID("GridOwner", original.getUUID());
            var table = new CraftingMenu(4, original.getInventory(),
                    ContainerLevelAccess.create(original.level(), original.blockPosition()));
            original.containerMenu = table;
            table.getSlot(9).set(wheel.copy());
            var ordinary = new ItemStack(Items.EMERALD, 2);
            ordinary.getOrCreateTag().putUUID("GridOwner", original.getUUID());
            table.getSlot(1).set(ordinary.copy());
            var deathSite = original.getBoundingBox().inflate(4);
            var listener = new RespawnListener(original);
            MinecraftForge.EVENT_BUS.register(listener);
            try {
                original.kill();
                test.assertTrue(listener.canceled && original.isAlive() && queue(original).isEmpty()
                        && ItemStack.matches(wheel, table.getSlot(9).getItem()),
                        "Canceled death must leave the tagged wheel in the workbench");
                original.invulnerableTime = 0;
                original.kill();
                test.assertTrue(original.isDeadOrDying() && table.getSlot(9).getItem().isEmpty(),
                        "Accepted death must take the actual ingredient before closing the menu");
                original.doCloseContainer();
                var players = original.server.getPlayerList();
                var replacement = players.respawn(original, false);
                try {
                    retryRetention(replacement);
                    test.assertTrue(replacement.getInventory().countItem(AdaptationWheel.WHEEL.get()) == 1
                            && replacement.getInventory().contains(wheel) && queue(replacement).isEmpty(),
                            "Exactly one wheel with its original NBT must survive in " + mode);
                    test.assertTrue(original.level().getEntitiesOfClass(ItemEntity.class,
                            deathSite, e -> ItemStack.isSameItemSameTags(e.getItem(), wheel)).isEmpty(),
                            "The same workbench wheel must not also be on the ground");
                    var drops = original.level().getEntitiesOfClass(ItemEntity.class, deathSite,
                            e -> ItemStack.isSameItemSameTags(e.getItem(), ordinary));
                    test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.get(0).getItem(), ordinary)
                            && replacement.getInventory().countItem(Items.EMERALD) == 0,
                            "The ordinary ingredient must follow the vanilla drop path exactly once");
                    drops.forEach(ItemEntity::discard);
                } finally {
                    players.remove(replacement);
                }
            } finally {
                MinecraftForge.EVENT_BUS.unregister(listener);
            }
        }
        test.succeed();
    }

    @GameTest(template = "empty", batch = "death_retention")
    public static void occupiedHotbarSlotCannotDisplaceAnotherRetainedItem(GameTestHelper test) {
        for (GameType mode : new GameType[] {GameType.SURVIVAL, GameType.CREATIVE}) {
            var original = player(test);
            original.setGameMode(mode);
            AdaptationEvents.state(original).setStage(MetaMechanic.KEEP_ITEMS.key, 4, AdaptationProfile.ENVIRONMENT);
            var sword = new ItemStack(Items.IRON_SWORD);
            sword.setDamageValue(7);
            sword.getOrCreateTag().putUUID("Owner", original.getUUID());
            var bow = new ItemStack(Items.BOW);
            bow.setDamageValue(11);
            original.getInventory().setItem(0, sword.copy());
            original.getInventory().setItem(1, bow.copy());
            original.kill();
            var listener = new RespawnListener(original);
            MinecraftForge.EVENT_BUS.register(listener);
            try {
                var players = original.server.getPlayerList();
                var replacement = players.respawn(original, false);
                try {
                    retryRetention(replacement);
                    var inv = replacement.getInventory();
                    test.assertTrue(inv.getItem(0).is(Items.COMPASS) && ItemStack.matches(bow, inv.getItem(1))
                            && ItemStack.matches(sword, inv.getItem(2)) && inv.countItem(Items.IRON_SWORD) == 1
                            && inv.countItem(Items.BOW) == 1 && queue(replacement).isEmpty(),
                            "A slot occupied during Clone must displace only its own stack in " + mode);
                } finally {
                    players.remove(replacement);
                }
            } finally {
                MinecraftForge.EVENT_BUS.unregister(listener);
            }
        }
        test.succeed();
    }

    public static final class RespawnListener {
        private final ServerPlayer original;
        private boolean canceled;

        RespawnListener(ServerPlayer original) {
            this.original = original;
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void cancelFirstDeath(LivingDeathEvent event) {
            if (event.getEntity() == original && !canceled) {
                canceled = true;
                original.setHealth(4);
                event.setCanceled(true);
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGH)
        public void occupySlot(PlayerEvent.Clone event) {
            if (event.getOriginal() == original) event.getEntity().getInventory().setItem(0, new ItemStack(Items.COMPASS));
        }
    }

    private static ListTag queue(ServerPlayer player) {
        return player.getPersistentData().getList(RETAINED, Tag.TAG_COMPOUND);
    }

    private static void retryRetention(ServerPlayer player) {
        player.tickCount = 20;
        MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
    }

    private static ServerPlayer player(GameTestHelper test) {
        var level = test.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "DeathAudit"));
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player);
        for (int tick = 0; tick < 60; tick++) player.tick();
        var pos = test.absolutePos(new BlockPos(1, 3, 1));
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return player;
    }

    private static ServerPlayer respawn(ServerPlayer original) {
        var replacement = new ServerPlayer(original.server, original.serverLevel(), original.getGameProfile());
        replacement.connection = original.connection;
        replacement.restoreFrom(original, false);
        return replacement;
    }
}
