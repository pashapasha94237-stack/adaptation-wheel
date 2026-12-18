package ru.pasha.adaptationwheel.server;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.PistonEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.net.TrailNetwork;

/** Adjusts committed block and fishing drops while preserving the original loot rolls. */
public final class LuckAdaptations {
    private static final String FISH_COUNT = "OpenWaterBounty";
    private static final int CATCHES_PER_TREASURE = 5;
    private static final ThreadLocal<FishingRoll> ACTIVE_ROLL = new ThreadLocal<>();
    private static final Map<FishingHook, FishingRoll> CATCHES = new WeakHashMap<>();
    private record FishingRoll(FishingHook hook, LootParams params, List<ItemStack> junk) {}

    private LuckAdaptations() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void placed(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
            for (var snapshot : multi.getReplacedBlockSnapshots())
                if (level.getBlockState(snapshot.getPos()).is(Tags.Blocks.ORES))
                    OreOrigins.get(level).exclude(snapshot.getPos());
        } else if (event.getPlacedBlock().is(Tags.Blocks.ORES)) {
            OreOrigins.get(level).exclude(event.getPos());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void moved(PistonEvent.Pre event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var move = event.getStructureHelper();
        if (move == null || !move.resolve()) return;
        Direction direction = event.getPistonMoveType().isExtend ? event.getDirection() : event.getDirection().getOpposite();
        for (BlockPos pos : move.getToPush())
            if (level.getBlockState(pos).is(Tags.Blocks.ORES)) OreOrigins.get(level).exclude(pos.relative(direction));
    }

    public static List<ItemStack> rollMining(BlockState block,ServerLevel level,BlockPos pos,BlockEntity blockEntity,Entity source,ItemStack tool) {
        var drops = Block.getDrops(block,level,pos,blockEntity,source,tool);
        if (!(source instanceof ServerPlayer player) || !block.is(Tags.Blocks.ORES)) return drops;
        if (OreOrigins.get(level).excluded.contains(pos.asLong()) || player.isCreative() || player.isSpectator()
                || !level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS)
                || !MetaServer.active(player,MetaMechanic.MINING_LUCK)
                || EnchantmentHelper.getItemEnchantmentLevel(Enchantments.BLOCK_FORTUNE,tool) < 1
                || EnchantmentHelper.getItemEnchantmentLevel(Enchantments.SILK_TOUCH,tool) > 0) return drops;
        ItemStack material = drops.stream().filter(LuckAdaptations::oreMaterial).findFirst().orElse(ItemStack.EMPTY);
        if (material.isEmpty()) return drops;
        int stage = AdaptationEvents.state(player).stage(MetaMechanic.MINING_LUCK.key);
        MetaServer.expose(player,MetaMechanic.MINING_LUCK);
        int extra = miningBonus(stage,player.getRandom().nextInt(100));
        if (extra == 0) return drops;
        var result = new ArrayList<>(drops);
        ItemStack bonus = material.copy();
        bonus.setCount(extra);
        result.add(bonus);
        return result;
    }

    private static boolean oreMaterial(ItemStack stack) {
        if (stack.isEmpty() || stack.getItem() instanceof BlockItem) return false;
        return stack.is(Tags.Items.RAW_MATERIALS) || stack.is(Tags.Items.GEMS) || stack.is(Tags.Items.DUSTS)
                || stack.is(Items.COAL) || stack.is(Items.GOLD_NUGGET) || stack.is(Items.LAPIS_LAZULI)
                || stack.is(Items.EMERALD) || stack.is(Items.REDSTONE) || stack.is(Items.QUARTZ) || stack.is(Items.DIAMOND)
                || stack.is(Items.RAW_IRON) || stack.is(Items.RAW_COPPER) || stack.is(Items.RAW_GOLD);
    }

    public static int miningBonus(int stage,int roll) {
        return switch (stage) {
            case 1 -> roll < 15 ? 1 : 0;
            case 2 -> roll < 30 ? 1 : 0;
            case 3 -> roll < 60 ? 1 : 0;
            case 4 -> roll < 25 ? 2 : 1;
            default -> 0;
        };
    }

    public static ObjectArrayList<ItemStack> rollFishing(LootTable table,LootParams params,FishingHook hook) {
        if (!(hook.getOwner() instanceof ServerPlayer player) || !MetaServer.active(player,MetaMechanic.FISHING_LUCK))
            return table.getRandomItems(params);
        var previous = ACTIVE_ROLL.get();
        var roll = new FishingRoll(hook,params,new ArrayList<>());
        ACTIVE_ROLL.set(roll);
        try {
            var drops = table.getRandomItems(params);
            CATCHES.put(hook,roll);
            return drops;
        } finally {
            if (previous == null) ACTIVE_ROLL.remove();
            else ACTIVE_ROLL.set(previous);
        }
    }

    public static Consumer<ItemStack> watchFishingTable(Consumer<ItemStack> original, LootContext context, ResourceLocation table) {
        var roll = ACTIVE_ROLL.get();
        if (roll == null || !BuiltInLootTables.FISHING_JUNK.equals(table)
                || context.getParamOrNull(LootContextParams.THIS_ENTITY) != roll.hook()) return original;
        return stack -> {
            roll.junk().add(stack.copy());
            original.accept(stack);
        };
    }

    public static void caught(FishingHook hook,List<ItemStack> drops) {
        var roll = CATCHES.remove(hook);
        if (roll == null || drops.stream().noneMatch(stack -> !stack.isEmpty())
                || !(hook.getOwner() instanceof ServerPlayer player) || !MetaServer.active(player,MetaMechanic.FISHING_LUCK)) return;
        int stage = AdaptationEvents.state(player).stage(MetaMechanic.FISHING_LUCK.key);
        MetaServer.expose(player,MetaMechanic.FISHING_LUCK);
        if (!roll.junk().isEmpty() && player.getRandom().nextInt(100) < replaceChance(stage)) {
            for (ItemStack junk : roll.junk()) {
                for (int i = 0; i < drops.size(); i++) {
                    if (!ItemStack.isSameItemSameTags(drops.get(i),junk)) continue;
                    var fish = fromFishingTable(roll,BuiltInLootTables.FISHING_FISH);
                    if (!fish.isEmpty()) {
                        drops.remove(i);
                        drops.addAll(i,fish);
                    }
                    break;
                }
            }
        }
        if (stage != 4 || !hook.isOpenWaterFishing()) return;
        var saved = MetaServer.meta(player);
        int count = Math.min(CATCHES_PER_TREASURE,Math.max(0,saved.getInt(FISH_COUNT)) + 1);
        if (count == CATCHES_PER_TREASURE) {
            var treasure = fromFishingTable(roll,BuiltInLootTables.FISHING_TREASURE);
            if (!treasure.isEmpty()) {
                drops.addAll(treasure);
                count = 0;
            }
        }
        saved.putInt(FISH_COUNT,count);
        TrailNetwork.bounty(player,CATCHES_PER_TREASURE-count);
    }

    public static int replaceChance(int stage) {
        return switch (stage) {
            case 1 -> 25;
            case 2 -> 60;
            case 3, 4 -> 100;
            default -> 0;
        };
    }

    private static List<ItemStack> fromFishingTable(FishingRoll roll,ResourceLocation id) {
        return roll.params().getLevel().getServer().getLootData().getLootTable(id).getRandomItems(roll.params());
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player)
            TrailNetwork.bounty(player,CATCHES_PER_TREASURE-Math.max(0,Math.min(CATCHES_PER_TREASURE,MetaServer.meta(player).getInt(FISH_COUNT))));
    }

    private static final class OreOrigins extends SavedData {
        private final LongOpenHashSet excluded = new LongOpenHashSet();

        static OreOrigins get(ServerLevel level) {
            return level.getDataStorage().computeIfAbsent(OreOrigins::load,OreOrigins::new,"adaptationwheel_ore_origins");
        }

        private static OreOrigins load(CompoundTag tag) {
            var data = new OreOrigins();
            for (long pos : tag.getLongArray("excluded")) data.excluded.add(pos);
            return data;
        }

        void exclude(BlockPos pos) { if (excluded.add(pos.asLong())) setDirty(); }
        @Override public CompoundTag save(CompoundTag tag) {
            tag.putLongArray("excluded",excluded.toLongArray());
            return tag;
        }
    }
}
