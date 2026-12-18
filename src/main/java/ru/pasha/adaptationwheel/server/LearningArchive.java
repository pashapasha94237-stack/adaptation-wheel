package ru.pasha.adaptationwheel.server;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import ru.pasha.adaptationwheel.core.ResearchMemory;

/** Stores registry snapshots independently of the active world's filtered model. */
final class LearningArchive {
    private static final Gson JSON = new Gson();
    private static final int SCHEMA = 2;
    private static final ScheduledExecutorService IO = Executors.newSingleThreadScheduledExecutor(r -> {
        var thread = new Thread(r, "AdaptationLearningIO");
        thread.setDaemon(true);
        return thread;
    });
    // Accessed only by the I/O thread. A retry keeps the latest checkpoint for each registry.
    private static final Map<Path, Pending> PENDING = new HashMap<>();

    record Scope(String fingerprint, Map<String, String> definitions) {}
    record Snapshot(Scope scope, List<ResearchMemory.Fact> facts, List<ResearchMemory.Sample> samples,
                    Set<ResearchMemory.Context> metadata) {}
    private record FileData(int schema, List<Snapshot> snapshots) {}
    private record Update(Snapshot snapshot, boolean merge) {}
    private static final class Pending {
        final Map<Scope, Update> updates = new LinkedHashMap<>();
        boolean reset;
        int retrySeconds;

        List<Snapshot> apply(List<Snapshot> disk) {
            var snapshots = new LinkedHashMap<Scope, Snapshot>();
            if (!reset) for (var snapshot : disk) snapshots.merge(snapshot.scope(), snapshot, LearningArchive::combine);
            for (var update : updates.values()) {
                var next = update.snapshot();
                var previous = snapshots.remove(next.scope());
                if (previous != null && update.merge()) next = combine(previous, next);
                if (!next.facts().isEmpty() || !next.samples().isEmpty()) snapshots.put(next.scope(), next);
            }
            return List.copyOf(snapshots.values());
        }
    }

    private LearningArchive() {}

    static CompletableFuture<List<Snapshot>> load(Path path) {
        return CompletableFuture.supplyAsync(() -> {
            var pending = PENDING.get(path);
            try {
                var disk = pending != null && pending.reset ? List.<Snapshot>of() : read(path);
                return pending == null ? disk : pending.apply(disk);
            } catch (IOException | RuntimeException error) {
                LogUtils.getLogger().warn("Learning archive could not be read: {}", error.toString());
                return null;
            }
        }, IO);
    }

    static void save(Path path, Snapshot snapshot, boolean merge) {
        IO.execute(() -> {
            var pending = PENDING.computeIfAbsent(path, ignored -> new Pending());
            var previous = pending.updates.remove(snapshot.scope());
            var latest = previous != null && merge ? combine(previous.snapshot(), snapshot) : snapshot;
            pending.updates.put(latest.scope(), new Update(latest, merge));
            if (pending.retrySeconds == 0) flush(path, pending);
        });
    }

    static void clear(Path path) {
        IO.execute(() -> {
            var pending = new Pending();
            pending.reset = true;
            PENDING.put(path, pending);
            flush(path, pending);
        });
    }

    private static void flush(Path path, Pending pending) {
        if (PENDING.get(path) != pending) return; // A reset can supersede an older retry.
        try {
            var snapshots = pending.apply(pending.reset ? List.of() : read(path));
            if (snapshots.isEmpty()) {
                if (Files.isDirectory(path)) throw new IOException("Learning archive destination is a directory: " + path);
                Files.deleteIfExists(path);
            }
            else write(path, snapshots);
            PENDING.remove(path);
        } catch (IOException | RuntimeException error) {
            if (pending.retrySeconds == 0)
                LogUtils.getLogger().warn("Learning archive could not be saved, will retry: {}", error.toString());
            pending.retrySeconds = pending.retrySeconds == 0 ? 1 : Math.min(30, pending.retrySeconds * 2);
            IO.schedule(() -> flush(path, pending), pending.retrySeconds, TimeUnit.SECONDS);
        }
    }

    private static Snapshot combine(Snapshot previous, Snapshot next) {
        var merged = ResearchMemory.merge(ResearchMemory.restore(previous.facts(), previous.samples()),
                ResearchMemory.restore(next.facts(), next.samples()));
        var metadata = new HashSet<>(previous.metadata());
        metadata.addAll(next.metadata());
        return new Snapshot(next.scope(), merged.facts(), merged.samples(), Set.copyOf(metadata));
    }

    private static List<Snapshot> read(Path path) throws IOException {
        String content;
        try {
            content = Files.readString(path);
        } catch (NoSuchFileException missing) {
            return List.of();
        }
        var root = JsonParser.parseString(content).getAsJsonObject();
        var version = root.get("schema");
        String schema = version != null && version.isJsonPrimitive() ? version.getAsString() : "";
        if (schema.equals("1")) return List.of(decode(root, new Scope(string(root.get("fingerprint"), ""),
                definitions(root.get("definitions")))));
        var snapshots = root.get("snapshots");
        if (!schema.equals(Integer.toString(SCHEMA)) || snapshots == null || !snapshots.isJsonArray())
            throw new IOException("Unrecognized learning archive format: " + path);
        var result = new ArrayList<Snapshot>();
        for (var item : snapshots.getAsJsonArray()) {
            if (!item.isJsonObject()) continue;
            var object = item.getAsJsonObject();
            var scope = object.get("scope");
            var fields = scope != null && scope.isJsonObject() ? scope.getAsJsonObject() : new JsonObject();
            result.add(decode(object, new Scope(string(fields.get("fingerprint"), ""),
                    definitions(fields.get("definitions")))));
        }
        return result;
    }

    private static Snapshot decode(JsonObject object, Scope scope) {
        var facts = new ArrayList<ResearchMemory.Fact>();
        var samples = new ArrayList<ResearchMemory.Sample>();
        var metadata = new HashSet<ResearchMemory.Context>();
        rows(object.get("facts"), ResearchMemory.Fact.class,
                f -> !f.key().isBlank() && !f.source().startsWith("seed:") && facts.add(f));
        rows(object.get("samples"), ResearchMemory.Sample.class,
                s -> !s.context().key().isBlank() && samples.add(s));
        if (!rows(object.get("metadata"), ResearchMemory.Context.class, c -> {
            if (c.key().isBlank()) return false;
            metadata.add(c);
            return true;
        })) {
            // A damaged dependency list cannot grant portable authority to a sample.
            for (var sample : samples) metadata.add(sample.context());
        }
        return new Snapshot(scope, facts, samples, metadata);
    }

    private static <T> boolean rows(JsonElement field, Class<T> type, Predicate<T> accept) {
        if (field == null || !field.isJsonArray()) return false;
        boolean complete = true;
        for (var item : field.getAsJsonArray()) {
            try {
                T row = JSON.fromJson(item, type);
                if (row == null || !accept.test(row)) complete = false;
            } catch (RuntimeException invalidRow) {
                complete = false;
            }
        }
        return complete;
    }

    private static Map<String, String> definitions(JsonElement field) {
        if (field == null || !field.isJsonObject()) return Map.of();
        var rows = new HashMap<String, String>();
        for (var entry : field.getAsJsonObject().entrySet()) {
            String value = string(entry.getValue(), "");
            if (!entry.getKey().isBlank()) rows.put(entry.getKey(), value);
        }
        return Map.copyOf(rows);
    }

    private static String string(JsonElement field, String fallback) {
        return field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString()
                ? field.getAsString() : fallback;
    }

    private static void write(Path path, List<Snapshot> snapshots) throws IOException {
        Files.createDirectories(path.getParent());
        String json = JSON.toJson(new FileData(SCHEMA, snapshots));
        var temporary = Files.createTempFile(path.getParent(), path.getFileName().toString(), ".tmp");
        try {
            Files.writeString(temporary, json);
            try {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static void awaitIO() {
        try {
            IO.submit(() -> {}).get(3, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ignored) {
        }
    }
}
