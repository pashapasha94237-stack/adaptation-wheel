package ru.pasha.adaptationwheel.server;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.MetaMechanic;

/** Keeps only the intended player's stacks out of the death-drop path and returns them to their original slots. */
public final class DeathAdaptations {
    private static final String RETAINED = "adaptationwheel_retained_items";
    private static final String KEPT_BY_WORLD = "adaptationwheel_kept_by_world";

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
        else retainInventory(player, retained, keepAll);
        var menu = player.containerMenu;
        ItemStack carried = menu.getCarried();
        if (shouldKeep(carried, keepAll)) {
            retain(retained, carried, -1);
            menu.setCarried(ItemStack.EMPTY);
        }
        if (!retained.isEmpty()) data.put(RETAINED, retained);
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

    private static void retainInventory(ServerPlayer player, ListTag retained, boolean keepAll) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!shouldKeep(stack, keepAll)) continue;
            retain(retained, stack, slot);
            inventory.removeItemNoUpdate(slot);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void restoreOnClone(PlayerEvent.Clone event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getOriginal() instanceof ServerPlayer original)) return;
        var oldData = original.getPersistentData();
        ListTag retained = oldData.getList(RETAINED, Tag.TAG_COMPOUND).copy();
        // Vanilla checks the current rule at respawn. Recover what it left behind if the rule changed.
        if (event.isWasDeath() && oldData.getBoolean(KEPT_BY_WORLD)
                && !player.level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY))
            retainInventory(original, retained, true);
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
            ItemStack stack = ItemStack.of(entry);
            int slot = entry.getInt("Slot");
            if (!stack.isEmpty() && slot >= 0 && slot < inventory.getContainerSize() && inventory.getItem(slot).isEmpty()) {
                inventory.setItem(slot, stack);
            } else {
                if (!stack.isEmpty()) inventory.add(stack);
                if (!stack.isEmpty()) {
                    stack.save(entry);
                    index++;
                    continue;
                }
            }
            retained.remove(index);
        }
        inventory.setChanged();
        if (retained.isEmpty()) data.remove(RETAINED);
    }
}
