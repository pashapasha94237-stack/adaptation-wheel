package ru.pasha.adaptationwheel.server;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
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
        var crafting = player.inventoryMenu.getCraftSlots();
        int beforeCrafting = retained.size();
        retainSlots(crafting, retained, keepAll, false);
        // The crafting result is a preview and must be recalculated from the remaining inputs.
        if (retained.size() != beforeCrafting) player.inventoryMenu.slotsChanged(crafting);
        if (!retained.isEmpty()) data.put(RETAINED, retained);
        AdaptationEvents.confirmDeath(player);
        return false;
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
        for (int index = 0; index < retained.size();) {
            CompoundTag entry = retained.getCompound(index);
            // A missing item can become readable again when its mod comes back. Loading may mutate the tag.
            ItemStack stack = ItemStack.of(entry.copy());
            if (stack.isEmpty()) {
                index++;
                continue;
            }
            int slot = entry.getInt("Slot");
            if (slot >= 0 && slot < inventory.getContainerSize() && inventory.getItem(slot).isEmpty()) {
                inventory.setItem(slot, stack);
            } else {
                int before = stack.getCount();
                if (player.getAbilities().instabuild) addWithoutDiscarding(inventory, stack);
                else inventory.add(stack);
                if (!stack.isEmpty()) {
                    if (stack.getCount() != before) StackLimits.putCount(entry, "Count", stack.getCount());
                    index++;
                    continue;
                }
            }
            retained.remove(index);
        }
        inventory.setChanged();
        if (retained.isEmpty()) data.remove(RETAINED);
    }

    /** Inventory.add discards the leftover stack when instabuild is enabled. */
    private static void addWithoutDiscarding(Inventory inventory, ItemStack stack) {
        while (!stack.isEmpty()) {
            int slot = inventory.getSlotWithRemainingSpace(stack);
            if (slot < 0) slot = inventory.getFreeSlot();
            if (slot < 0) return;

            ItemStack existing = inventory.getItem(slot);
            ItemStack limitStack = existing.isEmpty() ? stack : existing;
            int limit = Math.min(StackLimits.item(limitStack, inventory), StackLimits.container(inventory));
            int moved = Math.min(stack.getCount(), limit - existing.getCount());
            if (moved <= 0) return;
            if (existing.isEmpty()) {
                ItemStack placed = stack.split(moved);
                placed.setPopTime(5);
                inventory.setItem(slot, placed);
            } else {
                existing.grow(moved);
                existing.setPopTime(5);
                stack.shrink(moved);
            }
        }
    }
}
