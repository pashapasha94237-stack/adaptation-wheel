package ru.pasha.adaptationwheel;

import net.minecraftforge.common.ForgeConfigSpec;
import ru.pasha.adaptationwheel.core.LearningMode;
import ru.pasha.adaptationwheel.core.LocalModelProfile;

/** Server-owned learning policy, exposed in Configured without a mandatory dependency. */
public final class LearningConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.EnumValue<LearningMode> DEFAULT_MODE;
    public static final ForgeConfigSpec.BooleanValue ALLOW_PLAYER_MODE, SHARE_ACROSS_WORLDS;
    public static final ForgeConfigSpec.IntValue STUDY_PER_SECOND;
    public static final ForgeConfigSpec.BooleanValue DEEP_REVIEW;
    public static final ForgeConfigSpec.BooleanValue NEURAL_ENABLED;
    public static final ForgeConfigSpec.BooleanValue DEEP_INSTALLED_MODEL;
    public static final ForgeConfigSpec.EnumValue<LocalModelProfile> DEEP_MODEL_PROFILE;
    public static final ForgeConfigSpec.IntValue DEEP_THREADS;
    static {
        var b = new ForgeConfigSpec.Builder();
        DEFAULT_MODE = b.translation("learning.adaptationwheel.config.default_mode")
                .comment("Default analyzer learning policy. FROZEN uses existing knowledge; ADAPTIVE learns from gameplay; RESEARCH also inspects loaded registry and datapack definitions. Ordinary adaptation and earned stages remain active in every mode.")
                .defineEnum("defaultMode", LearningMode.RESEARCH);
        ALLOW_PLAYER_MODE = b.translation("learning.adaptationwheel.config.allow_player_mode")
                .comment("Allow each player to choose their own analyzer learning mode in the wheel menu. When false, defaultMode is enforced.")
                .define("allowPlayerMode", true);
        SHARE_ACROSS_WORLDS = b.translation("learning.adaptationwheel.config.share_across_worlds")
                .comment("Keep this player's analyzer examples across worlds on this installation. This does not transfer earned adaptation stages, inventories, coordinates or health.")
                .define("shareAcrossWorlds", true);
        STUDY_PER_SECOND = b.translation("learning.adaptationwheel.config.study_budget")
                .comment("Maximum registry definitions inspected per second by world research. Loaded game data only; no chunk generation or arbitrary code execution.")
                .defineInRange("definitionsPerSecond", 8, 1, 1_000_000);
        b.translation("learning.adaptationwheel.config.deep_group").push("deepAnalysis");
        DEEP_REVIEW = b.translation("learning.adaptationwheel.config.deep_enabled")
                .comment("Experimental second pass for uncertain attacks. Reviews evidence in the background.")
                .define("enabled", false);
        NEURAL_ENABLED = b.translation("learning.adaptationwheel.config.deep_neural_enabled")
                .comment("Allow requests to neural models in this world. Evidence-based analysis remains available when off.")
                .define("neuralEnabled", true);
        DEEP_INSTALLED_MODEL = b.translation("learning.adaptationwheel.config.deep_installed_model")
                .comment("Allow the experimental analyzer to run an installed model on this Windows host. Starts on demand and uses only loopback.")
                .define("useInstalledModel", true);
        DEEP_MODEL_PROFILE = b.translation("learning.adaptationwheel.config.deep_model_profile")
                .comment("Select the installed local model. If the selected files are absent, the analyzer can use the other installed profile.")
                .defineEnum("installedModelProfile", LocalModelProfile.QWEN35_9B);
        DEEP_THREADS = b.translation("learning.adaptationwheel.config.deep_threads")
                .comment("Maximum parallel CPU reviews, shared by players on this world.")
                .defineInRange("cpuWorkers", 2, 1, 4);
        b.pop();
        SPEC = b.build();
    }
    private LearningConfig() {}
    public static LearningMode defaultMode() { return SPEC.isLoaded() ? DEFAULT_MODE.get() : LearningMode.RESEARCH; }
    public static boolean playersMayChoose() { return !SPEC.isLoaded() || ALLOW_PLAYER_MODE.get(); }
    public static boolean neuralEnabled() { return !SPEC.isLoaded() || NEURAL_ENABLED.get(); }
    /** Forge syncs server configs to a connecting client, so the learning screen reads the real budget too. */
    public static int definitionsPerSecond() { return SPEC.isLoaded() ? STUDY_PER_SECOND.get() : 8; }
}
