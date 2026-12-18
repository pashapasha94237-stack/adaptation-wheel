package ru.pasha.adaptationwheel.server;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** The server thread owns the queue and cache. The worker receives only a batch's question. */
final class LocalModelQueue<K, W> {
    private static final int MAX_QUESTIONS = 16, MAX_WAITERS = 16, MAX_CACHE = 256;
    private static final long ENDPOINT_WAIT_NANOS = TimeUnit.SECONDS.toNanos(8);
    // Budget one cold start, a full generation, backoff and local file verification.
    private static final long INSTALLED_WAIT_NANOS = TimeUnit.SECONDS.toNanos(150);
    private static final long YES_NANOS = 300_000_000_000L, NO_NANOS = 60_000_000_000L;

    private record Answer(boolean confirmed, long expiresAt) {}

    record Stats(long requests, long cacheHits, long joined, long errors, long skipped, int waiting, boolean active) {}

    static final class Batch<K, W> {
        final K key;
        final long expiresAt;
        final Map<W, Consumer<Boolean>> waiters = new LinkedHashMap<>();
        private Future<?> worker;

        Batch(K key, long expiresAt) {
            this.key = key;
            this.expiresAt = expiresAt;
        }

        void reply(Boolean result) {
            try {
                waiters.values().forEach(consumer -> consumer.accept(result));
            } finally {
                waiters.clear();
            }
        }

        void attachWorker(Future<?> work) {
            worker = work;
        }

        void cancelWorker() {
            if (worker != null) worker.cancel(true);
            worker = null;
        }
    }

    private final Map<K, Answer> cache = new LinkedHashMap<>(32, .75F, true);
    private final Map<K, Batch<K, W>> waiting = new LinkedHashMap<>();
    private Batch<K, W> active;
    private long requests, hits, joined, errors, skipped;

    void offer(K key, W waiter, Consumer<Boolean> answer, long now, boolean installed) {
        Answer stored = cache.get(key);
        if (stored != null) {
            if (now - stored.expiresAt() < 0) {
                hits++;
                answer.accept(stored.confirmed());
                return;
            }
            cache.remove(key);
        }
        Batch<K, W> batch = active != null && active.key.equals(key) ? active : waiting.get(key);
        if (batch != null) {
            if (batch.waiters.containsKey(waiter) || batch.waiters.size() < MAX_WAITERS) {
                batch.waiters.put(waiter, answer);
                joined++;
            } else {
                skipped++;
                answer.accept(null);
            }
        } else if (waiting.size() == MAX_QUESTIONS) {
            skipped++;
            answer.accept(null);
        } else {
            batch = new Batch<>(key, now + (installed ? INSTALLED_WAIT_NANOS : ENDPOINT_WAIT_NANOS));
            batch.waiters.put(waiter, answer);
            waiting.put(key, batch);
        }
    }

    void expire(long now) {
        for (Iterator<Batch<K, W>> iter = waiting.values().iterator(); iter.hasNext();) {
            Batch<K, W> batch = iter.next();
            if (now - batch.expiresAt < 0) continue;
            iter.remove();
            skipped += batch.waiters.size();
            batch.reply(null);
        }
    }

    Batch<K, W> start() {
        if (active != null || waiting.isEmpty()) return null;
        var head = waiting.values().iterator();
        active = head.next();
        head.remove();
        requests++;
        return active;
    }

    /** A missing answer is a transport failure. A false answer is cacheable. */
    boolean complete(Batch<K, W> batch, Boolean reply, long now) {
        if (!isActive(batch)) return false;
        active = null;
        if (reply == null) {
            errors++;
        } else {
            cache.put(batch.key, new Answer(reply, now + (reply ? YES_NANOS : NO_NANOS)));
            if (cache.size() > MAX_CACHE) cache.remove(cache.keySet().iterator().next());
        }
        batch.reply(reply);
        return true;
    }

    boolean isActive(Batch<K, W> batch) { return batch != null && active == batch; }

    void removeWaiters(Predicate<? super W> leaving) {
        waiting.values().removeIf(batch -> {
            batch.waiters.keySet().removeIf(leaving);
            return batch.waiters.isEmpty();
        });
        if (active != null) {
            active.waiters.keySet().removeIf(leaving);
            if (active.waiters.isEmpty()) cancelActive();
        }
    }

    private Batch<K, W> cancelActive() {
        Batch<K, W> batch = active;
        active = null;
        if (batch != null) batch.cancelWorker();
        return batch;
    }

    void cancel() {
        var canceled = cancelActive();
        if (canceled != null) canceled.reply(null);
        waiting.values().forEach(batch -> batch.reply(null));
        waiting.clear();
        cache.clear();
    }

    void reset() {
        var batch = cancelActive();
        if (batch != null) batch.waiters.clear();
        waiting.clear();
        cache.clear();
        requests = hits = joined = errors = skipped = 0;
    }

    boolean hasWork() { return active != null || !waiting.isEmpty(); }

    Stats stats() { return new Stats(requests, hits, joined, errors, skipped, waiting.size(), active != null); }
}
