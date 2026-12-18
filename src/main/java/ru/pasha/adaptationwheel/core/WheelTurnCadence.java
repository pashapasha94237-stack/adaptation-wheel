package ru.pasha.adaptationwheel.core;

/** One audible ratchet stroke per 45-degree step, including steps awarded together. */
public final class WheelTurnCadence {
    public static final int STEP_TICKS = 60;
    public static final double STEP_SECONDS = STEP_TICKS / 20.0;
    private static final int MAX_PENDING = 1024;
    private int pending;
    private long nextTick = Long.MIN_VALUE;

    public void add(int turns) {
        pending += Math.min(MAX_PENDING - pending, Math.max(0, turns));
    }

    /** Give the entire three-second recording to each turn, including simultaneous completions. */
    public boolean startDue(long tick) {
        if (pending == 0 || tick < nextTick) return false;
        pending--;
        nextTick = tick + STEP_TICKS;
        return true;
    }

    public boolean idle(long tick) {
        return pending == 0 && tick >= nextTick;
    }
}
