package ru.pasha.adaptationwheel.server;

import com.mojang.logging.LogUtils;
import ru.pasha.adaptationwheel.analysis.LocalModelInstaller;
import ru.pasha.adaptationwheel.analysis.NeuralTransport;
import ru.pasha.adaptationwheel.analysis.SandboxModelHttp;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.LocalModelProfile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** Owns the locally installed inference process. Launch and readiness checks run on the model worker. */
final class InstalledLocalModel implements AutoCloseable {
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(1);

    private record Instance(WindowsModelSandbox process, Path keyFile, String token) {}

    private final LocalModelProfile profile;
    private volatile Instance instance;
    private volatile boolean ready;
    private boolean closed;

    InstalledLocalModel(LocalModelProfile profile) { this.profile = profile; }

    static LocalModelProfile resolve(LocalModelProfile preferred) {
        if (LocalModelInstaller.available(preferred)) return preferred;
        for (LocalModelProfile profile : LocalModelProfile.values()) {
            if (profile != preferred && LocalModelInstaller.available(profile)) return profile;
        }
        return null;
    }
    boolean ready() {
        Instance current = instance;
        return ready && current != null && current.process().isAlive();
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
        int replyTimeout = firstReview ? NeuralTransport.MAX_LOCAL_TIMEOUT_SECONDS : timeout;
        return transport.confirms(selected.process().socket(), profile.alias, selected.token(), entityType, candidate, replyTimeout);
    }

    private Instance start() throws IOException {
        Instance previous;
        synchronized (this) {
            if (closed) throw new IOException("Local model session is closed");
            previous = instance;
        }
        if (previous != null && previous.process().isAlive()) return previous;
        if (previous != null) discard(previous);
        Path directory = LocalModelInstaller.directory();
        Path runtime = LocalModelInstaller.runtime();
        if (directory == null || runtime == null) throw new IOException("Local llama-server is unavailable");
        Path model = directory.resolve(profile.fileName);
        if (Files.size(model) != profile.bytes) throw new IOException("Installed model is incomplete");

        String token = UUID.randomUUID().toString();
        WindowsModelSandbox sandbox = null;
        Path keyFile = null;
        try {
            var files = SandboxModelFiles.prepare(directory, runtime, model, profile);
            sandbox = WindowsModelSandbox.prepare(directory, files.runtime(), files.model());
            keyFile = Files.createTempFile(sandbox.work(), "model-", ".key");
            Files.writeString(keyFile, token);
            var launch = new ProcessBuilder(files.runtime().resolve("llama-server.exe").toString(), "-m", files.model().toString(),
                    "--alias", profile.alias, "--host", sandbox.socket().getFileName().toString(), "--api-key-file", keyFile.toString(),
                    "--device", "Vulkan0", "--gpu-layers", "99", "--ctx-size", "1024", "--parallel", "1",
                    "--threads", "2", "--threads-batch", "2", "--temp", "0", "--reasoning", "off",
                    "--offline", "--no-ui", "--no-agent", "--no-ui-mcp-proxy", "--no-slots", "--no-cache-idle-slots",
                    "--cors-origins", "http://localhost", "--log-verbosity", "3");
            limitEnvironment(launch, sandbox.cache());
            sandbox.launch(launch, directory.resolve("llama-server.log"));
            var started = new Instance(sandbox, keyFile, token);
            synchronized (this) {
                if (!closed) {
                    instance = started;
                    return started;
                }
            }
            dispose(started);
            throw new IOException("Local model session is closed");
        } catch (IOException | RuntimeException | LinkageError failure) {
            deleteKey(keyFile);
            if (sandbox != null) sandbox.close();
            throw new IOException("Could not start Qwen in the Windows AppContainer", failure);
        }
    }

    static void limitEnvironment(ProcessBuilder launch, Path state) {
        // Keep OS loading information and give the process its own cache and temporary paths.
        // JVM options, launcher settings, API tokens and user-defined llama.cpp options are not inherited.
        var env = launch.environment();
        env.clear();
        for (String name : List.of("SystemRoot", "WINDIR", "SystemDrive")) {
            String value = System.getenv(name);
            if (value != null && !value.isBlank()) env.put(name, value);
        }
        String systemRoot = env.get("SystemRoot");
        if (systemRoot != null) env.put("PATH", Path.of(systemRoot, "System32").toString());
        for (String name : List.of("TEMP", "TMP", "USERPROFILE", "HOME", "LOCALAPPDATA", "APPDATA")) {
            env.put(name, state.toString());
        }
    }

    private void awaitReady(Instance selected) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        Path socket = selected.process().socket();
        while (selected.process().isAlive() && System.nanoTime() - deadline < 0) {
            int status = 0;
            try {
                status = SandboxModelHttp.modelsStatus(socket, selected.token(), PROBE_TIMEOUT);
            } catch (IOException warmingUp) {
                if (!selected.process().isAlive()) throw warmingUp;
            }
            if (status == 200) {
                if (SandboxModelHttp.modelsStatus(socket, null, PROBE_TIMEOUT) != 401) {
                    throw new IOException("Local model endpoint does not require the launch key");
                }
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
        deleteKey(selected.keyFile());
        selected.process().close();
    }

    private static void deleteKey(Path path) {
        if (path == null) return;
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
