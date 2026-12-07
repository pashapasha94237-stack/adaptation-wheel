package ru.pasha.adaptationwheel.server;

import com.google.common.collect.MapMaker;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ru.pasha.adaptationwheel.AdaptationConfig;
import ru.pasha.adaptationwheel.core.SlashPlane;
import ru.pasha.adaptationwheel.item.ExterminationSwordItem;

/**
 * Instant server-side cut along a horizontal plane: it passes through walls and hits eligible
 * creatures the plane crosses. The visible tear travels outward over a few ticks; blocks are cut
 * only when the server option allows it. Infinity bypass exists only inside this attack's damage callback.
 */
public final class WorldSlash {
    public static final String MODE="AdaptationWorldSlash";
    public static final double LENGTH=64,SPAN=10,THICKNESS=3;
    private static final double FOCUS_DISTANCE=8;
    public static final int COOLDOWN=45*20;
    /** 150 hearts. */
    public static final float DAMAGE=300;
    private static final int TRAVEL_TICKS=6,MAX_CUT_BLOCKS=4096;
    public static final ResourceKey<DamageType> TYPE=ResourceKey.create(Registries.DAMAGE_TYPE,new ResourceLocation("adaptationwheel","world_slash"));
    private static final ThreadLocal<UUID> ATTACKER=new ThreadLocal<>();
    private record Aim(ItemStack sword,ResourceKey<Level> dimension,int slot,String unlockSource){}
    private static final Map<ServerPlayer,Aim> AIMING=new MapMaker().weakKeys().makeMap();
    private record Travel(ServerLevel level,ServerPlayer caster,SlashPlane plane,boolean cutBlocks,int[] cut,int[] tick){}
    private static final List<Travel> TRAVELLING=new ArrayList<>();
    private static final ParticleOptions TEAR=new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(0.02F,0.0F,0.03F),3.0F);
    private WorldSlash() {}

    public static boolean unlocked(ServerPlayer player) {
        return unlockSource(player)!=null;
    }

    private static String unlockSource(ServerPlayer player) {
        if(!AdaptationEvents.active(player))return null;
        var state=AdaptationEvents.state(player);
        return state.snapshots().stream().filter(entry->entry.boss()&&entry.key().startsWith("mob:"))
                .map(entry->entry.key()).filter(state::existenceAdapted).findFirst().orElse(null);
    }
    public static boolean selected(ItemStack stack) {
        return stack.hasTag()&&stack.getTag().getBoolean(MODE);
    }
    public static void toggle(ServerPlayer player,ItemStack stack) {
        if(!selected(stack)&&!unlocked(player)) {
            player.displayClientMessage(Component.translatable("message.adaptationwheel.world_slash_locked"),true);
            return;
        }
        boolean selected=!selected(stack);
        if(!selected&&AIMING.containsKey(player))player.stopUsingItem();
        stack.getOrCreateTag().putBoolean(MODE,selected);
        player.displayClientMessage(Component.translatable(selected?"message.adaptationwheel.world_slash_on":"message.adaptationwheel.world_slash_off"),true);
    }
    public static boolean bypassing(ServerPlayer player) {
        return player.getUUID().equals(ATTACKER.get())&&unlocked(player);
    }
    public static boolean isAttack(DamageSource source) {
        return source.is(TYPE)&&source.getEntity() instanceof ServerPlayer player&&player.getUUID().equals(ATTACKER.get());
    }
    public static SlashPlane plane(ServerPlayer player) {
        return plane(player.getEyePosition(),player.getYRot(),player.getXRot());
    }

    /** Pitch sets the height at a fixed distance along the sightline. Yaw alone sets the plane's heading. */
    public static SlashPlane plane(Vec3 eye,float yaw,float pitch) {
        double heading=Math.toRadians(yaw);
        double height=eye.y-FOCUS_DISTANCE*Math.sin(Math.toRadians(pitch));
        return SlashPlane.of(eye.x,height,eye.z,-Math.sin(heading),0,Math.cos(heading),0,LENGTH,SPAN,THICKNESS);
    }

    public static void beginAim(ServerPlayer player,ItemStack stack) {
        if(player.isUsingItem() || !holdingSword(player,stack) || !selected(stack)
                || player.getCooldowns().isOnCooldown(stack.getItem()))return;
        String source=unlockSource(player);
        if(source==null) {
            player.displayClientMessage(Component.translatable("message.adaptationwheel.world_slash_locked"),true);
            return;
        }
        player.startUsingItem(InteractionHand.MAIN_HAND);
        if(player.isUsingItem()&&player.getUseItem()==stack)
            AIMING.put(player,new Aim(stack,player.level().dimension(),player.getInventory().selected,source));
    }

    public static void releaseAim(ServerPlayer player,ItemStack stack) {
        Aim aim=AIMING.remove(player);
        if(aim!=null&&aim.sword()==stack&&validAim(player,aim))performCast(player,stack,InteractionHand.MAIN_HAND);
    }

    public static void stopAim(ServerPlayer player) {
        AIMING.remove(player);
    }

    @SubscribeEvent public static void aimTick(TickEvent.PlayerTickEvent event) {
        if(event.phase!=TickEvent.Phase.END || !(event.player instanceof ServerPlayer player))return;
        Aim aim=AIMING.get(player);
        if(aim!=null&&!validAim(player,aim)) {
            stopAim(player);
            if(player.isUsingItem()&&player.getUsedItemHand()==InteractionHand.MAIN_HAND)player.stopUsingItem();
        }
    }

    private static boolean validAim(ServerPlayer player,Aim aim) {
        ItemStack stack=aim.sword();
        return player.isUsingItem()&&player.getUsedItemHand()==InteractionHand.MAIN_HAND&&player.getUseItem()==stack
                &&holdingSword(player,stack)&&player.level().dimension().equals(aim.dimension())
                &&player.getInventory().selected==aim.slot()&&selected(stack)
                &&!player.getCooldowns().isOnCooldown(stack.getItem())&&AdaptationEvents.active(player)
                &&(AdaptationEvents.state(player).existenceAdapted(aim.unlockSource())||unlocked(player));
    }

    private static boolean holdingSword(ServerPlayer player,ItemStack stack) {
        return player.isAlive()&&!player.isSpectator()&&player.getMainHandItem()==stack
                &&stack.getItem() instanceof ExterminationSwordItem;
    }

    /** Direct server entry point for callers that already supply a held sword. Item input goes through releaseAim. */
    public static void cast(ServerPlayer player,ItemStack stack,InteractionHand hand) {
        if(hand!=InteractionHand.MAIN_HAND||!holdingSword(player,stack))return;
        if(!unlocked(player)) {
            player.displayClientMessage(Component.translatable("message.adaptationwheel.world_slash_locked"),true);
            return;
        }
        if(player.getCooldowns().isOnCooldown(stack.getItem()))return;
        performCast(player,stack,hand);
    }

    private static void performCast(ServerPlayer player,ItemStack stack,InteractionHand hand) {
        player.getCooldowns().addCooldown(stack.getItem(),COOLDOWN);
        var level=player.serverLevel();SlashPlane plane=plane(player);
        int hit=cut(player,level,plane);
        boolean blocks=AdaptationConfig.SPEC.isLoaded()&&AdaptationConfig.WORLD_SLASH_CUTS_BLOCKS.get();
        travel(player,plane,blocks);
        level.playSound(null,player.blockPosition(),SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,3.0F,0.5F);
        level.playSound(null,player.blockPosition(),SoundEvents.WARDEN_SONIC_BOOM,SoundSource.PLAYERS,1.2F,1.7F);
        player.swing(hand,true);
        stack.hurtAndBreak(3,player,p->p.broadcastBreakEvent(hand));
        if(hit>0)player.displayClientMessage(Component.translatable("message.adaptationwheel.world_slash_hit",hit),true);
        WheelAdvancements.award(player,WheelAdvancements.WORLD_SLASH);
    }
    /** Damages every creature the plane crosses, through walls. Returns how many were cut. */
    public static int cut(ServerPlayer player,ServerLevel level,SlashPlane plane){
        double[] r=plane.bounds();
        Set<LivingEntity> targets=new LinkedHashSet<>();
        for(Entity e:level.getEntities(player,new AABB(r[0],r[1],r[2],r[3],r[4],r[5]),e->e.isAlive()&&!e.isSpectator())){
            var box=e.getBoundingBox();
            if(!plane.hits((box.minX+box.maxX)/2,(box.minY+box.maxY)/2,(box.minZ+box.maxZ)/2,box.getXsize()/2,box.getYsize()/2,box.getZsize()/2))continue;
            if(e instanceof EnderDragonPart part)targets.add(part.parentMob);
            else if(e instanceof LivingEntity living)targets.add(living);
        }
        int hit=0;
        UUID previous=ATTACKER.get();ATTACKER.set(player.getUUID());
        try {
            for(LivingEntity target:targets) {
                if(target==player||!target.isAlive())continue;
                if(target instanceof Player other&&!player.canHarmPlayer(other))continue;
                if(player.isAlliedTo(target)||target.isAlliedTo(player))continue;
                if(target instanceof OwnableEntity pet&&pet.getOwnerUUID()!=null
                        ||target instanceof TamableAnimal animal&&animal.isTame()
                        ||target instanceof AbstractHorse horse&&horse.isTamed())continue;
                var source=new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(TYPE),player);
                // Damage type tags bypass armor and resistance. Exclude absorption here so
                // the damage left after the Wheel's mitigation goes straight to health.
                float absorption=target.getAbsorptionAmount();
                target.setAbsorptionAmount(0);
                try {
                    boolean damaged=target instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon dragon
                        ?dragon.hurt(dragon.head,source,DAMAGE):target.hurt(source,DAMAGE);
                    if(damaged)hit++;
                } finally { target.setAbsorptionAmount(target.getAbsorptionAmount()+absorption); }
            }
        } finally {
            if(previous==null)ATTACKER.remove();else ATTACKER.set(previous);
        }
        return hit;
    }
    /** Starts the visible tear (and, if allowed, the block cut) along the plane. */
    public static void travel(ServerPlayer player,SlashPlane plane,boolean cutBlocks){
        TRAVELLING.add(new Travel(player.serverLevel(),player,plane,cutBlocks,new int[1],new int[1]));
    }
    /** The visible tear runs from the blade to the far end over {@link #TRAVEL_TICKS} ticks. */
    @SubscribeEvent public static void travel(TickEvent.ServerTickEvent event){
        if(event.phase!=TickEvent.Phase.END||TRAVELLING.isEmpty())return;
        for(Iterator<Travel> it=TRAVELLING.iterator();it.hasNext();){
            Travel t=it.next();int step=t.tick[0]++;
            if(step>=TRAVEL_TICKS||!t.level.getServer().isRunning()){it.remove();continue;}
            double from=LENGTH*step/TRAVEL_TICKS,to=LENGTH*(step+1)/TRAVEL_TICKS;
            List<ServerPlayer> viewers=new ArrayList<>();
            for(ServerPlayer p:t.level.players())if(p.distanceToSqr(t.plane.ox,t.plane.oy,t.plane.oz)<192*192)viewers.add(p);
            ServerPlayer caster=t.caster.isRemoved()?null:t.caster;
            // Half-block steps keep the cut through blocks continuous; particles use every other step and
            // nothing is drawn in the first blocks, where particles at the eye would only blind the caster.
            int row=(int)Math.round(Math.max(1,from)*2);
            for(double d=row/2.0;d<to;d+=.5,row++){
                boolean draw=d>=4&&row%2==0;
                if(!draw&&(!t.cutBlocks||caster==null||t.cut[0]>=MAX_CUT_BLOCKS))continue;
                int n=0;
                for(double s=-SPAN;s<=SPAN;s+=.35,n++){
                    double[] p=t.plane.point(d,s);
                    BlockPos pos=BlockPos.containing(p[0],p[1],p[2]);BlockState state=loadedBlock(t.level,pos);
                    boolean solid=state!=null&&!state.isAir();
                    if(solid&&t.cutBlocks&&caster!=null&&t.cut[0]<MAX_CUT_BLOCKS&&cuttable(t.level,pos,state,caster)){
                        t.level.setBlock(pos,Blocks.AIR.defaultBlockState(),3);t.cut[0]++;
                    }
                    if(!draw)continue;
                    // The tear itself: a thin black line of dust along the plane, ink here and there, a white sweep at the blade's edges.
                    send(viewers,TEAR,p,0,0,0,1,0);
                    if(n%8==0&&d>=8)send(viewers,ParticleTypes.SQUID_INK,p,0,0,0,1,0);
                    if(Math.abs(s)>SPAN-.5||n%15==0)send(viewers,ParticleTypes.SWEEP_ATTACK,p,0,0,0,1,0);
                    if(solid&&n%5==0)send(viewers,ParticleTypes.CAMPFIRE_COSY_SMOKE,p,0,1,0,0,.07);
                }
            }
        }
    }
    private static BlockState loadedBlock(ServerLevel level,BlockPos pos){
        if(level.isOutsideBuildHeight(pos))return null;
        var chunk=level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()),
                SectionPos.blockToSectionCoord(pos.getZ()));
        return chunk==null?null:chunk.getBlockState(pos);
    }

    @SubscribeEvent public static void stopped(ServerStoppedEvent event){
        TRAVELLING.removeIf(travel->travel.level.getServer()==event.getServer());
        AIMING.keySet().removeIf(player->player.serverLevel().getServer()==event.getServer());
    }

    private static boolean cuttable(ServerLevel level,BlockPos pos,BlockState state,ServerPlayer caster){
        if(state.getDestroySpeed(level,pos)<0||state.hasBlockEntity()||!state.getFluidState().isEmpty())return false;
        if(!level.mayInteract(caster,pos))return false;
        // Claim/protection mods veto block breaking through this event.
        return !MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level,pos,state,caster));
    }
    /** Forced particles so the whole length is visible, not only the vanilla 32 blocks; count 0 makes (dx,dy,dz)*speed a velocity. */
    private static void send(List<ServerPlayer> viewers,ParticleOptions type,double[] p,double dx,double dy,double dz,int count,double speed){
        for(ServerPlayer v:viewers)v.serverLevel().sendParticles(v,type,true,p[0],p[1],p[2],count,dx,dy,dz,speed);
    }
}
