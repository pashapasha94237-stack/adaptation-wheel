package ru.pasha.adaptationwheel.server;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.StackLimits;
import ru.pasha.adaptationwheel.core.MetaMechanic;

/** Keeps only the intended player's stacks out of the death-drop path and returns them to their original slots. */
public final class DeathAdaptations {
    private static final String RETAINED = "adaptationwheel_retained_items";
    private static final String KEPT_BY_WORLD = "adaptationwheel_kept_by_world";
    private static final int NO_SLOT = -1;

    private DeathAdaptations() {}

    /** Replaces the Forge hook in ServerPlayer.die, preserving the result and honoring every cancellation. */
    public static boolean onLivingDeath(LivingEntity entity, DamageSource source) {
        boolean canceled = ForgeHooks.onLivingDeath(entity, source);
        if (canceled || !(entity instanceof ServerPlayer player)) return canceled;
        if (source.is(DamageTypes.FELL_OUT_OF_WORLD)) MetaServer.expose(player, MetaMechanic.VOID_FALL);
        boolean worldKeepsItems = player.level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY);
        boolean keepAll = worldKeepsItems || MetaServer.full(player, MetaMechanic.KEEP_ITEMS);
        if (!keepAll) MetaServer.expose(player, MetaMechanic.KEEP_ITEMS);
        var data = player.getPersistentData();
        ListTag retained = data.getList(RETAINED, Tag.TAG_COMPOUND);
        if (worldKeepsItems) data.putBoolean(KEPT_BY_WORLD, true);
        else retainSlots(player.getInventory(), retained, keepAll, true);
        var menu = player.containerMenu;
        ItemStack carried = menu.getCarried();
        if (shouldKeep(carried, keepAll)) {
            retain(retained, carried, NO_SLOT);
            menu.setCarried(ItemStack.EMPTY);
        }
        retainCrafting(player.inventoryMenu, player.inventoryMenu.getCraftSlots(), retained, keepAll);
        if (menu instanceof CraftingMenu table) {
            // Only the workbench's transient inputs belong to the player. Never take its recipe preview or storage slots.
            for (var slot : table.slots) {
                if (slot.container instanceof CraftingContainer grid) {
                    retainCrafting(table, grid, retained, keepAll);
                    break;
                }
            }
        }
        if (!retained.isEmpty()) data.put(RETAINED, retained);
        AdaptationEvents.confirmDeath(player);
        return false;
    }

    private static void retainCrafting(AbstractContainerMenu menu, CraftingContainer grid, ListTag retained, boolean keepAll) {
        int before = retained.size();
        retainSlots(grid, retained, keepAll, false);
        if (retained.size() != before) menu.slotsChanged(grid);
    }

    private static boolean shouldKeep(ItemStack stack, boolean keepAll) {
        return !stack.isEmpty() && (keepAll || stack.is(AdaptationWheel.WHEEL.get()));
    }

    private static void retain(ListTag retained, ItemStack stack, int slot) {
        CompoundTag entry = stack.save(new CompoundTag());
        entry.putInt("Slot", slot);
        retained.add(entry);
    }

    private static void retainSlots(Container container, ListTag retained, boolean keepAll, boolean rememberSlots) {
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (!shouldKeep(stack, keepAll)) continue;
            retain(retained, stack, rememberSlots ? slot : NO_SLOT);
            container.removeItemNoUpdate(slot);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void restoreOnClone(PlayerEvent.Clone event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getOriginal() instanceof ServerPlayer original)) return;
        var oldData = original.getPersistentData();
        ListTag retained = oldData.getList(RETAINED, Tag.TAG_COMPOUND).copy();
        // Vanilla has already copied the inventory when the current rule is on or the original is a spectator.
        if (event.isWasDeath() && oldData.getBoolean(KEPT_BY_WORLD) && !original.isSpectator()
                && !player.level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY))
            retainSlots(original.getInventory(), retained, true, true);
        oldData.remove(KEPT_BY_WORLD);
        oldData.remove(RETAINED);
        if (retained.isEmpty()) return;
        player.getPersistentData().put(RETAINED, retained);
        returnItems(player);
    }

    /** A respawn mod can occupy a slot before Clone. Keep any remainder queued until there is space. */
    static void returnItems(ServerPlayer player) {
        var data = player.getPersistentData();
        if (!data.contains(RETAINED, Tag.TAG_LIST)) return;
        ListTag retained = data.getList(RETAINED, Tag.TAG_COMPOUND);
        var inventory = player.getInventory();
        // Claim available original slots before the first displaced stack is allowed to use a free slot.
        for (int index = 0; index < retained.size();) {
            var entry = retained.getCompound(index);
            int slot = entry.getInt("Slot");
            if (slot >= 0 && slot < inventory.getContainerSize() && inventory.getItem(slot).isEmpty()) {
                var stack = ItemStack.of(entry.copy());
                if (!stack.isEmpty()) {
                    inventory.setItem(slot, stack);
                    retained.remove(index);
                    continue;
                }
            }
            index++;
        }
        for (int index = 0; index < retained.size();) {
            var entry = retained.getCompound(index);
            // Loading may mutate the tag. Keep unresolved mod items byte-for-byte for a later retry.
            var stack = ItemStack.of(entry.copy());
            if (!stack.isEmpty()) {
                int before = stack.getCount();
                InventoryPressure.addWithoutDiscarding(inventory, stack);
                if (stack.isEmpty()) {
                    retained.remove(index);
                    continue;
                }
                if (stack.getCount() != before) StackLimits.putCount(entry, "Count", stack.getCount());
            }
            index++;
        }
        inventory.setChanged();
        if (retained.isEmpty()) data.remove(RETAINED);
    }
}
