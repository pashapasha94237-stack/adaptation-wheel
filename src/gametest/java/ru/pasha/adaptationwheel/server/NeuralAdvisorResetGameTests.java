package ru.pasha.adaptationwheel.server;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.mojang.authlib.GameProfile;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.ConfigWatch;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.NeuralConfig;
import ru.pasha.adaptationwheel.WheelSettings;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class NeuralAdvisorResetGameTests {
    @GameTest(template = "empty", batch = "neural_advisor_reset")
    public static void advisorRequiresExplicitHostConsent(GameTestHelper h) {
        var scope = WheelSettings.Scope.ONLINE;
        h.assertTrue(!scope.world && scope.fields().keySet().equals(Set.of("gatewayEnabled", "strictJsonSchema",
                        "maximumRequestsPerHour", "requestTimeoutSeconds", "deepLocal.serverEnabled")),
                "Only host toggles and numeric limits belong to the advisor");
        h.assertTrue(scope.fields().values().stream().allMatch(field -> field.parse("http://127.0.0.1:1234") == null),
                "No advisor setting may accept an address");
        h.assertTrue(!NeuralConfig.ENABLED.getDefault() && !NeuralConfig.DEEP_LOCAL.getDefault()
                        && !LearningConfig.NEURAL_ENABLED.getDefault() && !LearningConfig.DEEP_INSTALLED_MODEL.getDefault(),
                "Models and both loopback services must default to off");
        try (var config = new LearningGameTestConfig()) {
            if (NeuralConfig.ONLINE) {
                var registration = ConfigWatch.loaded(NeuralConfig.SPEC);
                h.assertTrue(registration != null && registration.getFileName().equals("adaptationwheel-advisor-common.toml"),
                        "The host must not load the legacy provider config");
                var original = registration.getConfigData();
                try {
                    NeuralConfig.SPEC.setConfig(CommentedConfig.inMemory());
                    checkPermissions(h);
                } finally {
                    NeuralConfig.SPEC.setConfig(original);
                }
            } else {
                LearningConfig.NEURAL_ENABLED.set(true);
                LearningConfig.DEEP_REVIEW.set(true);
                h.assertTrue(!NeuralConfig.SPEC.isLoaded() && NeuralConfig.remoteSettings() == null
                                && !NeuralConfig.localServerEnabled(),
                        "Offline builds cannot use either HTTP service");
            }
        } finally {
            NeuralAdvisor.refreshSettings();
        }
        h.succeed();
    }

    private static void checkPermissions(GameTestHelper h) {
        LearningConfig.NEURAL_ENABLED.set(true);
        LearningConfig.DEEP_REVIEW.set(true);
        h.assertTrue(NeuralConfig.remoteSettings() == null && !NeuralConfig.localServerEnabled(),
                "World settings alone cannot authorize either service");
        for (String legacy : Set.of("endpoint", "apiKeyEnvironment", "model", "enabled", "deepLocal.enabled",
                "deepLocal.endpoint", "deepLocal.model")) {
            h.assertTrue(WheelSettings.apply(WheelSettings.Scope.ONLINE,
                            Map.of(legacy, new WheelSettings.Change("", "true"))) == WheelSettings.Result.INVALID,
                    "Old config fields must not revive a connection");
        }
        NeuralConfig.ENABLED.set(true);
        var first = NeuralConfig.remoteSettings();
        h.assertTrue(first != null && first == NeuralConfig.remoteSettings() && !NeuralConfig.localServerEnabled(),
                "Gateway consent must be independent of local review");
        NeuralConfig.ENABLED.set(false);
        NeuralConfig.DEEP_LOCAL.set(true);
        h.assertTrue(NeuralConfig.remoteSettings() == null && NeuralConfig.localServerEnabled(),
                "Local review cannot authorize gateway requests");
        LearningConfig.DEEP_REVIEW.set(false);
        h.assertTrue(!NeuralConfig.localServerEnabled(), "Turning off deep review must disable local requests");
        NeuralConfig.ENABLED.set(true);
        var second = NeuralConfig.remoteSettings();
        h.assertTrue(second != null && first != second, "Revoked requests must not survive re-enabling the gateway");
        LearningConfig.DEEP_REVIEW.set(true);
        LearningConfig.NEURAL_ENABLED.set(false);
        h.assertTrue(NeuralConfig.remoteSettings() == null && !NeuralConfig.localServerEnabled(),
                "The world opt-out must stop both services");
    }

    @GameTest(template = "empty", batch = "neural_advisor_reset")
    public static void resetDetachesOnlyThisPlayersAdvice(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "AdvisorReset"));
        var other = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "AdvisorControl"));
        var field = NeuralAdvisor.class.getDeclaredField("CACHE");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var cacheByPlayer = (Map<ServerPlayer, NeuralAdvisor.AdviceCache>) field.get(null);
        var previous = new NeuralAdvisor.AdviceCache();
        var control = new NeuralAdvisor.AdviceCache();
        var task = new FutureTask<Void>(() -> null);
        var otherTask = new FutureTask<Void>(() -> null);
        var pending = NeuralAdvisor.AdviceCache.class.getDeclaredField("pending");
        pending.setAccessible(true);
        pending.set(previous, task);
        pending.set(control, otherTask);
        cacheByPlayer.put(player, previous);
        cacheByPlayer.put(other, control);
        try (var config = new LearningGameTestConfig()) {
            LearningConfig.SHARE_ACROSS_WORLDS.set(false);
            SmartAttackAnalyzer.clear(player);
            h.assertTrue(task.isCancelled() && !otherTask.isCancelled(), "Cancel only the reset player's pending request");
            h.assertTrue(cacheByPlayer.get(player) == null && cacheByPlayer.get(other) == control,
                    "Reset must detach cached and outstanding advice for just the reset player");
        } finally {
            cacheByPlayer.remove(player);
            cacheByPlayer.remove(other);
            SmartAttackAnalyzer.forget(player);
            LearningController.forget(player);
            CombatObserver.forget(player);
        }
        h.succeed();
    }
}
