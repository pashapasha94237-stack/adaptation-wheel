package ru.pasha.adaptationwheel.server;

import com.mojang.logging.LogUtils;
import ru.pasha.adaptationwheel.analysis.NeuralTransport;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.LocalModelProfile;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Locale;
import java.util.UUID;

/** Owns the locally installed inference process. Launch and readiness checks run on the model worker. */
final class InstalledLocalModel implements AutoCloseable {
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(1);

    private record Instance(Process process, Path keyFile, String base, String token) {}

    private static final class Installation {
        private static final Path DIRECTORY = directory();
        private static final EnumSet<LocalModelProfile> AVAILABLE = availableProfiles();

        private static EnumSet<LocalModelProfile> availableProfiles() {
            var result = EnumSet.noneOf(LocalModelProfile.class);
            if (DIRECTORY == null || !Files.isRegularFile(DIRECTORY.resolve("runtime/llama-server.exe"))) return result;
            for (var profile : LocalModelProfile.values()) {
                try {
                    if (Files.size(DIRECTORY.resolve(profile.fileName)) == profile.bytes) result.add(profile);
                } catch (IOException absent) {
                    // Installation and activation are independent. Unavailable files leave the other profile usable.
                }
            }
            return result;
        }
    }

    private static final class ReadinessClient {
        private static final HttpClient INSTANCE = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(PROBE_TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    private final LocalModelProfile profile;
    private volatile Instance instance;
    private volatile boolean ready;
    private boolean closed;

    InstalledLocalModel(LocalModelProfile profile) { this.profile = profile; }

    static LocalModelProfile resolve(LocalModelProfile preferred) {
        if (Installation.AVAILABLE.contains(preferred)) return preferred;
        return Installation.AVAILABLE.isEmpty() ? null : Installation.AVAILABLE.iterator().next();
    }
    boolean ready() {
        Instance current = instance;
        return ready && current != null && current.process().isAlive();
    }

    private static Path directory() {
        String appData = System.getenv("LOCALAPPDATA");
        return appData != null && !appData.isBlank() && System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
                ? Path.of(appData, "AdaptationWheel", "local-model") : null;
    }

    boolean confirms(NeuralTransport transport, String entityType, AdaptationProfile candidate, int timeout) throws Exception {
        Instance selected = start();
        boolean firstReview = !ready;
        if (firstReview) {
            try {
                awaitReady(selected);
            } catch (IOException | InterruptedException failure) {
                discard(selected);
                throw failure;
            }
        }
        // Vulkan may compile the first prompt's kernels after the server is already healthy.
        int replyTimeout = firstReview && profile == LocalModelProfile.QWEN35_9B ? 20 : timeout;
        return transport.confirms(selected.base() + "/v1/chat/completions", profile.alias, selected.token(), entityType, candidate, replyTimeout);
    }

    private Instance start() throws IOException {
        Instance previous;
        synchronized (this) {
            if (closed) throw new IOException("Local model session is closed");
            previous = instance;
        }
        if (previous != null && previous.process().isAlive()) return previous;
        if (previous != null) discard(previous);
        Path directory = Installation.DIRECTORY;
        Path model = directory.resolve(profile.fileName);
        if (Files.size(model) != profile.bytes) throw new IOException("Installed model is incomplete");

        int port;
        try (var listener = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[]{127, 0, 0, 1}))) {
            port = listener.getLocalPort();
        }
        String token = UUID.randomUUID().toString();
        Path keyFile = Files.createTempFile("adaptation-wheel-local-", ".key");
        try {
            Files.writeString(keyFile, token);
            Path runtime = directory.resolve("runtime");
            var launch = new ProcessBuilder(runtime.resolve("llama-server.exe").toString(), "-m", model.toString(),
                    "--alias", profile.alias, "--host", "127.0.0.1", "--port", Integer.toString(port), "--api-key-file", keyFile.toString(),
                    "--device", "Vulkan0", "--gpu-layers", "99", "--ctx-size", "1024", "--parallel", "1",
                    "--threads", "2", "--threads-batch", "2", "--temp", "0", "--reasoning", "off", "--no-ui",
                    "--log-verbosity", "4");
            launch.directory(runtime.toFile()).redirectErrorStream(true)
                    .redirectOutput(directory.resolve("llama-server.log").toFile());
            launch.environment().keySet().removeIf(name -> name.startsWith("LLAMA_"));
            var started = new Instance(launch.start(), keyFile, "http://127.0.0.1:" + port, token);
            synchronized (this) {
                if (!closed) {
                    instance = started;
                    return started;
                }
            }
            dispose(started);
            throw new IOException("Local model session is closed");
        } catch (IOException | RuntimeException failure) {
            deleteKey(keyFile);
            throw failure;
        }
    }

    private void awaitReady(Instance selected) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        var health = HttpRequest.newBuilder(URI.create(selected.base() + "/health"))
                .timeout(PROBE_TIMEOUT).GET().build();
        while (selected.process().isAlive() && System.nanoTime() - deadline < 0) {
            int status = 0;
            try {
                status = ReadinessClient.INSTANCE.send(health, HttpResponse.BodyHandlers.discarding()).statusCode();
            } catch (IOException warmingUp) {
                if (!selected.process().isAlive()) throw warmingUp;
            }
            if (status == 200) {
                synchronized (this) {
                    if (closed || selected != instance) throw new IOException("Local model session is closed");
                    ready = true;
                }
                deleteKey(selected.keyFile());
                return;
            }
            Thread.sleep(200);
        }
        throw new IOException("Installed local model did not start");
    }

    private void discard(Instance selected) {
        synchronized (this) {
            if (selected != instance) return;
            ready = false;
            instance = null;
        }
        dispose(selected);
    }

    private static void dispose(Instance selected) {
        selected.process().destroyForcibly();
        deleteKey(selected.keyFile());
    }

    private static void deleteKey(Path path) {
        try { Files.deleteIfExists(path); }
        catch (IOException failure) { LogUtils.getLogger().debug("Could not remove temporary local model key", failure); }
    }

    @Override public void close() {
        Instance selected;
        synchronized (this) {
            closed = true;
            selected = instance;
        }
        if (selected != null) discard(selected);
    }
}
