package ru.pasha.adaptationwheel.server;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import ru.pasha.adaptationwheel.item.BladeGuard;
import ru.pasha.adaptationwheel.net.WheelNetwork;

/** Sweeps incoming projectiles against the raised blade before vanilla hits the defender's body. */
public final class ProjectileParry {
    private record Release(long tick,Vec3 velocity,boolean noGravity) {}
    private static final Map<Projectile,Release> HELD=new WeakHashMap<>();
    private ProjectileParry() {}

    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent event) {
        if(event.phase!=TickEvent.Phase.START || !(event.level instanceof ServerLevel level))return;
        for(var it=HELD.entrySet().iterator();it.hasNext();) {
            var entry=it.next(); Projectile shot=entry.getKey(); Release release=entry.getValue();
            if(shot.isRemoved()){it.remove();continue;}
            if(shot.level()!=level)continue;
            if(level.getGameTime()>=release.tick()) {
                shot.setNoGravity(release.noGravity()); shot.setDeltaMovement(release.velocity());
                shot.hurtMarked=true; WheelNetwork.parryProjectile(shot);
                it.remove();
            } else shot.setDeltaMovement(Vec3.ZERO);
        }
        for(ServerPlayer player:level.players()) {
            if(!player.isUsingItem() || !player.getUseItem().is(ru.pasha.adaptationwheel.AdaptationWheel.EXTERMINATION_SWORD.get())
                    || !AdaptationEvents.active(player))continue;
            for(Projectile shot:level.getEntitiesOfClass(Projectile.class,player.getBoundingBox().inflate(8)))
                tryParry(shot,player);
        }
    }
    public static boolean tryParry(Projectile shot,ServerPlayer player) {
        if(HELD.containsKey(shot) || shot.isRemoved() || !(shot.getOwner() instanceof LivingEntity attacker)
                || !ExterminationSwordEvents.learnedGuard(player,attacker))return false;
        Vec3 point=contact(shot,player);
        if(point==null)return false;
        Vec3 target=attacker.position().add(0,attacker.getBbHeight()*.65,0);
        double speed=Math.max(.6,Math.min(4,shot.getDeltaMovement().length()));
        Vec3 returned=target.subtract(point).normalize().scale(speed);
        GuidedShots.reflected(shot);
        if(shot instanceof AbstractArrow) {
            // Vanilla uses the owner for both Loyalty's return and trident pickup.
            Entity owner=shot instanceof ThrownTrident trident && trident.getEntityData().get(TridentData.LOYALTY)>0
                    ?attacker:player;
            applyReflection(shot,owner,point,Vec3.ZERO);
            HELD.put(shot,new Release(player.level().getGameTime()+2,returned,shot.isNoGravity()));
            shot.setNoGravity(true);
        } else applyReflection(shot,player,point,returned);
        shot.hurtMarked=true;
        ExterminationSwordEvents.projectileParried(player,attacker,point);
        WheelNetwork.parryProjectile(shot);
        return true;
    }

    /** Shared by the server sweep and client-side impact prediction. */
    public static Vec3 contact(Projectile shot,Player defender) {
        // FishingHook.setOwner also changes the player's active fishing line.
        if(shot instanceof FishingHook)return null;
        if(shot instanceof ThrownTrident trident && trident.isNoPhysics())return null;
        if(shot.getOwner() instanceof Player shooter && !shooter.canHarmPlayer(defender))return null;
        Vec3 velocity=shot.getDeltaMovement();
        if(velocity.dot(defender.getLookAngle())>=-.01)return null;
        Vec3 start=shot.position();
        Vec3 point=BladeGuard.contact(defender,start,start.add(velocity));
        if(point==null)return null;
        HitResult obstruction=shot.level().clip(new ClipContext(start,point,
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,shot));
        if(obstruction.getType()!=HitResult.Type.MISS)return null;

        // The defender's own body impact can trigger the parry. Other targets use
        // the projectile's vanilla hit predicate and swept hitbox up to the blade.
        var hit=ProjectileUtil.getEntityHitResult(shot.level(),shot,start,point,
                shot.getBoundingBox().expandTowards(velocity).inflate(1),
                entity -> entity!=defender && VanillaCollision.canHit(shot,entity));
        if(hit==null)return point;
        if(shot instanceof AbstractArrow && shot.getOwner() instanceof Player archer
                && hit.getEntity() instanceof Player target && !archer.canHarmPlayer(target))return point;
        return null;
    }

    private static final class TridentData {
        private static final EntityDataAccessor<Byte> LOYALTY=
                ObfuscationReflectionHelper.getPrivateValue(ThrownTrident.class,null,"f_37558_");
    }

    private static final class VanillaCollision {
        // Virtual dispatch preserves leftOwner and subclass rules such as arrow piercing.
        private static final Method CAN_HIT=ObfuscationReflectionHelper.findMethod(Projectile.class,"m_5603_",Entity.class);

        private static boolean canHit(Projectile shot,Entity entity) {
            try {
                return (boolean)CAN_HIT.invoke(shot,entity);
            } catch(ReflectiveOperationException failure) {
                throw new IllegalStateException("Could not check projectile collision",failure);
            }
        }
    }

    /** Applies the same reflected state on the server and when the client receives it. */
    public static void applyReflection(Projectile shot,Entity owner,Vec3 position,Vec3 velocity) {
        if(shot instanceof AbstractArrow arrow) {
            var pickup=arrow.pickup;
            arrow.setOwner(owner);
            arrow.pickup=pickup;
        } else shot.setOwner(owner);
        shot.setPos(position);
        shot.setDeltaMovement(velocity);
        if(shot instanceof AbstractHurtingProjectile ball) {
            double power=Math.sqrt(ball.xPower*ball.xPower+ball.yPower*ball.yPower+ball.zPower*ball.zPower);
            Vec3 acceleration=velocity.normalize().scale(power);
            ball.xPower=acceleration.x;
            ball.yPower=acceleration.y;
            ball.zPower=acceleration.z;
        }
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event){HELD.clear();}
}
