package ru.pasha.adaptationwheel.server;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.projectile.Projectile;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.NeuralConfig;
import ru.pasha.adaptationwheel.analysis.NeuralTransport;
import ru.pasha.adaptationwheel.core.AdaptationAnalysis;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.AdaptationTimings;
import ru.pasha.adaptationwheel.core.CombatKnowledge;
import ru.pasha.adaptationwheel.core.DeepAttackAnalysis;
import ru.pasha.adaptationwheel.core.LocalModelProfile;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Server-thread capture and validation around the background experimental pass. */
final class DeepAttackReview {
    static final int EVIDENCE_TICKS = 16;
    private static final int MAX_ROWS = 24;
    private static final int CPU_WAIT_TICKS = 120;
    private static final long MODEL_IDLE_NANOS = TimeUnit.MINUTES.toNanos(2);
    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();
    private static final Set<ServerPlayer> DIRTY = new HashSet<>();
    private static final ThreadPoolExecutor CPU = worker(4, 32, "Adaptation-deep-review");
    private static final ThreadPoolExecutor MODEL = worker(1, 1, "Adaptation-local-model");
    private static final LocalModelQueue<Question, Subscriber> QUESTIONS = new LocalModelQueue<>();
    private static LocalModel modelSettings;
    private static volatile InstalledLocalModel installedModel;
    private static long modelRetryAt, installedUsedAt, cpuJobs, cpuExpired;
    private static int modelFailures, cpuSlots, nextPlayer;

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(DeepAttackReview::stopInstalledModel, "Adaptation-local-model-stop"));
    }

    private DeepAttackReview() {}

    record Identity(String owner, String direct, String damage, String phase) {
        static Identity of(CombatKnowledge.Summary s) {
            return new Identity(s.owner(), s.direct(), s.damage(), s.phase());
        }
    }

    private static final class Session {
        final LinkedHashMap<String, Pending> rows = new LinkedHashMap<>();
        final LinkedHashMap<String, Finding> findings = new LinkedHashMap<>();
    }

    private record Finding(Identity identity, AdaptationAnalysis.Decision decision, long expires) {}

    static final class EvidenceWindow {
        private static final int MAX_CONTACTS = 16;
        final Identity identity;
        final long deadline;
        private final Set<UUID> projectiles = new HashSet<>();
        private final EnumSet<AdaptationProfile> effects = EnumSet.noneOf(AdaptationProfile.class);
        private boolean overflow;

        private EvidenceWindow(Identity identity, long now) {
            this.identity = identity;
            this.deadline = now + EVIDENCE_TICKS;
        }

        static EvidenceWindow forIdentity(EvidenceWindow previous, Identity identity, long now) {
            // Preserve even a closed window while it awaits CPU time. New hits cannot move its deadline.
            return previous != null && previous.identity.equals(identity) ? previous : new EvidenceWindow(identity, now);
        }

        boolean admit(UUID projectile, long now) {
            if (now > deadline || overflow) return false;
            if (projectiles.contains(projectile)) return true;
            if (projectiles.size() == MAX_CONTACTS) {
                overflow = true;
                return false;
            }
            return projectiles.add(projectile);
        }

        void effect(UUID projectile, AdaptationProfile effect, long now) {
            if (now <= deadline && !overflow && projectiles.contains(projectile)) effects.add(effect);
        }

        Set<AdaptationProfile> evidence() { return Set.copyOf(effects); }
        boolean overflowed() { return overflow; }
    }

    private static final class Pending {
        final AdaptationAnalysis.Decision fast, shown;
        final UUID projectile;
        final EvidenceWindow window;
        boolean submitted;

        Pending(AdaptationAnalysis.Decision fast, AdaptationAnalysis.Decision shown,
                UUID projectile, EvidenceWindow window) {
            this.fast = fast;
            this.shown = shown;
            this.projectile = projectile;
            this.window = window;
        }
    }

    private record LocalModel(String endpoint, String name, int timeout, LocalModelProfile profile) {
        static LocalModel configured() {
            if (!LearningConfig.neuralEnabled()) return null;
            if (LearningConfig.DEEP_INSTALLED_MODEL.get()) {
                var profile = InstalledLocalModel.resolve(LearningConfig.DEEP_MODEL_PROFILE.get());
                if (profile != null) return new LocalModel("", profile.alias, 8, profile);
            }
            if (!NeuralConfig.ONLINE || !NeuralConfig.SPEC.isLoaded() || !NeuralConfig.DEEP_LOCAL.get()) return null;
            String endpoint = NeuralConfig.DEEP_ENDPOINT.get(), model = NeuralConfig.DEEP_MODEL.get();
            try { NeuralTransport.localEndpoint(endpoint); }
            catch (IllegalArgumentException invalid) { return null; }
            return model.isBlank() ? null : new LocalModel(endpoint, model, NeuralConfig.TIMEOUT.get(), null);
        }
    }

    private record Question(LocalModel model, String entityType, AdaptationProfile candidate) {}
    private record Subscriber(ServerPlayer player, String key) {}

    record Diagnostics(int cpuSlots, long cpuJobs, int cpuWaiting, long cpuExpired, LocalModelQueue.Stats model) {}

    static String modelStatus() {
        if (!LearningConfig.neuralEnabled()) return "model_off";
        if (!enabled()) return "disabled";
        var settings = LocalModel.configured();
        if (settings == null) return "unavailable";
        if (settings.profile() == null) return "endpoint";
        var runtime = installedModel;
        if (settings.equals(modelSettings)) {
            if (runtime != null && runtime.ready()) return "ready";
            if (QUESTIONS.stats().active()) return "loading";
            if (modelFailures != 0) return "failed";
        }
        return "standby";
    }

    static String modelName() {
        var settings = enabled() ? LocalModel.configured() : null;
        return settings != null && settings.profile() != null ? settings.profile().label : "";
    }

    static Diagnostics diagnostics() {
        int waiting = 0;
        for (Session session : SESSIONS.values()) {
            for (Pending row : session.rows.values()) if (!row.submitted) waiting++;
        }
        return new Diagnostics(cpuSlots, cpuJobs, waiting, cpuExpired, QUESTIONS.stats());
    }

    private static ThreadPoolExecutor worker(int maxThreads, int capacity, String name) {
        var executor = new ThreadPoolExecutor(1, maxThreads, 20, TimeUnit.SECONDS, new ArrayBlockingQueue<>(capacity),
                task -> {
                    Thread thread = new Thread(task, name);
                    thread.setDaemon(true);
                    return thread;
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    static boolean enabled() {
        return LearningConfig.SPEC.isLoaded() && LearningConfig.DEEP_REVIEW.get() && AdaptationTimings.analysisEnabled();
    }

    /** Null leaves the existing advisor in charge. A review starts from the fast verdict unless it has recent proof. */
    static AdaptationAnalysis.Decision consider(ServerPlayer player, String key, DamageSource source,
                                                 CombatKnowledge.Summary facts, AdaptationAnalysis.Decision decision) {
        if (!enabled() || !DeepAttackAnalysis.canReview(key, decision)) return null;
        if (source == null || !(source.getDirectEntity() instanceof Projectile direct)) return null;
        var snapshot = AdaptationEvents.state(player).snapshot(key);
        if (snapshot != null && snapshot.manualProfile() != null) return null;
        UUID projectile = direct.getUUID();

        var session = SESSIONS.computeIfAbsent(player, ignored -> new Session());
        Pending previous = session.rows.get(key);
        long now = player.serverLevel().getGameTime();
        var identity = Identity.of(facts);
        var window = EvidenceWindow.forIdentity(previous != null && !previous.submitted ? previous.window : null, identity, now);
        Finding old = session.findings.get(key);
        var shown = old != null && now < old.expires && old.identity.equals(identity)
                && (LearningConfig.neuralEnabled() || !old.decision.reason().equals("deep.local_model"))
                ? DeepAttackAnalysis.recall(decision, old.decision) : decision;
        if (shown == decision) session.findings.remove(key);
        var review = new Pending(decision, shown, projectile, window);
        if (window.admit(projectile, now)) {
            for (String id : facts.effects().split(",")) {
                ResourceLocation location = ResourceLocation.tryParse(id);
                if (location == null || id.isBlank()) continue;
                BuiltInRegistries.MOB_EFFECT.getOptional(location).ifPresent(effect ->
                        window.effect(projectile, effectProfile(effect), now));
            }
        }
        if (previous == null && session.rows.size() == MAX_ROWS) {
            String dropped = session.rows.keySet().iterator().next();
            session.rows.remove(dropped);
            CombatObserver.knowledge(player).advisor(dropped, "deep_uncertain");
        }
        session.rows.put(key, review);
        CombatObserver.knowledge(player).advisor(key, "deep_wait");
        return shown;
    }

    static AdaptationProfile effectProfile(MobEffect effect) {
        var registered = ExtraEffects.knownProfile(effect);
        if (registered != null) return registered;
        var id = BuiltInRegistries.MOB_EFFECT.getKey(effect);
        return id != null && id.getNamespace().equals("minecraft")
                ? DamageCategories.effectProfile(effect) : AdaptationProfile.EFFECT;
    }

    static void effect(ServerPlayer player, String key, UUID projectile, AdaptationProfile effect) {
        var session = SESSIONS.get(player);
        Pending row = session == null ? null : session.rows.get(key);
        if (row != null && !row.submitted) row.window.effect(projectile, effect, player.serverLevel().getGameTime());
    }

    static int budget(int threads, float mspt, boolean spareTime) {
        if (!spareTime || !Float.isFinite(mspt) || mspt >= 40) return 0;
        return mspt >= 28 ? 1 : threads;
    }

    /** Dispatch after world ticks, with one budget shared by all players. */
    static void tick(MinecraftServer server, boolean spareTime) {
        if (!DIRTY.isEmpty()) {
            DIRTY.forEach(AdaptationEvents::saveAndSync);
            DIRTY.clear();
        }
        if (modelSettings != null && (modelSettings.profile() != null || QUESTIONS.hasWork() || !LearningConfig.neuralEnabled())) {
            updateModel(enabled() ? LocalModel.configured() : null);
        }
        if (installedModel != null && !QUESTIONS.hasWork() && System.nanoTime() - installedUsedAt >= MODEL_IDLE_NANOS) {
            stopInstalledModel();
        }
        if (SESSIONS.isEmpty() && !QUESTIONS.hasWork()) {
            cpuSlots = 0;
            return;
        }
        if (!enabled()) {
            SESSIONS.forEach(DeepAttackReview::clearStatuses);
            SESSIONS.clear();
            updateModel(null);
            cpuSlots = 0;
            return;
        }

        int threads = LearningConfig.DEEP_THREADS.get();
        cpuSlots = budget(threads, server.getAverageTickTime(), spareTime);
        var players = server.getPlayerList().getPlayers();
        for (ServerPlayer player : players) expire(player);
        if (!players.isEmpty() && !SESSIONS.isEmpty() && cpuSlots > 0) {
            resizeCpu(threads);
            int credits = cpuSlots, idle = 0;
            while (credits > 0 && idle < players.size()) {
                if (nextPlayer >= players.size()) nextPlayer = 0;
                if (submitReady(players.get(nextPlayer++))) {
                    credits--;
                    idle = 0;
                } else {
                    idle++;
                }
            }
        }
        if (QUESTIONS.hasWork()) {
            long now = System.nanoTime();
            QUESTIONS.expire(now);
            if (modelSettings != null && cpuSlots > 0 && (modelFailures == 0 || now - modelRetryAt >= 0)) {
                startModel(server);
            }
        }
    }

    private static void expire(ServerPlayer player) {
        Session session = SESSIONS.get(player);
        if (session == null) return;
        if (!player.isAlive() || !AdaptationEvents.active(player)) {
            forget(player);
            return;
        }
        long now = player.serverLevel().getGameTime();
        for (var entries = session.rows.entrySet().iterator(); entries.hasNext();) {
            var entry = entries.next();
            Pending row = entry.getValue();
            if (!row.submitted && now - row.window.deadline >= CPU_WAIT_TICKS) {
                entries.remove();
                cpuExpired++;
                CombatObserver.knowledge(player).advisor(entry.getKey(), "deep_uncertain");
            }
        }
        if (session.rows.isEmpty() && player.tickCount % 20 == 0) {
            session.findings.values().removeIf(finding -> now >= finding.expires());
            if (session.findings.isEmpty()) SESSIONS.remove(player);
        }
    }

    private static boolean submitReady(ServerPlayer player) {
        Session session = SESSIONS.get(player);
        if (session == null || session.rows.isEmpty()) return false;
        long now = player.serverLevel().getGameTime();
        for (var entry : session.rows.entrySet()) {
            Pending row = entry.getValue();
            if (!row.submitted && now >= row.window.deadline) {
                submit(player, entry.getKey(), row);
                return true;
            }
        }
        return false;
    }

    private static void resizeCpu(int threads) {
        if (CPU.getCorePoolSize() == threads) return;
        if (CPU.getMaximumPoolSize() < threads) CPU.setMaximumPoolSize(threads);
        CPU.setCorePoolSize(threads);
        CPU.setMaximumPoolSize(threads);
    }

    private static void submit(ServerPlayer player, String key, Pending row) {
        var server = player.server;
        row.submitted = true;
        Set<AdaptationProfile> evidence = row.window.evidence();
        if (row.window.overflowed() || evidence.size() > 1) {
            finish(player, key, row, row.fast);
            return;
        }
        if (evidence.isEmpty()) {
            afterCpu(player, key, row, row.shown, evidence);
            return;
        }
        try {
            CPU.execute(() -> {
                var reviewed = DeepAttackAnalysis.attributedEffect(row.fast, evidence);
                if (!server.isStopped()) server.execute(() -> afterCpu(player, key, row, reviewed, evidence));
            });
            cpuJobs++;
        } catch (RejectedExecutionException busy) {
            finish(player, key, row, row.shown);
        }
    }

    private static boolean current(ServerPlayer player, String key, Pending row) {
        Session session = SESSIONS.get(player);
        if (session == null || session.rows.get(key) != row || !enabled() || !AdaptationEvents.active(player)
                || player.server.getPlayerList().getPlayer(player.getUUID()) != player
                || SmartAttackAnalyzer.memory(player, key) != row.fast.memory()) return false;
        var snapshot = AdaptationEvents.state(player).snapshot(key);
        return snapshot != null && snapshot.enabled() && snapshot.manualProfile() == null
                && snapshot.analysisReason().equals(row.shown.reason()) && snapshot.profile() == row.shown.profile()
                && row.window.identity.equals(Identity.of(CombatObserver.knowledge(player).summary(key)));
    }

    private static void afterCpu(ServerPlayer player, String key, Pending row, AdaptationAnalysis.Decision reviewed,
                                 Set<AdaptationProfile> evidence) {
        if (row.projectile == null || !current(player, key, row) || reviewed != row.fast || !evidence.isEmpty()) {
            finish(player, key, row, reviewed);
            return;
        }
        String direct = row.window.identity.direct();
        var candidate = DeepAttackAnalysis.modelClue(row.fast, direct, evidence);
        LocalModel model = candidate == null ? null : LocalModel.configured();
        if (model == null) {
            finish(player, key, row, reviewed);
            return;
        }
        updateModel(model);
        var question = new Question(model, direct, candidate);
        QUESTIONS.offer(question, new Subscriber(player, key), answer ->
                finish(player, key, row, DeepAttackAnalysis.localAdvice(row.fast, candidate, Boolean.TRUE.equals(answer))),
                System.nanoTime());
    }

    private static void updateModel(LocalModel model) {
        if (Objects.equals(modelSettings, model)) return;
        if (modelSettings != null) {
            SESSIONS.values().forEach(session -> session.findings.values()
                    .removeIf(finding -> finding.decision().reason().equals("deep.local_model")));
        }
        QUESTIONS.cancel();
        MODEL.purge();
        stopInstalledModel();
        modelSettings = model;
        modelFailures = 0;
    }

    private static void stopInstalledModel() {
        var runtime = installedModel;
        installedModel = null;
        if (runtime != null) runtime.close();
    }

    private static void startModel(MinecraftServer server) {
        if (MODEL.getActiveCount() > 0 || !MODEL.getQueue().isEmpty()) return;
        var task = QUESTIONS.start();
        if (task == null) return;
        Question question = task.key;
        LocalModel model = question.model();
        if (model.profile() != null && installedModel == null) installedModel = new InstalledLocalModel(model.profile());
        var owned = installedModel;
        if (owned != null) installedUsedAt = System.nanoTime();
        try {
            task.attachWorker(MODEL.submit(() -> {
                Boolean answer = null;
                try {
                    var transport = LocalTransport.INSTANCE;
                    answer = owned != null
                            ? owned.confirms(transport, question.entityType(), question.candidate(), model.timeout())
                            : transport.confirms(model.endpoint(), model.name(), question.entityType(), question.candidate(), model.timeout());
                } catch (InterruptedException canceled) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Exception unavailable) {
                    com.mojang.logging.LogUtils.getLogger().debug("Experimental local model unavailable: {}", unavailable.getClass().getSimpleName());
                }
                Boolean received = answer;
                if (!server.isStopped()) server.execute(() -> {
                    if (!QUESTIONS.isActive(task)) return;
                    updateModel(enabled() ? LocalModel.configured() : null);
                    modelCompleted(task, received);
                });
            }));
        } catch (RejectedExecutionException busy) {
            modelCompleted(task, null);
        }
    }

    private static void modelCompleted(LocalModelQueue.Batch<Question, Subscriber> task, Boolean answer) {
        long now = System.nanoTime();
        if (QUESTIONS.complete(task, answer, now)) {
            if (task.key.model().profile() != null) installedUsedAt = now;
            modelFailures = answer == null ? Math.min(modelFailures + 1, 4) : 0;
            if (modelFailures > 0) modelRetryAt = now + TimeUnit.SECONDS.toNanos(1L << modelFailures);
        }
    }

    private static final class LocalTransport {
        static final NeuralTransport INSTANCE = new NeuralTransport(true);
    }

    private static void finish(ServerPlayer player, String key, Pending row, AdaptationAnalysis.Decision decision) {
        boolean valid = current(player, key, row);
        var session = SESSIONS.get(player);
        if (session == null || !session.rows.remove(key, row)) return;
        if (!valid) {
            CombatObserver.knowledge(player).advisor(key, "local");
            return;
        }
        var knowledge = CombatObserver.knowledge(player);
        if (decision == row.fast && row.shown == row.fast) {
            knowledge.advisor(key, "deep_uncertain");
            return;
        }
        if (decision == row.fast) {
            session.findings.remove(key);
        } else if (decision != row.shown && row.projectile != null && key.startsWith("attack:")) {
            if (!session.findings.containsKey(key) && session.findings.size() == MAX_ROWS)
                session.findings.remove(session.findings.keySet().iterator().next());
            session.findings.put(key,new Finding(row.window.identity,decision,player.serverLevel().getGameTime()+300));
        }
        knowledge.advisor(key, decision == row.fast ? "deep_uncertain"
                : decision.reason().equals("deep.local_model") ? "deep_model" : "deep_cpu");
        if (decision != row.shown && AdaptationEvents.state(player).applyAnalysis(key, decision)) {
            knowledge.revised(key, row.shown.profile(), decision.profile());
            DIRTY.add(player);
        }
    }

    static void forget(ServerPlayer player) {
        Session session = SESSIONS.remove(player);
        if (session != null) clearStatuses(player, session);
        DIRTY.remove(player);
        QUESTIONS.removeWaiters(subscriber -> subscriber.player() == player);
        MODEL.purge();
    }

    private static void clearStatuses(ServerPlayer player, Session session) {
        for (String key : session.rows.keySet()) CombatObserver.knowledge(player).advisor(key, "local");
    }

    static void clear() {
        SESSIONS.clear();
        DIRTY.clear();
        CPU.getQueue().clear();
        QUESTIONS.reset();
        MODEL.purge();
        stopInstalledModel();
        modelSettings = null;
        modelFailures = cpuSlots = nextPlayer = 0;
        cpuJobs = cpuExpired = 0;
    }
}
