package ru.pasha.adaptationwheel;

import java.util.Properties;
import java.util.Objects;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.event.config.ModConfigEvent;

/** Online capability is a build resource, never a client-supplied packet or server setting. */
public final class NeuralConfig {
    public static final boolean ONLINE=onlineBuild();
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue ENABLED,STRICT_SCHEMA;
    public static final ForgeConfigSpec.ConfigValue<String> ENDPOINT,MODEL,KEY_ENV;
    public static final ForgeConfigSpec.IntValue REQUESTS_PER_HOUR,TIMEOUT;
    public static final ForgeConfigSpec.BooleanValue DEEP_LOCAL;
    public static final ForgeConfigSpec.ConfigValue<String> DEEP_ENDPOINT,DEEP_MODEL;
    public record RemoteSettings(String endpoint, String model, String keyEnv, boolean strictSchema, int timeout) {}
    private static RemoteSettings remoteSettings;
    static{var b=new ForgeConfigSpec.Builder();
        ENABLED=b.translation("analysis.adaptationwheel.config.enabled").comment("Opt-in external neural advice. Offline build never makes requests, regardless of this setting.").define("enabled",false);
        ENDPOINT=b.translation("analysis.adaptationwheel.config.endpoint").comment("Full HTTPS OpenAI-compatible /v1/chat/completions endpoint. Empty disables remote calls. HTTP is permitted only on loopback.").define("endpoint","");
        MODEL=b.translation("analysis.adaptationwheel.config.model").comment("Model available on your own configured service; no model or paid account is bundled.").define("model","");
        KEY_ENV=b.translation("analysis.adaptationwheel.config.key_env").comment("Name of the server process environment variable holding the API key. Never put the key itself here.").define("apiKeyEnvironment","ADAPTATION_WHEEL_API_KEY");
        STRICT_SCHEMA=b.translation("analysis.adaptationwheel.config.schema").comment("Request JSON Schema output; disable only for compatible services supporting JSON-object mode instead. Local validation always stays strict.").define("strictJsonSchema",true);
        REQUESTS_PER_HOUR=b.translation("analysis.adaptationwheel.config.requests").defineInRange("maximumRequestsPerHour",12,1,120);
        TIMEOUT=b.translation("analysis.adaptationwheel.config.timeout").defineInRange("requestTimeoutSeconds",8,1,20);
        b.translation("analysis.adaptationwheel.config.deep_group").push("deepLocal");
        DEEP_LOCAL=b.translation("analysis.adaptationwheel.config.deep_local").define("enabled",false);
        DEEP_ENDPOINT=b.translation("analysis.adaptationwheel.config.deep_endpoint")
                .define("endpoint","http://127.0.0.1:9876/v1/chat/completions");
        DEEP_MODEL=b.translation("analysis.adaptationwheel.config.deep_model").define("model","wheel-local");
        b.pop();SPEC=b.build();
    }
    private NeuralConfig(){}
    public static synchronized void changed(ModConfigEvent event) {
        var spec = event.getConfig().getSpec();
        if (spec != SPEC && spec != LearningConfig.SPEC) return;
        if (event instanceof ModConfigEvent.Unloading) remoteSettings = null;
        else remoteSettings();
    }
    public static synchronized RemoteSettings remoteSettings() {
        var current = configured() ? new RemoteSettings(
                ENDPOINT.get(), MODEL.get(), KEY_ENV.get(), STRICT_SCHEMA.get(), TIMEOUT.get()) : null;
        // Preserve the identity only while the request settings remain unchanged.
        if (!Objects.equals(remoteSettings, current)) remoteSettings = current;
        return remoteSettings;
    }
    private static boolean onlineBuild(){try(var in=NeuralConfig.class.getResourceAsStream("/META-INF/adaptation-analysis.properties")){if(in==null)return false;var p=new Properties();p.load(in);return "true".equals(p.getProperty("online"));}catch(Exception ignored){return false;}}
    private static boolean configured(){return ONLINE&&SPEC.isLoaded()&&LearningConfig.neuralEnabled()&&ENABLED.get()&&!ENDPOINT.get().isBlank()&&!MODEL.get().isBlank();}
}
