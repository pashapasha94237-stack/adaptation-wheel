package ru.pasha.adaptationwheel.server;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.projectile.ShulkerBullet;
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
import ru.pasha.adaptationwheel.item.ExterminationSwordItem;
import ru.pasha.adaptationwheel.net.ParryNetwork;
import ru.pasha.adaptationwheel.net.WheelNetwork;

/** Sweeps incoming projectiles against the raised blade before vanilla hits the defender's body. */
public final class ProjectileParry {
    private record Release(long tick,Vec3 velocity,boolean noGravity,LivingEntity attacker,int stage) {}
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
                if (release.stage() >= 4) ReturnFlight.guide(shot,release.attacker(),release.stage());
                shot.hurtMarked=true; WheelNetwork.parryProjectile(shot);
                it.remove();
            } else shot.setDeltaMovement(Vec3.ZERO);
        }
        for(ServerPlayer player:level.players()) {
            if (!ExterminationSwordItem.isParrying(player) || !AdaptationEvents.active(player)) continue;
            var shots = level.getEntitiesOfClass(Projectile.class, player.getBoundingBox().inflate(10));
            if (shots.isEmpty()) continue;
            if (!BladeGuard.locked(player)) {
                BladeGuard.Intercept next = null;
                Projectile approaching = null;
                for (Projectile shot : shots) {
                    if (!(shot.getOwner() instanceof LivingEntity attacker) || HELD.containsKey(shot)
                            || !ExterminationSwordEvents.learnedGuard(player, attacker) || !incoming(shot, player)) continue;
                    var intercept = BladeGuard.predict(shot, player);
                    if (intercept != null && (next == null || intercept.ticks() < next.ticks())) {
                        next = intercept;
                        approaching = shot;
                    }
                }
                if (next != null) {
                    // Settle into the pose before impact. One physical pose for the entire sweep.
                    float fraction = (float) Math.min(1, (6 - next.ticks()) / 4);
                    ParryNetwork.pose(player, BladeGuard.rest(player).blend(next.pose(), fraction), false);
                    // Spawn tracking can reset an arrow's position while the client has already
                    // applied a tick of gravity. Send its real pre-step velocity during approach.
                    if (approaching instanceof AbstractArrow && next.ticks() > 1)
                        level.getChunkSource().broadcast(approaching,
                                new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(approaching));
                }
            }
            for (Projectile shot : shots) tryParry(shot,player);
        }
    }
    public static boolean tryParry(Projectile shot,ServerPlayer player) {
        if(HELD.containsKey(shot) || shot.isRemoved() || !(shot.getOwner() instanceof LivingEntity attacker)
                || !ExterminationSwordEvents.learnedGuard(player,attacker))return false;
        Vec3 point=contact(shot,player);
        if(point==null)return false;
        var state = AdaptationEvents.state(player);
        String key = DamageCategories.forEntity(attacker);
        int stage = state.existenceAdapted(key) ? 5 : state.stage(key);
        double speed=Math.max(.6,Math.min(4,shot.getDeltaMovement().length()));
        var aim = ParryAim.manual(player) ? ParryAim.aim(player, point) : null;
        Vec3 returned = aim != null ? ReturnFlight.aimed(shot, point, aim.point(), speed)
                : ReturnFlight.velocity(shot, attacker, point, speed, stage);
        ParryNetwork.pose(player, BladeGuard.current(player, 0), true);
        GuidedShots.reflected(shot);
        ReturnFlight.forget(shot);
        if(shot instanceof AbstractArrow) {
            // Vanilla uses the owner for both Loyalty's return and trident pickup.
            Entity owner=shot instanceof ThrownTrident trident && trident.getEntityData().get(TridentData.LOYALTY)>0
                    ?attacker:player;
            applyReflection(shot,owner,point,Vec3.ZERO);
            HELD.put(shot,new Release(player.level().getGameTime()+2,returned,shot.isNoGravity(),attacker,aim != null ? 0 : stage));
            shot.setNoGravity(true);
        } else {
            applyReflection(shot,player,point,returned);
            if (shot instanceof ShulkerBullet bullet) ShulkerHoming.retarget(bullet, aim == null ? attacker : aim.entity());
        }
        shot.hurtMarked=true;
        ExterminationSwordEvents.projectileParried(player,attacker,point);
        WheelNetwork.parryProjectile(shot);
        return true;
    }

    private static boolean incoming(Projectile shot,Player defender) {
        // FishingHook.setOwner also changes the player's active fishing line.
        if(shot instanceof FishingHook||GuidedShots.embedded(shot))return false;
        if(shot instanceof ThrownTrident trident && trident.isNoPhysics())return false;
        if(shot.getOwner() instanceof Player shooter && !shooter.canHarmPlayer(defender))return false;
        return shot.getDeltaMovement().dot(defender.getLookAngle()) < -.01;
    }

    /** Shared by the server sweep and client-side impact prediction. */
    public static Vec3 contact(Projectile shot,Player defender) {
        if (!incoming(shot, defender)) return null;
        Vec3 velocity=shot.getDeltaMovement();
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

    private static final class ShulkerHoming {
        private static final java.lang.reflect.Field TARGET=ObfuscationReflectionHelper.findField(ShulkerBullet.class,"f_37312_");
        private static final Method SELECT_DIRECTION=ObfuscationReflectionHelper.findMethod(ShulkerBullet.class,"m_37348_",Direction.Axis.class);

        static void retarget(ShulkerBullet bullet,LivingEntity attacker) {
            try {
                TARGET.set(bullet,attacker);
                // Replace the old steering vector immediately, allowing vanilla to choose any axis.
                if (attacker != null) SELECT_DIRECTION.invoke(bullet,(Direction.Axis)null);
            } catch(ReflectiveOperationException failure) {
                throw new IllegalStateException("Could not redirect shulker bullet homing",failure);
            }
        }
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
