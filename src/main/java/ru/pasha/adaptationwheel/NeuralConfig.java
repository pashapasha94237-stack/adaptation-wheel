package ru.pasha.adaptationwheel;

import java.util.Objects;
import java.util.Properties;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.event.config.ModConfigEvent;

/** Host-only opt-ins. The online build flag comes from the JAR, never a world settings packet. */
public final class NeuralConfig {
    // Older files may contain provider addresses. Do not have Forge open, correct or log them.
    public static final String FILE_NAME = "adaptationwheel-advisor-common.toml";
    public static final boolean ONLINE = onlineBuild();
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue ENABLED, STRICT_SCHEMA, DEEP_LOCAL;
    public static final ForgeConfigSpec.IntValue REQUESTS_PER_HOUR, TIMEOUT;
    public record RemoteSettings(boolean strictSchema, int timeout) {}
    private static RemoteSettings remoteSettings;

    static {
        var b = new ForgeConfigSpec.Builder();
        ENABLED = b.translation("analysis.adaptationwheel.config.enabled")
                .comment("Allow the wheel-advisor gateway on 127.0.0.1:9877 to receive the category, confidence, risk band and evidence flags.",
                        "Install and configure this optional gateway separately. It may forward requests to a provider. Keep all credentials there.")
                .define("gatewayEnabled", false);
        STRICT_SCHEMA = b.translation("analysis.adaptationwheel.config.schema")
                .comment("Request JSON Schema output. Disable for JSON-object services. Local validation stays strict.")
                .define("strictJsonSchema", true);
        REQUESTS_PER_HOUR = b.translation("analysis.adaptationwheel.config.requests")
                .defineInRange("maximumRequestsPerHour", 12, 1, 120);
        TIMEOUT = b.translation("analysis.adaptationwheel.config.timeout")
                .defineInRange("requestTimeoutSeconds", 8, 1, 20);
        b.translation("analysis.adaptationwheel.config.deep_group").push("deepLocal");
        DEEP_LOCAL = b.translation("analysis.adaptationwheel.config.deep_local")
                .comment("Allow a separately managed wheel-local server on 127.0.0.1:9876 to check a projectile name and proposed category.",
                        "Used only for deep review when no installed model is selected and available.")
                .define("serverEnabled", false);
        b.pop();
        SPEC = b.build();
    }

    private NeuralConfig() {}

    public static synchronized void changed(ModConfigEvent event) {
        var spec = event.getConfig().getSpec();
        if (spec != SPEC && spec != LearningConfig.SPEC) return;
        if (event instanceof ModConfigEvent.Unloading) remoteSettings = null;
        else remoteSettings();
    }

    public static synchronized RemoteSettings remoteSettings() {
        var current = available() && ENABLED.get() ? new RemoteSettings(STRICT_SCHEMA.get(), TIMEOUT.get()) : null;
        // A disabled and re-enabled gateway must not accept a reply from its previous session.
        if (!Objects.equals(remoteSettings, current)) remoteSettings = current;
        return remoteSettings;
    }

    public static boolean localServerEnabled() {
        return available() && LearningConfig.DEEP_REVIEW.get() && DEEP_LOCAL.get();
    }

    private static boolean available() {
        return ONLINE && SPEC.isLoaded() && LearningConfig.neuralEnabled();
    }

    private static boolean onlineBuild() {
        try (var in = NeuralConfig.class.getResourceAsStream("/META-INF/adaptation-analysis.properties")) {
            if (in == null) return false;
            var properties = new Properties();
            properties.load(in);
            return "true".equals(properties.getProperty("online"));
        } catch (Exception ignored) {
            return false;
        }
    }
}
