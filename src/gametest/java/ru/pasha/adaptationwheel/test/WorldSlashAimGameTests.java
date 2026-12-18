package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.item.ExterminationSwordItem;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.WorldSlash;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WorldSlashAimGameTests {
    private static final String BOSS="mob:minecraft:warden";
    private static final InteractionHand MAIN=InteractionHand.MAIN_HAND;

    @GameTest(template="empty")
    public static void slashLandsOnReleaseAtTheLatestYawAndHeight(GameTestHelper h) {
        var player=slasher(h);
        var sword=player.getMainHandItem();
        // Keep the three targets in the fixture's ticking chunk regardless of GameTest batch order.
        var chunk=player.chunkPosition();
        player.setPos(chunk.getMinBlockX()+13.5,player.getY(),chunk.getMinBlockZ()+1.5);
        Vec3 eye=player.getEyePosition();
        var raisedTarget=spawn(h,EntityType.ZOMBIE,eye.add(-12,3,0));
        var lowTarget=spawn(h,EntityType.ZOMBIE,eye.add(-12,-1,0));
        var originalDirection=spawn(h,EntityType.ZOMBIE,eye.add(0,3,12));
        try {
            use(player);
            h.assertTrue(player.isUsingItem()&&!ExterminationSwordItem.isParrying(player),"Holding slash mode must aim without parrying");
            h.assertTrue(raisedTarget.isAlive()&&noCost(player,sword),"Starting the aim spent resources or damaged a target");
            player.setYRot(90);
            player.setXRot(-30);
            var plane=WorldSlash.plane(player);
            h.assertTrue(Math.abs(plane.oy-eye.y-4)<1.0E-6 && plane.point(64,10)[1]==plane.point(0,-10)[1]
                    && plane.length==64 && plane.span==10,"The aimed cut must stay horizontal and cover 64 by 20 blocks");
            player.releaseUsingItem();
            h.assertTrue(!raisedTarget.isAlive()&&lowTarget.isAlive()&&originalDirection.isAlive(),
                    "The cast must use the final yaw and only intersect entities at the selected height"
                    + " (raised=" + raisedTarget.getHealth() + ", low=" + lowTarget.getHealth()
                    + ", original direction=" + originalDirection.getHealth() + ")");
            h.assertTrue(sword.getDamageValue()==3&&WorldSlash.remainingCooldown(player)==900
                    &&WorldSlash.COOLDOWN==900,"The cast should cost three durability and start a 45-second cooldown");
            use(player);
            h.assertTrue(!player.isUsingItem(),"A sword on cooldown must not start a new aim");
        } finally {
            raisedTarget.discard();
            lowTarget.discard();
            originalDirection.discard();
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void switchingOrLosingTheUnlockCancelsWithoutCost(GameTestHelper h) {
        var player=slasher(h);
        var sword=player.getMainHandItem();
        var replacement=sword.copy();

        use(player);
        player.setItemInHand(MAIN,replacement);
        player.releaseUsingItem();
        h.assertTrue(noCost(player,sword)&&noCost(player,replacement),"A different but identical sword inherited the aim");

        use(player);
        replacement.getOrCreateTag().putBoolean(WorldSlash.MODE,false);
        WorldSlash.aimTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END,player));
        h.assertTrue(!player.isUsingItem()&&noCost(player,replacement),"Losing the mode must stop the aim");
        use(player);
        h.assertTrue(ExterminationSwordItem.isParrying(player),"Ordinary use must still raise the parry guard");
        player.releaseUsingItem();
        h.assertTrue(noCost(player,replacement),"Releasing a regular parry must not cast");

        toggleMode(player);
        use(player);
        AdaptationEvents.state(player).setCategoryEnabled(BOSS,false);
        player.releaseUsingItem();
        h.assertTrue(noCost(player,replacement),"The server let the release spend resources after the unlock was disabled");

        use(player);
        h.assertTrue(!player.isUsingItem(),"A disabled unlock must also block a new aim");
        AdaptationEvents.state(player).setCategoryEnabled(BOSS,true);
        player.startUsingItem(MAIN);
        player.releaseUsingItem();
        h.assertTrue(noCost(player,replacement),"Vanilla use without an accepted aim must not cast");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void slashSparesOtherPeoplesPetsAndAllies(GameTestHelper h) {
        var level=h.getLevel();
        var player=slasher(h);
        Vec3 eye=player.getEyePosition();
        var pet=spawn(h,EntityType.WOLF,eye.add(0,0,8));
        pet.setTame(true);
        pet.setOwnerUUID(UUID.randomUUID());
        var ally=spawn(h,EntityType.COW,eye.add(2,0,9));
        var enemy=spawn(h,EntityType.ZOMBIE,eye.add(-2,0,9));
        var scoreboard=level.getScoreboard();
        var team=scoreboard.addPlayerTeam("slash_aim_test");
        try {
            team.setAllowFriendlyFire(true);
            scoreboard.addPlayerToTeam(player.getScoreboardName(),team);
            scoreboard.addPlayerToTeam(ally.getScoreboardName(),team);
            float petHealth=pet.getHealth(),allyHealth=ally.getHealth();
            use(player);
            player.releaseUsingItem();
            h.assertTrue(pet.getHealth()==petHealth&&ally.getHealth()==allyHealth&&!enemy.isAlive(),
                    "The cut must spare a pet owned by someone else and a teammate even when friendly fire is on");
        } finally {
            scoreboard.removePlayerTeam(team);
            pet.discard();
            ally.discard();
            enemy.discard();
        }
        h.succeed();
    }

    @GameTest(template="empty",batch="slash_release_geometry")
    public static void slashMissesBoxBeyondRotatedCorner(GameTestHelper h) {
        var player=slasher(h);
        player.setYRot(45);
        var plane=WorldSlash.plane(player);
        double[] end=plane.point(plane.length,plane.span);
        var outside=spawn(h,EntityType.ZOMBIE,new Vec3(end[0]-.45,plane.oy-.85,end[2]));
        var inside=spawn(h,EntityType.ZOMBIE,new Vec3(end[0]+.15,plane.oy-.85,end[2]));
        try {
            double gap=end[0]-outside.getBoundingBox().maxX;
            h.assertTrue(gap>.14&&gap<.16,"The outside hitbox must have a 0.15-block gap");
            float health=outside.getHealth();
            WorldSlash.cut(player,h.getLevel(),plane);
            h.assertTrue(outside.getHealth()==health&&!inside.isAlive(),"Only the hitbox intersecting the far corner takes damage");
        } finally {
            outside.discard();
            inside.discard();
        }
        h.succeed();
    }

    @GameTest(template="empty",batch="slash_release_geometry")
    public static void delayedSlashKeepsReleaseYawAndPitch(GameTestHelper h) {
        var player=slasher(h);
        var sword=player.getMainHandItem();
        Vec3 eye=player.getEyePosition();
        var original=spawn(h,EntityType.ZOMBIE,eye.add(0,3,28));
        var turned=spawn(h,EntityType.ZOMBIE,eye.add(28,0,0));
        var low=spawn(h,EntityType.ZOMBIE,eye.add(0,-1,28));
        try {
            use(player);
            int slot=player.getInventory().selected;
            player.setYRot(-90);
            WorldSlash.releaseInput(player,(slot+1)%9,0,-30);
            WorldSlash.releaseInput(player,slot,Float.NaN,-30);
            h.assertTrue(player.isUsingItem()&&noCost(player,sword),"Invalid releases must leave the accepted aim alone");
            WorldSlash.releaseInput(player,slot,0,-30);
            WorldSlash.releaseInput(player,slot,0,-30);
            player.releaseUsingItem();
            h.assertTrue(!original.isAlive()&&turned.isAlive()&&low.isAlive(),"Only the target at the release yaw and height is cut");
            h.assertTrue(!player.isUsingItem()&&player.getYRot()==-90&&sword.getDamageValue()==3
                    &&WorldSlash.remainingCooldown(player)==900,"Release spends one cast without changing the later view");
        } finally {
            original.discard();
            turned.discard();
            low.discard();
        }
        h.succeed();
    }

    @GameTest(template="empty",batch="world_slash_ability_cooldown",timeoutTicks=920)
    public static void slashCooldownLeavesParryAvailableAndFollowsThePlayer(GameTestHelper h) {
        var player=slasher(h);
        var sword=player.getMainHandItem();
        use(player);
        player.releaseUsingItem();
        h.assertTrue(WorldSlash.remainingCooldown(player)==900 && !player.getCooldowns().isOnCooldown(sword.getItem()),
                "Only the slash should start a 900-tick cooldown");

        player.setShiftKeyDown(true);
        player.gameMode.useItem(player,player.level(),sword,MAIN);
        player.setShiftKeyDown(false);
        player.gameMode.useItem(player,player.level(),sword,MAIN);
        h.assertTrue(!WorldSlash.selected(sword)&&ExterminationSwordItem.isParrying(player),
                "Normal server input must switch the mode and raise the guard on the cast tick");
        player.releaseUsingItem();
        var second=new ItemStack(sword.getItem());
        player.setItemInHand(MAIN,second);
        toggleMode(player);
        use(player);
        WorldSlash.cast(player,second,MAIN);
        h.assertTrue(!player.isUsingItem() && second.getDamageValue()==0 && WorldSlash.remainingCooldown(player)==900,
                "A new blade and a mode switch must not bypass or restart the ability cooldown");
        h.runAfterDelay(899,()->{
            use(player);
            h.assertTrue(WorldSlash.remainingCooldown(player)==1&&!player.isUsingItem(),"The final cooldown tick must still block a new aim");
        });
        h.runAfterDelay(900,()->{
            h.assertTrue(WorldSlash.remainingCooldown(player)==0,"The ability should be ready after 45 seconds");
            use(player);
            player.releaseUsingItem();
            h.assertTrue(second.getDamageValue()==3&&WorldSlash.remainingCooldown(player)==900,
                    "The replacement sword must be able to cast again on tick 900");
            h.succeed();
        });
    }

    private static void use(ServerPlayer player) {
        player.getMainHandItem().getItem().use(player.level(),player,MAIN);
    }

    private static void toggleMode(ServerPlayer player) {
        player.setShiftKeyDown(true);
        use(player);
        player.setShiftKeyDown(false);
    }

    private static boolean noCost(ServerPlayer player,ItemStack sword) {
        return sword.getDamageValue()==0&&WorldSlash.remainingCooldown(player)==0&&!player.getCooldowns().isOnCooldown(sword.getItem());
    }

    private static <T extends Mob> T spawn(GameTestHelper h,EntityType<T> type,Vec3 at) {
        T mob=type.create(h.getLevel());
        mob.setPos(at);
        mob.setNoAi(true);
        h.assertTrue(h.getLevel().addFreshEntity(mob),"The test mob must be in the level");
        return mob;
    }

    private static ServerPlayer slasher(GameTestHelper h) {
        var level=h.getLevel();
        var player=new ServerPlayer(level.getServer(),level,new GameProfile(UUID.randomUUID(),"SlashAimTest"));
        player.connection=new ServerGamePacketListenerImpl(level.getServer(),new Connection(PacketFlow.SERVERBOUND),player) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet,PacketSendListener listener) {}
        };
        player.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(1,0,1))).add(0,80,0));
        player.setYRot(0);
        player.setXRot(0);
        var stage=new CompoundTag();
        stage.putString("Key",BOSS);
        stage.putBoolean("Enabled",true);
        stage.putBoolean("Boss",true);
        stage.putInt("Stage",5);
        var entries=new ListTag();
        entries.add(stage);
        var tag=new CompoundTag();
        tag.putInt("Version",5);
        tag.putBoolean("Enabled",true);
        tag.put("Entries",entries);
        player.getPersistentData().put(AdaptationWheel.MOD_ID,tag);
        player.setItemSlot(EquipmentSlot.HEAD,new ItemStack(AdaptationWheel.WHEEL.get()));
        var sword=new ItemStack(AdaptationWheel.EXTERMINATION_SWORD.get());
        player.setItemInHand(MAIN,sword);
        toggleMode(player);
        h.assertTrue(WorldSlash.selected(sword)&&WorldSlash.unlocked(player),"The saved stage V must unlock the sword mode");
        return player;
    }
}
