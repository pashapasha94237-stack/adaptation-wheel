package ru.pasha.adaptationwheel.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Inspect compiled main classes without loading Minecraft, Forge or client-only types. */
final class ReleaseToolsTest {
    static void run() {
        excludes("client/FpsAdaptation", "adaptationwheel.fps.smoke", "smokePrepare", "smokeCheck",
                "smokeUnequip", "smokeNatural", "FPS_NATURAL_", "FPS_ADAPTATION_SMOKE", "FPS_ADAPTATION_NATURAL");
        excludes("client/SenseClient", "adaptationwheel.fakeBattery", "fakeCharge");
        excludes("server/SenseAdaptations", "adaptationwheel.fakeBattery", "fakeCharge");
        excludes("server/ObservedAbilities", "callerForTests");
    }

    private static void excludes(String type, String... forbidden) {
        String path = "/ru/pasha/adaptationwheel/" + type + ".class";
        try (var stream = ReleaseToolsTest.class.getResourceAsStream(path)) {
            if (stream == null) throw new AssertionError("Missing compiled class " + path);
            // The ASCII markers are literal bytes in the class file's UTF-8 constants.
            String bytes = new String(stream.readAllBytes(), StandardCharsets.ISO_8859_1);
            for (String marker : forbidden) {
                if (bytes.contains(marker)) throw new AssertionError(type + " contains a test hook: " + marker);
            }
        } catch (IOException error) {
            throw new AssertionError("Cannot inspect " + path, error);
        }
    }
}
