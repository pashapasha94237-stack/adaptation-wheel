package ru.pasha.adaptationwheel.server;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.SpectralArrow;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.pasha.adaptationwheel.AdaptationWheel;

/** Launch vectors and brief server-side steering for arrows released from a parry. */
@Mod.EventBusSubscriber(modid = AdaptationWheel.MOD_ID)
public final class ReturnFlight {
    private static final double MAX_SPEED = 4;
    private static final int HOLD_TICKS = 2;
    private static final int IV_TICKS = 4, V_TICKS = 8;
    private record Flight(Player owner, LivingEntity target, int stage, long released) {}
    private static final Map<ServerLevel, Map<Projectile, Flight>> FLIGHTS = new IdentityHashMap<>();

    private ReturnFlight() {}

    /** May be called before ownership changes. ProjectileParry checks the incoming PvP contact. */
    public static Vec3 velocity(Projectile shot, LivingEntity attacker, Vec3 point, double speed, int stage) {
        speed = launchSpeed(speed);
        if (speed == 0 || shot.isRemoved() || (arrow(shot) && shot.noPhysics)) return Vec3.ZERO;
        if (!visibleTarget(shot, attacker, point)) {
            // With no lock, deflect along the incoming path. A stationary held arrow simply drops.
            return directed(shot.getDeltaMovement(), -speed);
        }
        Vec3 delta = body(attacker).subtract(point);
        if (stage < 2 || !arrow(shot)) return directed(delta, speed);
        Vec3 movement = stage >= 3 ? motion(attacker) : Vec3.ZERO;
        // The vector is normally sampled at contact, two ticks before the first flight step.
        if (shot.getOwner() == attacker) delta = delta.add(movement.scale(HOLD_TICKS));
        return trajectory(shot, delta, movement, speed, stage);
    }

    /** Fixed world point from the manual sight. Never acquires a target or starts guidance. */
    public static Vec3 aimed(Projectile shot, Vec3 point, Vec3 target, double speed) {
        speed = launchSpeed(speed);
        if (speed == 0 || shot.isRemoved() || (arrow(shot) && shot.noPhysics)) return Vec3.ZERO;
        Vec3 delta = target.subtract(point);
        if (!arrow(shot) || !clear(shot, point, target)) return directed(delta, speed);
        return trajectory(shot, delta, Vec3.ZERO, speed, 2);
    }

    private static double launchSpeed(double speed) {
        return Double.isFinite(speed) && speed > 0 ? Mth.clamp(speed, .6, MAX_SPEED) : 0;
    }

    private static Vec3 directed(Vec3 delta, double speed) {
        double length = delta.length();
        return Double.isFinite(length) && length > 1e-7 ? delta.scale(speed / length) : Vec3.ZERO;
    }

    private static boolean arrow(Projectile shot) {
        return shot instanceof Arrow || shot instanceof SpectralArrow;
    }

    private static Vec3 body(LivingEntity target) {
        return target.position().add(0, target.getBbHeight() * .65, 0);
    }

    private static Vec3 motion(LivingEntity target) {
        Vec3 v = target.getDeltaMovement();
        // A server player's horizontal motion can come entirely from movement packets.
        if (target instanceof Player && target.tickCount > 0) {
            Vec3 step = target.position().subtract(target.xOld, target.yOld, target.zOld);
            if (step.lengthSqr() > 1e-6 && step.lengthSqr() <= 1) v = step;
        }
        if (target.onGround() && v.y < 0) v = v.multiply(1, 0, 1);
        return v.lengthSqr() <= 1 ? v : Vec3.ZERO;
    }

    private static Vec3 trajectory(Projectile shot, Vec3 delta, Vec3 motion, double speed, int stage) {
        if (delta.lengthSqr() < 1e-12) return Vec3.ZERO;
        double drag = shot.isInWater() ? .6F : .99F;
        double gravity = shot.isNoGravity() ? 0 : .05F;
        int leadTicks = stage >= 5 ? 30 : 20;
        // AbstractArrow moves first, then applies drag and gravity. Split displacement into
        // travel along the launch direction and accumulated vertical drop. The first crossing
        // gives the low arc. Interpolate within the tick, just like vanilla's swept collision.
        double travel = 0, step = speed, drop = 0, fall = 0;
        Vec3 previous = delta, best = delta;
        double previousGap = delta.length(), bestGap = previousGap;
        for (int tick = 1; tick <= 100; tick++) {
            travel += step;
            drop += fall;
            Vec3 needed = delta.add(motion.scale(Math.min(tick, leadTicks))).add(0, drop, 0);
            double gap = needed.length() - travel;
            if (gap <= 0) {
                double fraction = previousGap / (previousGap - gap);
                return directed(previous.lerp(needed, fraction), speed);
            }
            if (gap < bestGap) {
                best = needed;
                bestGap = gap;
            }
            previous = needed;
            previousGap = gap;
            step *= drag;
            fall = fall * drag + gravity;
        }
        // Out of range: keep the closest approach at the supplied speed.
        return directed(best, speed);
    }

    private static boolean visibleTarget(Projectile shot, LivingEntity target, Vec3 point) {
        if (target == null || target.level() != shot.level() || !target.isAlive() || target.isSpectator()
                || !target.isAttackable() || target.isInvulnerable()) return false;
        if (target instanceof Player player) {
            if (player.isCreative() || !(shot.level() instanceof ServerLevel level)
                    || !level.getServer().isPvpAllowed() || !(shot.getOwner() instanceof Player owner)) return false;
            if (owner != player && (!owner.canHarmPlayer(player) || !player.canHarmPlayer(owner))) return false;
        }
        if (shot.getOwner() instanceof Player owner && owner != target && target.isInvisibleTo(owner)) return false;
        return clear(shot, point, body(target));
    }

    private static boolean clear(Projectile shot, Vec3 from, Vec3 to) {
        // Never load terrain to follow a distant or teleported target.
        if (!(from.distanceToSqr(to) <= 192 * 192) || !shot.level().hasChunksAt(
                Mth.floor(Math.min(from.x, to.x)), Mth.floor(Math.min(from.z, to.z)),
                Mth.floor(Math.max(from.x, to.x)), Mth.floor(Math.max(from.z, to.z)))) return false;
        var hit = shot.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, shot));
        return hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(to) < 1e-8;
    }

    /** Called once on automatic release, after restoring gravity, owner and launch velocity. */
    public static void guide(Projectile shot, LivingEntity attacker, int stage) {
        forget(shot);
        if (stage < 4 || !(shot.level() instanceof ServerLevel level) || !arrow(shot)
                || !(shot.getOwner() instanceof Player owner) || owner == attacker
                || shot.isRemoved() || shot.noPhysics || GuidedShots.embedded(shot)
                || !visibleTarget(shot, attacker, shot.position())) return;
        FLIGHTS.computeIfAbsent(level, ignored -> new IdentityHashMap<>())
                .put(shot, new Flight(owner, attacker, stage, level.getGameTime()));
    }

    public static void forget(Projectile shot) {
        if (!(shot.level() instanceof ServerLevel level)) return;
        var flights = FLIGHTS.get(level);
        if (flights == null) return;
        flights.remove(shot);
        if (flights.isEmpty()) FLIGHTS.remove(level);
    }

    @SubscribeEvent
    public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.START || !(event.level instanceof ServerLevel level)) return;
        var flights = FLIGHTS.get(level);
        if (flights == null) return;
        long now = level.getGameTime();
        flights.entrySet().removeIf(entry -> {
            Flight flight = entry.getValue();
            long age = now - flight.released();
            if (age == 0) return false; // Independent of the release handler's registration order.
            int limit = flight.stage() >= 5 ? V_TICKS : IV_TICKS;
            return age < 0 || age > limit || !correct(level, entry.getKey(), flight) || age == limit;
        });
        if (flights.isEmpty()) FLIGHTS.remove(level);
    }

    private static boolean correct(ServerLevel level, Projectile shot, Flight flight) {
        Player owner = flight.owner();
        LivingEntity target = flight.target();
        if (shot.isRemoved() || shot.level() != level || shot.noPhysics || GuidedShots.embedded(shot)
                || shot.getOwner() != owner || !owner.isAlive() || owner.level() != level || owner.isSpectator()
                || !visibleTarget(shot, target, shot.position())) return false;
        Vec3 current = shot.getDeltaMovement();
        double speed = current.length();
        Vec3 delta = body(target).subtract(shot.position());
        if (!Double.isFinite(speed) || speed < .05 || current.dot(delta) <= 0) return false;
        Vec3 wanted = trajectory(shot, delta, motion(target), speed, flight.stage());
        if (current.dot(wanted) <= 0) return false;
        double error = current.distanceTo(wanted) / speed;
        if (error < 1e-5) return true;
        // Limit the turn per tick and retain the speed left by vanilla drag and gravity.
        boolean fifth = flight.stage() >= 5;
        double blend = fifth ? Math.min(1, .20 / error) : Math.min(.5, .10 / error);
        shot.setDeltaMovement(directed(current.lerp(wanted, blend), speed));
        shot.hasImpulse = true;
        shot.hurtMarked = true;
        return true;
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) FLIGHTS.remove(level);
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        FLIGHTS.clear();
    }
}
