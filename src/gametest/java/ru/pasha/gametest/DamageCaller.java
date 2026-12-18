package ru.pasha.gametest;

import java.util.Map;
import java.util.Optional;
import ru.pasha.adaptationwheel.server.AutonomousHealthGuard;

/** Outside the wheel package so the normal damage stack walk can see this frame. */
public final class DamageCaller {
    private DamageCaller() {}

    /** Only this fixture's class stands in for another mod, for the duration of one hit. */
    @SuppressWarnings("unchecked")
    public static void hit(String mod, Runnable damage) {
        try {
            var field = AutonomousHealthGuard.class.getDeclaredField("OWNERS");
            field.setAccessible(true);
            var owners = (Map<Class<?>, Optional<String>>) field.get(null);
            Optional<String> previous;
            synchronized (owners) {
                previous = owners.put(DamageCaller.class, Optional.of(mod));
            }
            try {
                damage.run();
            } finally {
                synchronized (owners) {
                    if (previous == null) owners.remove(DamageCaller.class);
                    else owners.put(DamageCaller.class, previous);
                }
            }
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not register the test damage caller", error);
        }
    }
}
