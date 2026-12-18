package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.gametest.*;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.StackLimits;
import ru.pasha.adaptationwheel.core.*;
import ru.pasha.adaptationwheel.server.*;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StackLimitGameTests {
    @GameTest(template="empty",timeoutTicks=60)
    public static void fullAdaptationLiftsTheStackLimit(GameTestHelper h) {
        var p=player(h);learn(p,4);var inv=p.getInventory();
        ItemStack stone=new ItemStack(Items.COBBLESTONE,5000);inv.add(stone);
        check(h,stone.isEmpty()&&inv.getItem(0).getCount()==5000&&inv.getItem(1).isEmpty(),"5000 cobblestone did not fit one slot: "+inv.getItem(0).getCount());
        for(int i=0;i<10;i++)inv.add(new ItemStack(Items.COBBLESTONE,64));
        check(h,inv.getItem(0).getCount()==5640&&inv.getItem(1).isEmpty(),"Picked-up cobblestone did not join the big stack");
        inv.add(new ItemStack(Items.ENDER_PEARL,100));
        check(h,inv.getItem(1).is(Items.ENDER_PEARL)&&inv.getItem(1).getCount()==100,"A 16-stack item was not lifted");
        inv.add(new ItemStack(Items.DIAMOND_SWORD));inv.add(new ItemStack(Items.DIAMOND_SWORD));
        check(h,inv.getItem(2).getCount()==1&&inv.getItem(3).getCount()==1,"Swords were stacked");
        var head=p.inventoryMenu.getSlot(5);
        check(h,head.getMaxStackSize(new ItemStack(Items.CARVED_PUMPKIN))==1,"The helmet slot was lifted");
        check(h,p.inventoryMenu.getSlot(45).getMaxStackSize(new ItemStack(Items.TORCH))==StackCount.LIMIT,"The offhand slot keeps 64");
        // Taking the wheel off restores vanilla limits but never touches stacks already made.
        p.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);inv.add(new ItemStack(Items.COBBLESTONE,10));
        check(h,inv.getItem(0).getCount()==5640&&inv.getItem(4).getCount()==10,"Without the wheel the big stack changed or kept growing");
        var control=player(h);ItemStack many=new ItemStack(Items.COBBLESTONE,5000);control.getInventory().add(many);
        check(h,control.getInventory().getItem(0).getCount()==64&&many.getCount()==5000-36*64,"A player without the adaptation got bigger stacks");
        var half=player(h);learn(half,3);half.getInventory().add(new ItemStack(Items.COBBLESTONE,100));
        check(h,half.getInventory().getItem(0).getCount()==64,"Stage three already lifted the limit");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void shiftClickAndCompactionMergeBeyond64(GameTestHelper h) {
        var p=player(h);learn(p,4);var inv=p.getInventory();
        inv.setItem(0,new ItemStack(Items.COBBLESTONE,64));inv.setItem(9,new ItemStack(Items.COBBLESTONE,64));
        p.inventoryMenu.quickMoveStack(p,36);
        check(h,inv.getItem(0).isEmpty()&&inv.getItem(9).getCount()==128,"Shift-click from the hotbar did not merge past 64: "+inv.getItem(9).getCount());
        var chest=new SimpleContainer(27);chest.setItem(0,new ItemStack(Items.COBBLESTONE,64));
        var menu=ChestMenu.threeRows(1,inv,chest);menu.quickMoveStack(p,0);
        check(h,chest.getItem(0).isEmpty()&&inv.getItem(9).getCount()==192,"Shift-click from a chest did not join the big stack");
        // Back into a chest (menu slot 27 is inventory slot 9): vanilla chest slots, 64 each, nothing lost.
        inv.setItem(9,new ItemStack(Items.COBBLESTONE,500));menu.clicked(27,0,net.minecraft.world.inventory.ClickType.QUICK_MOVE,p);
        int inChest=0,biggest=0;for(int i=0;i<27;i++){inChest+=chest.getItem(i).getCount();biggest=Math.max(biggest,chest.getItem(i).getCount());}
        check(h,inChest==500&&biggest==64&&inv.getItem(9).isEmpty(),"A big stack overfilled or lost chest items: "+inChest+" in chest, biggest "+biggest);
        inv.clearContent();p.setItemSlot(EquipmentSlot.HEAD,new ItemStack(AdaptationWheel.WHEEL.get()));
        for(int i=9;i<12;i++)inv.setItem(i,new ItemStack(Items.DIRT,64));
        long moved=InventoryPressure.compact(p);
        check(h,moved==128&&inv.getItem(9).getCount()==192&&inv.getItem(10).isEmpty()&&inv.getItem(11).isEmpty(),"Compaction stopped at 64 after the full adaptation");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void bigStacksSurviveSavesAndPackets(GameTestHelper h) {
        ItemStack big=new ItemStack(Items.COBBLESTONE,123_456);
        CompoundTag saved=big.save(new CompoundTag());
        check(h,saved.get("Count") instanceof IntTag&&ItemStack.of(saved).getCount()==123_456,"A big stack was cut when saved");
        CompoundTag small=new ItemStack(Items.COBBLESTONE,64).save(new CompoundTag());
        check(h,small.get("Count") instanceof ByteTag&&ItemStack.of(small).getCount()==64,"Ordinary stacks no longer save in vanilla's format");
        NonNullList<ItemStack> chest=NonNullList.withSize(3,ItemStack.EMPTY);chest.set(1,big.copy());
        CompoundTag container=ContainerHelper.saveAllItems(new CompoundTag(),chest);NonNullList<ItemStack> loaded=NonNullList.withSize(3,ItemStack.EMPTY);
        ContainerHelper.loadAllItems(container,loaded);
        check(h,loaded.get(1).getCount()==123_456,"Container save cut a big stack");
        FriendlyByteBuf buf=new FriendlyByteBuf(Unpooled.buffer());buf.writeItem(big);
        check(h,buf.readItem().getCount()==123_456,"A big stack was cut in an item packet");
        // A normal stack must still be the vanilla bytes: present flag, item id, one count byte.
        FriendlyByteBuf plain=new FriendlyByteBuf(Unpooled.buffer());plain.writeItem(new ItemStack(Items.COBBLESTONE,64));
        check(h,plain.readBoolean()&&plain.readById(BuiltInRegistries.ITEM)==Items.COBBLESTONE&&plain.readByte()==64,"The packet format of an ordinary stack changed");
        var p=player(h);check(h,StackLimits.creativeLimit(p)==64,"Creative packets lifted without the adaptation");
        learn(p,4);check(h,StackLimits.creativeLimit(p)==StackCount.LIMIT,"Creative packets still refuse big stacks after the adaptation");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void oldPocketItemsComeBack(GameTestHelper h) {
        var p=player(h);ItemStack wheel=p.getItemBySlot(EquipmentSlot.HEAD);
        wheel.getOrCreateTag().put("AdaptationPocket",pocket(new ItemStack(Items.DIAMOND,13),new ItemStack(Items.COBBLESTONE,64)));
        int back=InventoryPressure.returnPocket(p);
        check(h,back==77&&count(p,Items.DIAMOND)==13&&count(p,Items.COBBLESTONE)==64,"Pocket items were not returned: "+back);
        check(h,(!wheel.hasTag()||!wheel.getTag().contains("AdaptationPocket"))&&InventoryPressure.returnPocket(p)==0,"The pocket could be returned twice");
        var full=player(h);var inv=full.getInventory();
        for(int i=0;i<36;i++)inv.setItem(i,new ItemStack(Items.IRON_SWORD));
        var carried = full.getItemBySlot(EquipmentSlot.HEAD);
        full.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);
        var saved = pocket(new ItemStack(Items.EMERALD,5));
        carried.getOrCreateTag().put("AdaptationPocket",saved.copy());
        full.setItemSlot(EquipmentSlot.OFFHAND,carried);
        check(h,InventoryPressure.returnPocket(full)==0 && saved.equals(carried.getOrCreateTag().get("AdaptationPocket")),
                "A full inventory must leave the entire offhand pocket on the wheel");
        inv.removeItemNoUpdate(7);
        retry(full);
        retry(full);
        check(h,inv.getItem(7).is(Items.EMERALD) && count(full,Items.EMERALD)==5
                && !carried.getOrCreateTag().contains("AdaptationPocket"),
                "A wheel that is not worn must deliver the pocket once when a slot opens");
        h.succeed();
    }

    @GameTest(template="empty",batch="death_retention")
    public static void legacyPocketOverflowWaitsForRoomWithoutTossing(GameTestHelper h) {
        for (GameType mode : new GameType[] {GameType.SURVIVAL, GameType.CREATIVE}) {
            var p = player(h);
            p.setGameMode(mode);
            p.setPos(net.minecraft.world.phys.Vec3.atCenterOf(h.absolutePos(new net.minecraft.core.BlockPos(1,2,1))));
            var inv = p.getInventory();
            for (int i=0; i<36; i++) inv.setItem(i,new ItemStack(Items.COBBLESTONE,64));
            var diamonds = new ItemStack(Items.DIAMOND,5);
            diamonds.getOrCreateTag().putUUID("PocketOwner",p.getUUID());
            inv.setItem(0,diamonds.copyWithCount(63));
            var wheel = p.getItemBySlot(EquipmentSlot.HEAD);
            var emeralds = new ItemStack(Items.EMERALD,2);
            wheel.getOrCreateTag().put("AdaptationPocket",pocket(emeralds, diamonds));
            var listener = new PocketToss(p);
            MinecraftForge.EVENT_BUS.register(listener);
            try {
                check(h,InventoryPressure.returnPocket(p)==1 && inv.getItem(0).getCount()==64,
                        "A blocked first record must allow a later partial merge in "+mode);
                var expected = pocket(emeralds, diamonds.copyWithCount(4));
                check(h,InventoryPressure.returnPocket(p)==0 && expected.equals(wheel.getOrCreateTag().get("AdaptationPocket")),
                        "A full retry must preserve counts, slots and item tags in "+mode);

                wheel = ItemStack.of(wheel.save(new CompoundTag()));
                p.setItemSlot(EquipmentSlot.HEAD,wheel);
                inv.removeItemNoUpdate(1);
                retry(p);
                var remaining = wheel.getOrCreateTag().getCompound("AdaptationPocket").getList("Items",Tag.TAG_COMPOUND);
                check(h,ItemStack.matches(inv.getItem(1),emeralds) && remaining.size()==1
                        && remaining.getCompound(0).equals(expected.getList("Items",Tag.TAG_COMPOUND).getCompound(1)),
                        "Reload and removal of the first record must preserve the second record in "+mode);
                inv.removeItemNoUpdate(2);
                retry(p);
                retry(p);
                check(h,ItemStack.matches(inv.getItem(2),diamonds.copyWithCount(4)) && count(p,Items.DIAMOND)==68
                        && count(p,Items.EMERALD)==2 && !wheel.getOrCreateTag().contains("AdaptationPocket"),
                        "Retry must deliver the exact tagged remainder once in "+mode);
                check(h,listener.tosses==0 && h.getLevel().getEntitiesOfClass(ItemEntity.class,p.getBoundingBox().inflate(4),
                        e -> ItemStack.isSameItemSameTags(diamonds,e.getItem())).isEmpty(),
                        "Pocket recovery must never toss items or create a ground stack in "+mode);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(listener);
            }
        }
        h.succeed();
    }

    public static final class PocketToss {
        private final ServerPlayer player;
        int tosses;

        PocketToss(ServerPlayer player) {
            this.player = player;
        }

        @SubscribeEvent public void onToss(ItemTossEvent event) {
            if (event.getPlayer() == player) tosses++;
        }
    }

    @GameTest(template="empty")
    public static void legacyPocketKeepsUnknownRecordsAndWideCounts(GameTestHelper h) {
        var p = player(h);
        var inv = p.getInventory();
        for (int i=0; i<36; i++) inv.setItem(i,new ItemStack(Items.COBBLESTONE,64));
        inv.setItem(0,new ItemStack(Items.GOLD_INGOT,63));
        var saved = pocket(new ItemStack(Items.STICK),new ItemStack(Items.GOLD_INGOT,130));
        var unknown = saved.getList("Items",Tag.TAG_COMPOUND).getCompound(0);
        unknown.putString("id","wheel_audit_missing:temporary_item");
        var caps = new CompoundTag();
        caps.putByteArray("wheel_audit_missing:data",new byte[] {1,0,-1});
        unknown.put("ForgeCaps",caps);
        var expected = unknown.copy();
        var wheel = p.getItemBySlot(EquipmentSlot.HEAD);
        wheel.getOrCreateTag().put("AdaptationPocket",saved);
        check(h,InventoryPressure.returnPocket(p)==1,"An unknown item must not block a partial merge");
        var records = wheel.getOrCreateTag().getCompound("AdaptationPocket").getList("Items",Tag.TAG_COMPOUND);
        check(h,records.size()==2 && records.getCompound(0).equals(expected)
                && records.getCompound(1).get("Count") instanceof IntTag && records.getCompound(1).getInt("Count")==129,
                "The unreadable record and the full-width remainder must survive a partial return");
        inv.removeItemNoUpdate(1);
        inv.removeItemNoUpdate(2);
        inv.removeItemNoUpdate(3);
        retry(p);
        retry(p);
        records = wheel.getOrCreateTag().getCompound("AdaptationPocket").getList("Items",Tag.TAG_COMPOUND);
        check(h,count(p,Items.GOLD_INGOT)==193 && records.size()==1 && records.getCompound(0).equals(expected),
                "Only the original unresolved NBT should remain after the known items fit");
        h.succeed();
    }

    @GameTest(template="empty",batch="death_retention")
    public static void legacyPocketRemainderSurvivesDeathAndWaitsForRetainedItems(GameTestHelper h) {
        var original = player(h);
        var rule = original.level().getGameRules().getRule(GameRules.RULE_KEEPINVENTORY);
        boolean previous = rule.get();
        try {
            rule.set(false,original.server);
            for (int tick=0; tick<60; tick++) original.tick();
            var state = AdaptationEvents.state(original);
            state.setStage(MetaMechanic.KEEP_ITEMS.key,4,AdaptationProfile.ENVIRONMENT);
            state.setStage(MetaMechanic.POCKET.key,2,AdaptationProfile.ENVIRONMENT);
            var inventory = original.getInventory();
            for (int i=0; i<36; i++) inventory.setItem(i,new ItemStack(Items.COBBLESTONE,64));
            var diamonds = new ItemStack(Items.DIAMOND,5);
            diamonds.getOrCreateTag().putUUID("PocketOwner",original.getUUID());
            inventory.setItem(0,diamonds.copyWithCount(63));
            original.getItemBySlot(EquipmentSlot.HEAD).getOrCreateTag().put("AdaptationPocket",pocket(diamonds));
            check(h,InventoryPressure.returnPocket(original)==1,"Only one diamond should fit before death");
            original.containerMenu.setCarried(new ItemStack(Items.IRON_SWORD));
            original.kill();
            check(h,original.isDeadOrDying(),"Expected an accepted death");
            original.doCloseContainer();
            var replacement = new ServerPlayer(original.server,original.serverLevel(),original.getGameProfile());
            replacement.connection = original.connection;
            replacement.restoreFrom(original,false);

            var inv = replacement.getInventory();
            var wheel = replacement.getItemBySlot(EquipmentSlot.HEAD);
            var remainder = diamonds.copyWithCount(4);
            var expected = pocket(remainder);
            retry(replacement);
            check(h,count(replacement,AdaptationWheel.WHEEL.get())==1 && count(replacement,Items.DIAMOND)==64
                    && expected.equals(wheel.getOrCreateTag().get("AdaptationPocket")),
                    "The wheel must keep only the undelivered diamonds through death and respawn");
            // Compaction opens exactly one slot. The retained cursor must get it before the pocket.
            inv.getItem(9).shrink(32);
            inv.getItem(10).shrink(32);
            retry(replacement);
            check(h,inv.getItem(10).is(Items.IRON_SWORD) && expected.equals(wheel.getOrCreateTag().get("AdaptationPocket")),
                    "A newly compacted slot must go to the retained cursor first");
            inv.removeItemNoUpdate(11);
            retry(replacement);
            retry(replacement);
            check(h,ItemStack.matches(inv.getItem(11),remainder) && count(replacement,Items.DIAMOND)==68
                    && count(replacement,Items.IRON_SWORD)==1 && !wheel.getOrCreateTag().contains("AdaptationPocket"),
                    "Respawn retries must return the protected cursor and the pocket remainder exactly once");
        } finally {
            rule.set(previous,original.server);
        }
        h.succeed();
    }

    private static void retry(ServerPlayer player) {
        player.tickCount += 20 - player.tickCount % 20;
        MetaServer.playerTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END,player));
    }

    private static CompoundTag pocket(ItemStack... items){
        NonNullList<ItemStack> list=NonNullList.withSize(9,ItemStack.EMPTY);for(int i=0;i<items.length;i++)list.set(i,items[i]);
        return ContainerHelper.saveAllItems(new CompoundTag(),list);
    }
    private static int count(ServerPlayer p,net.minecraft.world.item.Item item){int n=0;for(int i=0;i<p.getInventory().getContainerSize();i++)if(p.getInventory().getItem(i).is(item))n+=p.getInventory().getItem(i).getCount();return n;}
    private static void learn(ServerPlayer p,int stage){
        var key=MetaMechanic.POCKET.key;
        AdaptationEvents.state(p).hit(key,false,AdaptationProfile.ENVIRONMENT);
        int guard=40000;while(AdaptationEvents.state(p).stage(key)<stage&&guard-->0)AdaptationEvents.state(p).tick();
        if(guard<=0)throw new AssertionError("Timer did not finish "+key);
    }
    private static void check(GameTestHelper h,boolean value,String message){if(!value)h.fail(message);}
    private static ServerPlayer player(GameTestHelper h){
        ServerPlayer p=new ServerPlayer(h.getLevel().getServer(),h.getLevel(),new GameProfile(UUID.randomUUID(),"StackTest"));
        p.connection=new ServerGamePacketListenerImpl(h.getLevel().getServer(),new Connection(PacketFlow.SERVERBOUND),p);
        p.setPos(0,100,0);p.setItemSlot(EquipmentSlot.HEAD,new ItemStack(AdaptationWheel.WHEEL.get()));
        return p;
    }
}
