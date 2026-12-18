package ru.pasha.adaptationwheel.client;

/** Motion of the classic wheel, sampled in seconds. Angles are in radians and lift is in blocks. */
final class ClassicWheelMotion {
    static final double STEP = Math.PI / 4;
    private static final double STAGE_SLOT = ru.pasha.adaptationwheel.core.WheelTurnCadence.STEP_SECONDS;
    private static final double LOOP_RATE = Math.PI / 2;
    // The full recording winds up, rolls over the teeth, then strikes at 1.55 s.
    private static final double WINDUP = .16, STRIKE = 1.55;
    private static final double[] TEETH = {.274, .345, .428, .563, .619, .701, .814, .912, 1.003, 1.122, 1.219, 1.304, 1.363};
    private static final double[] RECOIL = {STRIKE, 48.5, 1.75, 43.8, 2.06, 45.65, 2.34, 44.78, 2.61, 45.08, STAGE_SLOT, 45};
    private static final double[] LIFT = {0, 0, WINDUP, -.018, 1.18, .10, 1.47, .085, STRIKE, .023,
            1.78, .051, 2.06, .012, 2.38, .019, STAGE_SLOT, 0};
    private static final double[] PITCH = {0, 0, .32, -3.8, 1.44, -1.6, 1.65, 1.65, 2.06, -.6, 2.42, .24, STAGE_SLOT, 0};
    private static final double[] ROLL = {0, 0, 1.12, 2.5, 1.46, 1.8, 1.73, -1.2, 2.06, .45, 2.43, -.12, STAGE_SLOT, 0};

    record Pose(double yaw, double lift, double pitch, double roll) {
        Pose plus(Pose other) {
            return new Pose(yaw + other.yaw, lift + other.lift, pitch + other.pitch, roll + other.roll);
        }
    }

    static final Pose REST = still(0);

    private ClassicWheelMotion() {}

    static Pose still(double yaw) {
        return new Pose(yaw, 0, 0, 0);
    }

    /** The hub and rim share this pose and end each click at the start of the next one. */
    static Pose stages(double start, double target, int queued, double elapsed) {
        if (queued == 0 || elapsed >= queued * STAGE_SLOT) return still(target);
        double age = Math.max(0, elapsed);
        int done = (int) (age / STAGE_SLOT);
        double base = start + done * STEP;
        double t = age - done * STAGE_SLOT;
        return new Pose(base + stepYaw(t), curve(LIFT, t),
                Math.toRadians(curve(PITCH, t)), Math.toRadians(curve(ROLL, t)));
    }

    /** Shared yaw only. Alternate looks keep their own geometry, tilt and effects. */
    static double stepYaw(double seconds) {
        if (seconds <= 0) return 0;
        if (seconds >= STAGE_SLOT) return STEP;
        if (seconds < WINDUP) return Math.toRadians(-5 * smooth(seconds / WINDUP));
        if (seconds >= STRIKE) return Math.toRadians(curve(RECOIL, seconds));

        // Keep moving between clicks. Small impulses follow the recorded teeth, then the latch snaps shut.
        double latch = 4.5;
        double travel = RECOIL[1] + 5 - TEETH.length - latch;
        double degrees = -5 + travel * smooth((seconds - WINDUP) / (STRIKE - WINDUP));
        for (double tooth : TEETH) {
            if (seconds < tooth - .038) break;
            degrees += smooth(Math.min(1, (seconds - tooth + .038) / .076));
        }
        degrees += latch * smooth(Math.max(0, (seconds - 1.43) / (STRIKE - 1.43)));
        return Math.toRadians(degrees);
    }

    private static double curve(double[] keys, double t) {
        for (int i = 2; i < keys.length; i += 2) {
            if (t <= keys[i]) {
                double u = smooth((t - keys[i - 2]) / (keys[i] - keys[i - 2]));
                return keys[i - 1] + (keys[i + 1] - keys[i - 1]) * u;
            }
        }
        return keys[keys.length - 1];
    }

    private static double smooth(double u) {
        return u * u * (3 - 2 * u);
    }

    /** Stage clicks from the local FPS adaptation and the menu button. */
    static final class StageQueue {
        private double start, target, startedAt;
        private int count, sounded;

        void reset(double angle) {
            start = target = angle;
            count = sounded = 0;
        }

        void advance(double now) {
            if (count == 0 || now - startedAt >= count * STAGE_SLOT) {
                start = target;
                startedAt = now;
                count = sounded = 0;
            }
            target += STEP;
            count++;
        }

        /** Consume the current preview step once, even when a frame is drawn more than once. */
        boolean takeSound(double now) {
            if (sounded >= count || now < startedAt) return false;
            int slot = (int) ((now - startedAt) / STAGE_SLOT);
            if (slot < sounded) return false;
            sounded = Math.min(count, slot + 1);
            return slot < count;
        }

        Pose sample(double now) {
            return stages(start, target, count, now - startedAt);
        }
    }

    /** The existence cycle's clock. A packet can change its speed, while phase and angle stay continuous. */
    record Spin(boolean active, double at, double phase, double initialSpeed) {
        static final Spin IDLE = new Spin(false, 0, 0, 0);

        Spin changed(boolean wanted, double now) {
            if (wanted == active) return this;
            return new Spin(wanted, now, phaseAt(now), speedAt(now));
        }

        Pose sample(double now) {
            double f = phaseAt(now) * LOOP_RATE;
            double yaw = f - Math.toRadians(.62) * Math.sin(8 * f);
            double weight = smooth(speedAt(now));
            return new Pose(yaw, weight * (.055 + .036 * Math.sin(f)),
                    Math.toRadians(weight * 1.8 * Math.cos(f)), Math.toRadians(weight * 2.4 * Math.sin(f)));
        }

        private double rampTime() {
            return active ? .90 * (1 - initialSpeed) : .70 * initialSpeed;
        }

        private double speedAt(double now) {
            double target = active ? 1 : 0;
            double t = Math.max(0, now - at);
            double ramp = rampTime();
            return t >= ramp ? target : initialSpeed + (target - initialSpeed) * t / ramp;
        }

        private double phaseAt(double now) {
            double t = Math.max(0, now - at);
            double ramp = Math.min(t, rampTime());
            return phase + ramp * (initialSpeed + speedAt(now)) / 2 + (active ? t - ramp : 0);
        }
    }
}
