package ru.pasha.adaptationwheel.server;

import com.mojang.logging.LogUtils;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.analysis.LocalModelFiles;
import ru.pasha.adaptationwheel.analysis.LocalModelInstaller;
import ru.pasha.adaptationwheel.analysis.NeuralTransport;
import ru.pasha.adaptationwheel.analysis.SandboxModelHttp;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.LocalModelProfile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** Owns the locally installed inference process. Launch and readiness checks run on the model worker. */
final class InstalledLocalModel implements AutoCloseable {
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(1);
    // Cold Vulkan startup includes loading the entire GGUF into device memory.
    static final Duration STARTUP_TIMEOUT = Duration.ofSeconds(60);

    private record Instance(WindowsModelSandbox process, Path keyFile, String token, Readiness readiness) {}

    @FunctionalInterface
    interface Generation {
        boolean confirm(int timeoutSeconds) throws Exception;
    }

    static final class Readiness {
        private boolean httpReady; // Only the model worker probes the endpoint.
        private volatile boolean generated; // The server thread also reads this for model status.

        boolean httpReady() { return httpReady; }
        void markHttpReady() { httpReady = true; }
        boolean generated() { return generated; }

        boolean confirm(int warmTimeoutSeconds, Generation generation) throws Exception {
            // Vulkan may compile the first prompt's kernels after the server is already healthy.
            int timeout = generated ? warmTimeoutSeconds : NeuralTransport.MAX_LOCAL_TIMEOUT_SECONDS;
            try {
                boolean answer = generation.confirm(timeout);
                generated = true;
                return answer;
            } catch (Exception failure) {
                // A failed request keeps the live process and gives the next question a full deadline.
                generated = false;
                throw failure;
            }
        }
    }

    private final LocalModelProfile profile;
    private volatile Instance instance;
    private volatile boolean closed;

    InstalledLocalModel(LocalModelProfile profile) { this.profile = profile; }

    static LocalModelProfile resolve(LocalModelProfile preferred) {
        var status = LocalModelInstaller.snapshot(preferred);
        if (status.phase() == LocalModelInstaller.Phase.READY) return preferred;
        if (status.phase() != LocalModelInstaller.Phase.IDLE && status.phase() != LocalModelInstaller.Phase.REPAIR) return null;
        for (LocalModelProfile profile : LocalModelProfile.values()) {
            if (profile != preferred && LocalModelInstaller.available(profile)) return profile;
        }
        return null;
    }
    boolean ready() {
        Instance current = instance;
        return current != null && current.readiness().generated() && current.process().isAlive();
    }

    boolean confirms(NeuralTransport transport, String entityType, AdaptationProfile candidate, int timeout) throws Exception {
        Instance selected = start();
        var readiness = selected.readiness();
        if (!readiness.httpReady()) {
            try {
                awaitReady(selected);
            } catch (IOException | InterruptedException failure) {
                discard(selected);
                throw failure;
            }
        }
        checkAllowed();
        return readiness.confirm(timeout, replyTimeout ->
                transport.confirms(selected.process().socket(), profile.alias, selected.token(), entityType, candidate, replyTimeout));
    }

    private void checkAllowed() throws IOException {
        LocalModelFiles.checkInterrupted();
        if (closed || !DeepAttackReview.enabled() || !LearningConfig.NEURAL_ENABLED.get()
                || !LearningConfig.DEEP_INSTALLED_MODEL.get() || resolve(LearningConfig.DEEP_MODEL_PROFILE.get()) != profile) {
            throw new IOException("Local model session is no longer enabled");
        }
    }

    private Instance start() throws IOException {
        checkAllowed();
        Instance previous = instance;
        if (previous != null && previous.process().isAlive()) return previous;
        if (previous != null) discard(previous);
        Path directory = LocalModelInstaller.directory();
        Path runtime = LocalModelInstaller.runtime();
        if (directory == null || runtime == null) throw new IOException("Local llama-server is unavailable");
        Path model = directory.resolve(profile.fileName);

        String token = UUID.randomUUID().toString();
        WindowsModelSandbox sandbox = null;
        Path keyFile = null;
        try {
            var files = SandboxModelFiles.prepare(directory, runtime, model, profile);
            sandbox = WindowsModelSandbox.prepare(files, this::checkAllowed);
            Path key = sandbox.work().resolve(UUID.randomUUID() + ".key");
            Files.writeString(key, token, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            keyFile = key;
            var launch = new ProcessBuilder(files.executable().toString(), "-m", files.model().toString(),
                    "--alias", profile.alias, "--host", sandbox.socket().getFileName().toString(), "--api-key-file", keyFile.toString(),
                    "--device", "Vulkan0", "--gpu-layers", "99", "--ctx-size", "1024", "--parallel", "1",
                    "--threads", "2", "--threads-batch", "2", "--temp", "0", "--reasoning", "off",
                    "--offline", "--no-ui", "--no-agent", "--no-ui-mcp-proxy", "--no-slots", "--no-cache-idle-slots",
                    "--cors-origins", "http://localhost", "--log-verbosity", "3");
            limitEnvironment(launch, sandbox.work());
            sandbox.launch(launch, keyFile, this::checkAllowed);
            var started = new Instance(sandbox, keyFile, token, new Readiness());
            synchronized (this) {
                checkAllowed();
                instance = started;
                return started;
            }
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
        if (java.io.File.separatorChar == '\\') {
            Path system = WindowsModelSandbox.systemDirectory();
            Path windows = system.getParent();
            env.put("SystemRoot", windows.toString());
            env.put("WINDIR", windows.toString());
            env.put("SystemDrive", windows.getRoot().toString().substring(0, 2));
            env.put("PATH", system.toString());
        }
        for (String name : List.of("TEMP", "TMP", "USERPROFILE", "HOME", "LOCALAPPDATA", "APPDATA")) {
            env.put(name, state.toString());
        }
    }

    private void awaitReady(Instance selected) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + STARTUP_TIMEOUT.toNanos();
        Path socket = selected.process().socket();
        while (selected.process().isAlive() && System.nanoTime() - deadline < 0) {
            checkAllowed();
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
                    selected.readiness().markHttpReady();
                }
                deleteKey(selected.keyFile());
                return;
            }
            Thread.sleep(200);
        }
        if (!selected.process().isAlive()) throw new IOException("Installed local model exited during startup");
        throw new java.net.SocketTimeoutException("Installed local model startup timed out");
    }

    private void discard(Instance selected) {
        synchronized (this) {
            if (selected != instance) return;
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
