package ru.pasha.adaptationwheel.server;

import ru.pasha.adaptationwheel.core.AdaptationAnalysis;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.AdaptationState;
import ru.pasha.adaptationwheel.core.CombatKnowledge;
import ru.pasha.adaptationwheel.core.NeuralAdvice;
import ru.pasha.adaptationwheel.core.StageDurations;

/** Exercises the server's cache lookup and completion handler with an in-memory transport result. */
public final class NeuralAdvisorTest {
    private static final String KEY = "mob:fixture:caster";
    private static final NeuralAdvice REPLY = new NeuralAdvice(AdaptationProfile.COLD, 12, 25, 92);
    private static final AdaptationAnalysis.Memory MEMORY = new AdaptationAnalysis.Memory(3, .2, .3, 0, 0);
    private static final AdaptationAnalysis.Decision WEAK = local(74, "name.hint");

    private final NeuralAdvisor.AdviceCache cache = new NeuralAdvisor.AdviceCache();
    private final CombatKnowledge knowledge = new CombatKnowledge();
    private final AdaptationState state = new AdaptationState();
    private final NeuralAdvisor.AdviceContext requested = describe("phase:1", "far");

    private NeuralAdvisorTest() {
        check(state.applyAnalysis(KEY, WEAK), "Could not prepare local decision");
        cache.start(KEY, requested);
        knowledge.advisor(KEY, "pending");
    }

    public static void run() {
        unchangedContext();
        failedAdviceStaysLocal();
        changedContext("phase:2", "far");
        changedContext("phase:1", "near");
        protectedDecision(local(85, "registry.magic"));
        protectedDecision(local(50, "species.main"));
        protectedDecision(local(79, "learned.research"));
        protectedDecision(local(76, "learned.observation"));
    }

    private static void unchangedContext() {
        var test = new NeuralAdvisorTest();
        check(test.complete(), "Unchanged request should complete");
        var row = test.state.snapshot(KEY);
        check(row.profile() == REPLY.profile() && row.analysisReason().equals("online.advisory")
                        && row.analysisConfidence() == 80 && REPLY.timings().equals(row.analyzedDurations()),
                "Queued reply should update the weak decision on a mob row");
        var cached = test.cache.lookup(KEY, test.describe("phase:1", "far"), WEAK);
        check(cached.profile() == REPLY.profile() && cached.reason().equals("online.advisory")
                        && cached.confidence() == 80 && cached.memory() == MEMORY,
                "Matching cache entry should reuse advice and preserve local observations");
    }

    private static void failedAdviceStaysLocal() {
        var test = new NeuralAdvisorTest();
        var before = test.state.snapshot(KEY);
        check(test.cache.complete(KEY, test.requested, test.knowledge, test.state, MEMORY, REPLY, "fallback"),
                "Gateway failure must close the matching request");
        check(!test.cache.isWaiting(KEY, test.requested)
                        && test.knowledge.summary(KEY).advisor().equals("fallback")
                        && test.cache.lookup(KEY, test.requested, WEAK) == WEAK
                        && before.equals(test.state.snapshot(KEY)),
                "Failed advice must not alter or cache an answer");
    }

    private static void changedContext(String phase, String range) {
        var cached = new NeuralAdvisorTest();
        check(cached.complete(), "Expected cached fixture");
        var changed = cached.describe(phase, range);
        check(cached.cache.lookup(KEY, changed, WEAK) == WEAK, "Stale cached reply for " + changed);
        check(changed.retryKey(KEY).equals(cached.requested.retryKey(KEY)), "Retry cooldown changed with context");

        var queued = new NeuralAdvisorTest();
        var before = queued.state.snapshot(KEY);
        queued.describe(phase, range);
        check(!queued.complete(), "Stale queued reply for " + changed);
        check(before.equals(queued.state.snapshot(KEY)) && queued.knowledge.summary(KEY).advisor().equals("local")
                        && !queued.cache.isWaiting(KEY, queued.requested),
                "Stale reply must release its waiting state without touching the current decision");
        check(queued.cache.lookup(KEY, queued.requested, WEAK) == WEAK, "Stale reply entered the cache");
    }

    private static void protectedDecision(AdaptationAnalysis.Decision protectedLocal) {
        var cached = new NeuralAdvisorTest();
        check(cached.complete(), "Expected cached fixture");
        check(cached.cache.lookup(KEY, cached.requested, protectedLocal) == protectedLocal,
                "Cached advice replaced " + protectedLocal.reason());

        var queued = new NeuralAdvisorTest();
        check(queued.state.applyAnalysis(KEY, protectedLocal), "Could not update snapshot during request");
        var before = queued.state.snapshot(KEY);
        check(queued.complete() && queued.knowledge.summary(KEY).advisor().equals("local"),
                "Latest snapshot should select the local advisor");
        check(before.equals(queued.state.snapshot(KEY)), "Queued advice replaced " + protectedLocal.reason());
        check(queued.cache.lookup(KEY, queued.requested, WEAK) == WEAK, "Rejected advice entered the cache");
    }

    private NeuralAdvisor.AdviceContext describe(String phase, String range) {
        knowledge.describe(new CombatKnowledge.Fact(KEY, "caster-1", "fixture:caster", "fixture:orb", "fixture:pulse",
                "", range, phase, CombatKnowledge.Kind.IMPACT, 10));
        return NeuralAdvisor.AdviceContext.of(knowledge.summary(KEY));
    }

    private boolean complete() {
        return cache.complete(KEY, requested, knowledge, state, MEMORY, REPLY, "online");
    }

    private static AdaptationAnalysis.Decision local(int confidence, String reason) {
        var profile = AdaptationProfile.MAGIC;
        return new AdaptationAnalysis.Decision(profile, StageDurations.defaults(profile), confidence, reason,
                MEMORY.observations(), MEMORY, true);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
