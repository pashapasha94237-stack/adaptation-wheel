package ru.pasha.adaptationwheel.client;

/** Motion of the classic wheel, sampled in seconds. Angles are in radians and lift is in blocks. */
final class ClassicWheelMotion {
    static final double STEP = Math.PI / 4;
    private static final double STAGE_SLOT = 0.90;
    private static final double STAGE_DURATION = 0.88;
    private static final double LOOP_RATE = Math.PI / 2;
    private static final double[] TURN = {0, 0, .14, -5, .53, 48.5, .70, 44.5, .88, 45};
    private static final double[] LIFT = {0, 0, .14, -.018, .39, .10, .60, .046, .88, 0};
    private static final double[] PITCH = {0, 0, .21, -3.8, .49, -1.6, .64, 1.2, .88, 0};
    private static final double[] ROLL = {0, 0, .36, 2.5, .63, -.85, .88, 0};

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
        if (t >= STAGE_DURATION) return still(base + STEP);
        return new Pose(base + Math.toRadians(curve(TURN, t)), curve(LIFT, t),
                Math.toRadians(curve(PITCH, t)), Math.toRadians(curve(ROLL, t)));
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
        private int count;

        void reset(double angle) {
            start = target = angle;
            count = 0;
        }

        void advance(double now) {
            if (count == 0 || now - startedAt >= count * STAGE_SLOT) {
                start = target;
                startedAt = now;
                count = 0;
            }
            target += STEP;
            count++;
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
