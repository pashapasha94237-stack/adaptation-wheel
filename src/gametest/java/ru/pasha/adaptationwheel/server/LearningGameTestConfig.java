package ru.pasha.adaptationwheel.server;

import com.electronwill.nightconfig.core.CommentedConfig;
import net.minecraftforge.common.ForgeConfigSpec;
import ru.pasha.adaptationwheel.LearningConfig;

/** Isolate tests that change learning options from Forge's live TOML watcher. */
public final class LearningGameTestConfig implements AutoCloseable {
    private final CommentedConfig previous;

    public LearningGameTestConfig() {
        try {
            var field = ForgeConfigSpec.class.getDeclaredField("childConfig");
            field.setAccessible(true);
            previous = (CommentedConfig) field.get(LearningConfig.SPEC);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not isolate learning config", error);
        }
        LearningConfig.SPEC.setConfig(CommentedConfig.inMemory());
    }

    @Override public void close() {
        LearningConfig.SPEC.setConfig(previous);
    }
}
