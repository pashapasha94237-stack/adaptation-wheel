package ru.pasha.adaptationwheel.server;

import ru.pasha.adaptationwheel.core.AdaptationAnalysis;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.DeepAttackAnalysis;
import ru.pasha.adaptationwheel.core.StageDurations;
import ru.pasha.adaptationwheel.server.DeepAttackReview.EvidenceWindow;
import ru.pasha.adaptationwheel.server.DeepAttackReview.Identity;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.FutureTask;

public final class DeepAttackResourcesTest {
    private DeepAttackResourcesTest() {}

    public static void run() {
        InstalledLocalModelTest.run();
        sharedAnswers();
        boundedQueue();
        cancelRunningRequest();
        removeDepartedWaiters();
        overlappingProjectileEvidence();
        modelEnvironment();
        check(DeepAttackReview.budget(4, 3, true) == 4, "A light tick permits the configured budget");
        check(DeepAttackReview.budget(4, 31, true) == 1, "The budget shrinks under load");
        check(DeepAttackReview.budget(4, 40, true) == 0, "An overloaded server defers the background task");
        check(DeepAttackReview.budget(4, 1, false) == 0, "An individual overrun must be respected");
        System.out.println("DeepAttackResourcesTest: projectile evidence, model coalescing, cancellation, subscriber cleanup, expiry and adaptive CPU budget passed.");
    }

    private static void modelEnvironment() {
        var launch = new ProcessBuilder("llama-server");
        launch.environment().put("ADAPTATION_WHEEL_API_KEY", "test-key");
        launch.environment().put("LLAMA_ARG_AGENT", "true");
        launch.environment().put("VK_DRIVER_FILES", "external-driver.json");
        var state = Path.of("model-test-state").toAbsolutePath();
        InstalledLocalModel.limitEnvironment(launch, state);
        var env = launch.environment();
        check(!env.containsKey("ADAPTATION_WHEEL_API_KEY") && !env.containsKey("LLAMA_ARG_AGENT")
                && !env.containsKey("VK_DRIVER_FILES"), "Runtime must not inherit credentials, agent flags or driver overrides");
        check(env.keySet().stream().allMatch(Set.of("SystemRoot", "WINDIR", "SystemDrive", "PATH", "TEMP", "TMP",
                "USERPROFILE", "HOME", "LOCALAPPDATA", "APPDATA")::contains), "Runtime environment is an allowlist");
        check(state.toString().equals(env.get("TEMP")) && state.toString().equals(env.get("USERPROFILE")),
                "Runtime temporary files and caches must stay in the wheel directory");
    }

    private static void sharedAnswers() {
        var queue = new LocalModelQueue<String, String>();
        var received = new ArrayList<Boolean>();
        queue.offer("bolt:cold", "alice", ignored -> { throw new AssertionError("Stale waiter was called"); }, 0, false);
        var batch = queue.start();
        queue.offer("bolt:cold", "alice", received::add, 0, false);
        queue.offer("bolt:cold", "bob", received::add, 0, false);
        check(queue.start() == null, "Only one model request can run");
        check(queue.complete(batch, true, 1), "The worker result completes its own batch");
        queue.offer("bolt:cold", "extra", received::add, 10, false);
        check(received.equals(List.of(true, true, true)), "Every fresh waiter gets the same answer");
        check(queue.stats().requests() == 1 && queue.stats().cacheHits() == 1 && queue.stats().joined() == 2, "Counters match the real requests");
        queue.offer("bolt:fire", "alice", received::add, 10, false);
        var other = queue.start();
        check(queue.complete(other, false, 20), "A different hypothesis has an independent answer");
        queue.offer("bolt:fire", "bob", received::add, 21, false);
        check(!received.get(received.size() - 1), "Rejecting a hypothesis is a cacheable answer");
        queue.offer("bolt:cold", "alice", received::add, 301_000_000_000L, false);
        var expired = queue.start();
        check(expired != null && queue.complete(expired, null, 301_000_000_000L), "An expired confirmation is requested again");
        check(received.get(received.size() - 1) == null, "A failed model request leaves the regular verdict");
        queue.offer("bolt:cold", "bob", received::add, 301_000_000_001L, false);
        var retry = queue.start();
        check(retry != null && queue.stats().errors() == 1, "A failed transport is not cached");
        queue.cancel();
        check(!queue.complete(retry, true, 301_000_000_002L), "Old worker replies cannot enter a reconfigured cache");
    }

    private static void boundedQueue() {
        var queue = new LocalModelQueue<Integer, Integer>();
        var answers = new ArrayList<Boolean>();
        for (int index = 0; index < 20; index++) queue.offer(index, index, answers::add, index, false);
        check(queue.stats().waiting() == 16 && answers.size() == 4, "The queue gives a prompt fallback at capacity");
        queue.expire(9_000_000_000L);
        check(queue.stats().waiting() == 0 && queue.stats().skipped() == 20 && answers.size() == 20,
                "Stale queued work expires without submitting any request");
    }

    private static void cancelRunningRequest() {
        var queue = new LocalModelQueue<String, String>();
        var answers = new ArrayList<Boolean>();
        queue.offer("bolt:cold", "alice", answers::add, 0, false);
        var old = queue.start();
        var oldWork = new ModelWork();
        old.attachWorker(oldWork);
        queue.cancel();
        check(oldWork.isCancelled() && oldWork.interruptRequested, "A settings change interrupts the transport");
        check(answers.size() == 1 && answers.get(0) == null && old.waiters.isEmpty(),
                "Cancellation releases the old subscribers after fallback");

        queue.offer("bolt:cold", "alice", answers::add, 1, false);
        var next = queue.start();
        check(next != null && !queue.complete(old, true, 2) && queue.isActive(next),
                "An old result cannot displace a new request for the same question");
        var nextWork = new ModelWork();
        next.attachWorker(nextWork);
        queue.reset();
        check(nextWork.isCancelled() && nextWork.interruptRequested && next.waiters.isEmpty(),
                "Closing the world interrupts its transport and releases the subscribers");
        check(answers.size() == 1 && !queue.hasWork() && !queue.complete(next, true, 3),
                "A closed world receives no further callbacks");
    }

    private static void removeDepartedWaiters() {
        var queue = new LocalModelQueue<String, String>();
        var answers = new ArrayList<Boolean>();
        queue.offer("bolt:cold", "alice", ignored -> { throw new AssertionError("Departed subscriber was called"); }, 0, false);
        queue.removeWaiters("alice"::equals);
        check(!queue.hasWork() && queue.start() == null && queue.stats().requests() == 0,
                "An unobserved question cannot launch a model");

        queue.offer("bolt:cold", "alice", ignored -> { throw new AssertionError("Departed subscriber was called"); }, 1, false);
        queue.offer("bolt:cold", "bob", answers::add, 1, false);
        var shared = queue.start();
        var work = new ModelWork();
        shared.attachWorker(work);
        queue.removeWaiters("alice"::equals);
        check(queue.isActive(shared) && !work.isCancelled(), "An active question survives while someone still needs it");
        check(queue.complete(shared, true, 2) && answers.equals(List.of(true)), "Only the remaining subscriber gets the answer");

        queue.offer("bolt:fire", "bob", answers::add, 3, false);
        var last = queue.start();
        var lastWork = new ModelWork();
        last.attachWorker(lastWork);
        queue.removeWaiters("bob"::equals);
        check(lastWork.isCancelled() && lastWork.interruptRequested && !queue.hasWork(), "The final departure interrupts the active request");
        check(!queue.complete(last, true, 4) && answers.equals(List.of(true)), "The detached worker cannot publish a stale answer");
    }

    private static void overlappingProjectileEvidence() {
        var bolt = new Identity("fixture:caster", "fixture:bolt", "fixture:impact", "phase:1");
        var first = new UUID(0, 1);
        var second = new UUID(0, 2);
        var window = EvidenceWindow.forIdentity(null, bolt, 100);
        check(window.admit(first, 100), "The first projectile opens the evidence window");
        var overlap = EvidenceWindow.forIdentity(window, bolt, 104);
        check(overlap == window && overlap.admit(second, 104), "A second projectile of the same identity shares the window");
        overlap.effect(first, AdaptationProfile.POISON, 108);
        overlap.effect(new UUID(0, 3), AdaptationProfile.FIRE, 109);
        check(overlap.evidence().equals(Set.of(AdaptationProfile.POISON)), "The late effect belongs to the first admitted projectile");

        var fast = new AdaptationAnalysis.Decision(AdaptationProfile.PROJECTILE, StageDurations.defaults(AdaptationProfile.PROJECTILE),
                88, "native.projectile", 2, AdaptationAnalysis.Memory.EMPTY, true);
        check(DeepAttackAnalysis.attributedEffect(fast, overlap.evidence()).profile() == AdaptationProfile.POISON,
                "An observed effect remains usable after the second contact");
        overlap.effect(second, AdaptationProfile.COLD, 112);
        check(DeepAttackAnalysis.attributedEffect(fast, overlap.evidence()) == fast,
                "Conflicting effects inside the same window leave the fast verdict intact");

        var phase = new Identity(bolt.owner(), bolt.direct(), bolt.damage(), "phase:2");
        var otherType = new Identity(bolt.owner(), "fixture:other_bolt", bolt.damage(), bolt.phase());
        for (Identity changed : List.of(phase, otherType)) {
            var separate = EvidenceWindow.forIdentity(window, changed, 113);
            var third = new UUID(0, 3);
            check(separate != window && separate.deadline == 129 && separate.admit(third, 113),
                    "A different type or phase opens a separate window");
            separate.effect(first, AdaptationProfile.POISON, 114);
            check(separate.evidence().isEmpty(), "A previous identity contributes no effects to the new window");
        }

        var late = EvidenceWindow.forIdentity(window, bolt, 117);
        check(late == window && late.deadline == 116 && !late.admit(new UUID(0, 4), 117),
                "Repeated contacts cannot extend the original window while the CPU is busy");
        late.effect(first, AdaptationProfile.FIRE, 117);
        check(late.evidence().equals(Set.of(AdaptationProfile.POISON, AdaptationProfile.COLD)),
                "Effects are rejected after the deadline even for a known projectile");

        var full = EvidenceWindow.forIdentity(null, bolt, 200);
        for (int id = 1; id <= 16; id++) check(full.admit(new UUID(0, id), 200), "A contact below capacity is retained");
        check(full.admit(first, 200) && !full.admit(new UUID(0, 17), 200) && full.overflowed(),
                "Reused UUIDs do not consume slots and a saturated window is flagged for fallback");
    }

    private static final class ModelWork extends FutureTask<Void> {
        private boolean interruptRequested;

        ModelWork() { super(() -> null); }

        @Override public boolean cancel(boolean mayInterruptIfRunning) {
            interruptRequested = mayInterruptIfRunning;
            return super.cancel(mayInterruptIfRunning);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
