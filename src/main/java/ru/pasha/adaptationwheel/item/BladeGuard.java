package ru.pasha.adaptationwheel.item;

import com.google.common.collect.MapMaker;
import java.util.Map;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** One shoulder transform drives both the visible arm and the collision model. */
public final class BladeGuard {
    public static final float ARM_PITCH = -1.7F;
    private static final float SCALE = .9375F;
    // Entity.equals uses the numeric id shared by the client and the integrated server.
    // Weak identity keys keep both timelines separate, including after a respawn.
    private static final Map<LivingEntity, Motion> MOTIONS = new MapMaker().weakKeys().makeMap();

    // Blade and bevel cuboids from extermination_sword_worn.json, in model pixels.
    // The wrist, wrapping and guard cannot catch shots.
    private static final AABB[] STEEL = {
        new AABB(5.5, 8, 7, 10.5, 22, 9),
        new AABB(6, 22, 7, 10, 26, 9),
        new AABB(6.5, 26, 7.1, 9.5, 28.5, 8.9),
        new AABB(7, 28.5, 7.25, 9, 30.5, 8.75),
        new AABB(7.5, 30.5, 7.5, 8.5, 32, 8.5),
        new AABB(5.25, 8, 7.5, 5.75, 22, 8.5),
        new AABB(10.25, 8, 7.5, 10.75, 22, 8.5),
        new AABB(5.75, 22, 7.5, 6.25, 26, 8.5),
        new AABB(9.75, 22, 7.5, 10.25, 26, 8.5),
        new AABB(7.5, 8, 6.75, 8.5, 27, 9.25)
    };

    private BladeGuard() {}

    public record Pose(float pitch, float yaw, float roll) {
        public Pose(float pitch, float yaw) { this(pitch, yaw, 0); }
        public Pose blend(Pose target, float t) {
            return new Pose(Mth.lerp(t, pitch, target.pitch), Mth.lerp(t, yaw, target.yaw), Mth.lerp(t, roll, target.roll));
        }

        /** ModelPart applies Z, Y, X after the body rotation. Preserve pitch past 90 degrees. */
        public Pose relativeToBody(float headTurn) {
            if (headTurn == 0) return this;
            if (roll == 0) return new Pose(pitch, yaw + headTurn, 0);
            var m = new org.joml.Matrix3f().rotationY(headTurn).rotateZYX(roll, yaw, pitch);
            double c = Math.hypot(m.m00(), m.m01());
            float y = (float)Math.atan2(-m.m02(), c);
            if (c < 1E-6) return new Pose((float)Math.atan2(-m.m21(), m.m11()), y, 0);
            return new Pose((float)Math.atan2(m.m12(), m.m22()), y, (float)Math.atan2(m.m01(), m.m00()));
        }
    }

    private record Motion(Pose from, Pose to, int start, int side, boolean impact) {}
    public record Intercept(Pose pose, double ticks) {}

    private static int side(LivingEntity player) {
        boolean main = player.getUsedItemHand() == InteractionHand.MAIN_HAND;
        return main == (player.getMainArm() == HumanoidArm.RIGHT) ? 1 : -1;
    }

    public static Pose rest(LivingEntity player) {
        return new Pose(player.getXRot() * Mth.DEG_TO_RAD * .5F + ARM_PITCH, -.7F * side(player));
    }

    public static void move(LivingEntity player, Pose pose, boolean impact) {
        MOTIONS.put(player, new Motion(current(player, 0), pose, player.tickCount, side(player), impact));
    }

    public static void clear(LivingEntity player) {
        MOTIONS.remove(player);
    }

    public static boolean locked(LivingEntity player) {
        Motion motion = MOTIONS.get(player);
        return motion != null && motion.impact && motion.side == side(player) && player.tickCount - motion.start < 2;
    }

    public static Pose current(LivingEntity player, float partialTick) {
        Motion motion = MOTIONS.get(player);
        Pose rest = rest(player);
        if (motion == null || motion.side != side(player)) return rest;
        float age = player.tickCount - motion.start + partialTick;
        if (age < 0 || age >= 6) return rest;
        if (player.level().isClientSide && !motion.impact && age < 1) return motion.from.blend(motion.to, age);
        float recovery = Mth.clamp((age - 2) / 4, 0, 1);
        return motion.to.blend(rest, recovery * recovery * (3 - 2 * recovery));
    }

    private static Matrix4f shoulder(LivingEntity player) {
        float crouch = player.isCrouching() ? 3.2F : 0;
        return new Matrix4f().translate(0, player.isCrouching() ? -.125F : 0, 0)
                .rotateY(Mth.PI - player.getYRot() * Mth.DEG_TO_RAD)
                .scale(-SCALE, -SCALE, SCALE).translate(0, -1.501F, 0)
                .translate(-side(player) * 5 / 16F, (2 + crouch) / 16F, 0);
    }

    private static Matrix4f transform(LivingEntity player, Pose pose) {
        int side = side(player);
        return shoulder(player).rotateZ(pose.roll).rotateY(pose.yaw).rotateX(pose.pitch)
                .rotateX(-Mth.HALF_PI).rotateY(Mth.PI)
                .translate(side / 16F, .125F, -.625F)
                .translate(side * 3 / 16F, -2 / 16F, 2 / 16F)
                .rotateX(-Mth.HALF_PI).rotateY(side * Mth.HALF_PI)
                .scale(.55F / 16F).translate(-8, -8, -8);
    }

    private static Vec3 apply(Matrix4f matrix, Vec3 point) {
        Vector3f v = matrix.transformPosition(point.toVector3f());
        return new Vec3(v.x, v.y, v.z);
    }

    public static Vec3[] edge(LivingEntity player) {
        Matrix4f matrix = transform(player, current(player, 0));
        return new Vec3[]{player.position().add(apply(matrix, new Vec3(8, 8, 8))),
                          player.position().add(apply(matrix, new Vec3(8, 32, 8)))};
    }

    /** Solve the arm angles at a reachable point on the unmodified shot path.
     * In shoulder space the blade centre line is (-side/4, length, 0) before arm rotation. */
    private static Intercept solve(LivingEntity player, Matrix4f inverse, Vec3 start, Vec3 end, int tick) {
        Vec3 a = apply(inverse, start.subtract(player.position()));
        Vec3 delta = apply(inverse, end.subtract(player.position())).subtract(a);
        double speed2 = delta.lengthSqr();
        if (speed2 < 1e-10) return null;
        double closest = -a.dot(delta) / speed2;
        if (closest <= 0) return null;
        double miss2 = a.add(delta.scale(closest)).lengthSqr();
        // Prefer the broad middle, extending towards the tip to reach low or oblique shots.
        double length2 = Math.min(1.28 * 1.28, Math.max(1.10 * 1.10, miss2 + .44));
        double disc = (length2 + .0625 - miss2) / speed2;
        if (disc < 0) return null;
        double t = Math.max(0, closest - Math.sqrt(disc));
        if (t > 1) return null;
        Vec3 v = a.add(delta.scale(t));
        // Roll the forearm under a high shot. Solve the remaining joint angles in that
        // rotated shoulder frame so the edge still reaches exactly the same world point.
        float roll = side(player) * Mth.clamp((float)(.88 - v.y * .7), .2F, 1.38F);
        Vec3 rotated = v.zRot(roll);
        if (rotated.z < -.20 && rotated.x * rotated.x + rotated.z * rotated.z > .085)
            v = rotated;
        else roll = 0;
        double reach2 = v.lengthSqr() - .0625;
        if (reach2 < .52 * .52 || reach2 <= v.y * v.y) return null;
        double along = Math.sqrt(reach2 - v.y * v.y);
        float pitch = (float) -Math.atan2(along, v.y);
        float yaw = (float) (Math.atan2(-v.x, -v.z) - Math.atan2(side(player) * .25, along));
        if (Math.abs(yaw) > 2.45) return null;
        return new Intercept(new Pose(pitch, yaw, roll), tick + t);
    }

    /** Prediction moves the arm only. The actual one-tick segment must still hit steel. */
    public static Intercept predict(Projectile shot, LivingEntity player) {
        Vec3 start = shot.position();
        Vec3 velocity = shot.getDeltaMovement();
        if (velocity.dot(player.getLookAngle()) >= -.01 || velocity.dot(player.getEyePosition().subtract(start)) <= 0)
            return null;
        Matrix4f inverse = shoulder(player).invert();
        AABB threat = player.getBoundingBox().inflate(.30);
        Intercept candidate = null;
        for (int tick = 0; tick < 6; tick++) {
            Vec3 end = start.add(velocity);
            if (candidate == null) candidate = solve(player, inverse, start, end, tick);
            if (threat.contains(start) || threat.clip(start, end).isPresent()) return candidate;
            if (shot instanceof AbstractArrow) {
                velocity = velocity.scale(shot.isInWater() ? .6 : .99);
                if (!shot.isNoGravity()) velocity = velocity.add(0, -.05, 0);
            }
            start = end;
        }
        return null;
    }

    /** Clip the actual flight segment against every bevel in the blade's local space. */
    public static Vec3 contact(LivingEntity player, Vec3 from, Vec3 to) {
        Matrix4f inverse = transform(player, current(player, 0)).invert();
        Vec3 a = apply(inverse, from.subtract(player.position()));
        Vec3 b = apply(inverse, to.subtract(player.position()));
        double distance2 = Double.POSITIVE_INFINITY;
        for (AABB box : STEEL) {
            if (box.contains(a)) return from;
            Vec3 hit = box.clip(a, b).orElse(null);
            if (hit != null) distance2 = Math.min(distance2, a.distanceToSqr(hit));
        }
        if (!Double.isFinite(distance2)) return null;
        return from.lerp(to, Math.sqrt(distance2 / a.distanceToSqr(b)));
    }
}
