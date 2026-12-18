package ru.pasha.adaptationwheel.server;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.StackLimits;
import ru.pasha.adaptationwheel.core.MetaMechanic;

/**
 * Overfull inventory adaptation. Stage two merges compatible stacks; stage four lifts the stack limit of the wearer's
 * own inventory (see StackLimits), so merging then frees every duplicate slot.
 */
public final class InventoryPressure {
    /** Where 4.13-4.19 kept the nine-slot pocket: in the NBT of the physical wheel. */
    static final String POCKET = "AdaptationPocket";
    private InventoryPressure(){}

    /** Preserve hotbar order and NBT identity. Never discard an item. */
    public static long compact(ServerPlayer p){
        if(!MetaServer.active(p,MetaMechanic.POCKET)||AdaptationEvents.state(p).stage(MetaMechanic.POCKET.key)<2||p.containerMenu!=p.inventoryMenu)return 0;
        var inv=p.getInventory();long moved=0;
        for(int to=9;to<36;to++){
            ItemStack dst=inv.getItem(to);if(dst.isEmpty()||!dst.isStackable())continue;
            int limit=StackLimits.item(dst,inv);
            for(int from=to+1;from<36&&dst.getCount()<limit;from++){
                ItemStack src=inv.getItem(from);if(!ItemStack.isSameItemSameTags(dst,src))continue;
                int n=Math.min(src.getCount(),limit-dst.getCount());if(n<=0)continue;
                dst.grow(n);src.shrink(n);moved+=n;if(src.isEmpty())inv.setItem(from,ItemStack.EMPTY);
            }
        }
        if(moved>0){inv.setChanged();p.inventoryMenu.broadcastChanges();}return moved;
    }
    /** Inventory.add discards the leftover stack when instabuild is enabled. */
    static void addWithoutDiscarding(Inventory inventory, ItemStack stack) {
        if (!inventory.player.getAbilities().instabuild) {
            inventory.add(stack);
            return;
        }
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

    public static int occupied(Player p){int count=0;for(int i=0;i<36;i++)if(!p.getInventory().getItem(i).isEmpty())count++;return count;}

    /** The wheel itself owns the remainder, including while it is retained across death. */
    public static int returnPocket(ServerPlayer p) {
        var inv = p.getInventory();
        int returned = 0;
        boolean changed = false;
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            ItemStack wheel = inv.getItem(slot);
            if (!wheel.is(AdaptationWheel.WHEEL.get())) continue;
            var tag = wheel.getTag();
            if (tag == null || !(tag.get(POCKET) instanceof CompoundTag pocket)
                    || !(pocket.get("Items") instanceof ListTag records)) continue;

            // Visit each record at most once per pass. A blocked stack must not block a later merge.
            for (var it = records.iterator(); it.hasNext();) {
                if (!(it.next() instanceof CompoundTag record)) continue;
                // Loading can mutate NBT. Keep the original slot, capabilities and unknown item IDs intact.
                var item = ItemStack.of(record.copy());
                if (item.isEmpty()) continue;
                int before = item.getCount();
                addWithoutDiscarding(inv, item);
                int moved = before - item.getCount();
                if (moved <= 0) continue;
                returned += moved;
                changed = true;
                if (item.isEmpty()) it.remove();
                else StackLimits.putCount(record, "Count", item.getCount());
            }
            if (records.isEmpty()) {
                wheel.removeTagKey(POCKET);
                changed = true;
            }
        }
        if (changed) inv.setChanged();
        if (returned > 0) p.displayClientMessage(Component.translatable("meta.adaptationwheel.pocket.returned", returned), false);
        return returned;
    }
}
