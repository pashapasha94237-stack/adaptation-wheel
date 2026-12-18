package ru.pasha.adaptationwheel.server;

import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class InstalledLocalModelTest {
    private InstalledLocalModelTest() {}

    public static void main(String[] args) {
        run();
    }

    static void run() {
        try {
            firstTimeoutThenGeneration();
        } catch (Exception failure) {
            throw new AssertionError("Unexpected generation failure", failure);
        }
        installedQueueWaitIsBounded();
        System.out.println("InstalledLocalModelTest: cold timeout recovery, warm timeout recovery, FIFO and queue deadlines passed.");
    }

    private static void firstTimeoutThenGeneration() throws Exception {
        var readiness = new InstalledLocalModel.Readiness();
        check(!readiness.httpReady(), "A new process has not passed the HTTP probe");
        readiness.markHttpReady();
        check(readiness.httpReady() && !readiness.generated(), "HTTP readiness alone cannot warm up generation");

        var queue = new LocalModelQueue<String, String>();
        var answers = new ArrayList<Boolean>();
        queue.offer("first", "alice", answers::add, 0, true);
        var first = queue.start();
        queue.offer("second", "bob", answers::add, seconds(1), true);
        queue.offer("third", "carol", answers::add, seconds(2), true);

        assertTimeout(readiness, 45);
        check(readiness.httpReady() && !readiness.generated(), "A cold timeout preserves the live HTTP session only");
        queue.expire(seconds(65));
        check(queue.complete(first, null, seconds(65)), "The timed-out request should complete with fallback");
        check(answers.size() == 1 && answers.get(0) == null, "Only the timed-out request receives fallback");
        queue.offer("first", "dave", answers::add, seconds(66), true);
        check(queue.stats().cacheHits() == 0, "A timeout must not be cached as a rejection");

        // Even after the longest configured backoff, the oldest waiting question gets the worker.
        queue.expire(seconds(81));
        var second = queue.start();
        check(second != null && second.key.equals("second"), "The next question survives a cold attempt and keeps FIFO order");
        boolean accepted = readiness.confirm(8, timeout -> {
            check(timeout == 45, "The second generation still needs the full cold deadline");
            return true;
        });
        check(accepted && readiness.generated(), "The successful generation warms the process");
        check(queue.complete(second, accepted, seconds(82)) && answers.size() == 2 && Boolean.TRUE.equals(answers.get(1)),
                "The next subscriber receives the recovered answer");
        check(queue.start().key.equals("third"), "Repeating the failed question cannot jump the queue");

        check(!readiness.confirm(8, timeout -> {
            check(timeout == 8, "A warm process uses the normal reply deadline");
            return false;
        }) && readiness.generated(), "A valid rejection is also a completed generation");
        assertTimeout(readiness, 8);
        check(readiness.httpReady() && !readiness.generated(), "A warm timeout restores the cold deadline");
        check(!readiness.confirm(8, timeout -> {
            check(timeout == 45, "The next generation after a warm timeout gets the full deadline");
            return false;
        }) && readiness.generated(), "A valid rejection can recover a generation after a timeout");
    }

    private static void installedQueueWaitIsBounded() {
        var queue = new LocalModelQueue<String, String>();
        var answers = new ArrayList<String>();
        queue.offer("installed", "alice", answer -> answers.add("installed:" + answer), 0, true);
        queue.offer("loopback", "bob", answer -> answers.add("loopback:" + answer), seconds(1), false);
        queue.expire(seconds(9));
        check(answers.equals(List.of("loopback:null")), "The external endpoint keeps its original eight-second queue deadline");
        long startup = InstalledLocalModel.STARTUP_TIMEOUT.toSeconds();
        check(startup == 60, "Cold Vulkan startup has a separate bounded deadline");
        queue.expire(seconds(startup + ru.pasha.adaptationwheel.analysis.NeuralTransport.MAX_LOCAL_TIMEOUT_SECONDS + 16));
        check(queue.stats().waiting() == 1, "The next question survives a cold start, generation and backoff");
        queue.expire(seconds(149));
        check(queue.stats().waiting() == 1, "The installed question keeps its bounded recovery window");
        queue.expire(seconds(150));
        check(answers.equals(List.of("loopback:null", "installed:null")) && !queue.hasWork(),
                "The installed question falls back at its own deadline");
    }

    private static void assertTimeout(InstalledLocalModel.Readiness readiness, int expected) throws Exception {
        try {
            readiness.confirm(8, timeout -> {
                check(timeout == expected, "Unexpected generation timeout: " + timeout);
                throw new SocketTimeoutException("fixture");
            });
            throw new AssertionError("A timeout must propagate to the queue as a failed request");
        } catch (SocketTimeoutException expectedTimeout) {
            check("fixture".equals(expectedTimeout.getMessage()), "The original timeout reaches the caller");
        }
    }

    private static long seconds(long value) {
        return TimeUnit.SECONDS.toNanos(value);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
