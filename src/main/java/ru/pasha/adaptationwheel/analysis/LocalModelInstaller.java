package ru.pasha.adaptationwheel.analysis;

import ru.pasha.adaptationwheel.core.LocalModelProfile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/** Verifies a manually installed Windows runtime and GGUF files. Never provisions files or starts a process. */
public final class LocalModelInstaller {
    public enum Phase { IDLE, CHECKING, REPAIR, PREPARING, RUNTIME, MODEL, VERIFYING, READY, PAUSED, FAILED, TLS_ERROR, NO_SPACE, BUSY, UNSUPPORTED }
    public enum Consent { WAIT, ASK, CONTINUE }

    public record Snapshot(LocalModelProfile profile, Phase phase, long bytes, long total) {
        public boolean running() {
            return phase == Phase.PREPARING || phase == Phase.RUNTIME || phase == Phase.MODEL || phase == Phase.VERIFYING;
        }

        public boolean canInstall() {
            return !running() && phase != Phase.CHECKING && phase != Phase.READY && phase != Phase.UNSUPPORTED;
        }

        public Consent consent() {
            if (phase == Phase.CHECKING || running()) return Consent.WAIT;
            // Finding files is not consent to run an external program.
            return phase == Phase.UNSUPPORTED ? Consent.CONTINUE : Consent.ASK;
        }
    }

    record Artifact(long bytes, String sha256) {}

    private static final List<String> RUNTIMES = List.of("runtime", "runtime-b12855");
    private static final List<String> REQUIRED_RUNTIME = List.of(
            "llama-server.exe", "llama-server-impl.dll", "llama.dll", "llama-common.dll",
            "ggml.dll", "ggml-base.dll", "ggml-vulkan.dll", "ggml-cpu-x64.dll", "libomp.dll", "mtmd.dll");

    private static final class Installation {
        private static final Path DIRECTORY = findDirectory();
        private static final Readiness FILES = new Readiness(DIRECTORY, LocalModelInstaller::modelArtifact,
                LocalModelInstaller::runtimeChecksums, REQUIRED_RUNTIME);
    }

    /** All state changes are serialized here. Directory enumeration and hashing never hold the monitor. */
    static final class Readiness {
        private final Path root;
        private final Function<LocalModelProfile, Artifact> artifacts;
        private final Supplier<Map<String, String>> pins;
        private final List<String> required;
        private final Map<LocalModelProfile, Phase> phases = new EnumMap<>(LocalModelProfile.class);
        private Path runtime;
        private long lastScan = System.nanoTime() - TimeUnit.SECONDS.toNanos(1);
        private Thread worker;
        private LocalModelProfile active;

        Readiness(Path root, Function<LocalModelProfile, Artifact> artifacts, Supplier<Map<String, String>> pins, List<String> required) {
            this.root = root;
            this.artifacts = artifacts;
            this.pins = pins;
            this.required = required;
        }

        synchronized Phase phase(LocalModelProfile profile) { return phases.getOrDefault(profile, Phase.CHECKING); }
        synchronized LocalModelProfile active() { return active; }
        synchronized Path runtime() { return runtime; }

        synchronized Snapshot snapshot(LocalModelProfile selected) {
            requestRefresh();
            LocalModelProfile profile = active != null ? active : selected;
            Phase status = phase(profile);
            return new Snapshot(profile, status, status == Phase.READY ? profile.bytes : 0, profile.bytes);
        }

        synchronized void requestRefresh() {
            if (worker == null && System.nanoTime() - lastScan >= TimeUnit.SECONDS.toNanos(1)) start(null);
        }

        synchronized void install(LocalModelProfile profile) {
            if (active != null || profile == null) return;
            if (worker != null) worker.interrupt(); // Supersede an automatic poll.
            phases.put(profile, Phase.VERIFYING);
            start(profile);
        }

        synchronized void pause() {
            if (worker == null) return;
            if (active != null) phases.put(active, Phase.PAUSED);
            worker.interrupt();
            worker = null;
            active = null;
        }

        private void start(LocalModelProfile selected) {
            active = selected;
            worker = new Thread(() -> scan(selected), "Adaptation-local-model-integrity");
            worker.setDaemon(true);
            // Keep automatic scans in the background. A check requested from the menu must make progress under load.
            worker.setPriority(selected == null ? Thread.MIN_PRIORITY : Thread.NORM_PRIORITY);
            worker.start();
        }

        private void scan(LocalModelProfile selected) {
            var next = new EnumMap<LocalModelProfile, Phase>(LocalModelProfile.class);
            Path found = null;
            try {
                boolean polling = selected == null;
                found = findRuntime(polling);
                for (LocalModelProfile profile : LocalModelProfile.values()) {
                    if (!polling && profile != selected) continue;
                    Phase previous = phase(profile);
                    if (previous == Phase.PAUSED) continue;
                    Path model = root.resolve(profile.fileName);
                    if (found != null && verifiedModel(model, artifacts.apply(profile), polling)) {
                        next.put(profile, Phase.READY);
                    } else if (previous == Phase.READY || previous == Phase.REPAIR || Files.exists(model, LinkOption.NOFOLLOW_LINKS)) {
                        next.put(profile, Phase.REPAIR);
                    } else {
                        next.put(profile, Phase.IDLE);
                    }
                }
            } catch (RuntimeException failure) {
                found = null;
                for (LocalModelProfile profile : LocalModelProfile.values()) {
                    if (phase(profile) != Phase.PAUSED) next.put(profile, Phase.FAILED);
                }
            }
            synchronized (this) {
                // A cancelled or superseded worker can never publish READY, even if an I/O call ignored interrupt.
                if (worker != Thread.currentThread()) return;
                runtime = found;
                if (found == null) phases.replaceAll((profile, old) -> old == Phase.READY ? Phase.REPAIR : old);
                phases.putAll(next);
                lastScan = System.nanoTime();
                active = null;
                worker = null;
            }
        }

        private boolean verifiedModel(Path file, Artifact artifact, boolean polling) {
            try {
                return LocalModelFiles.size(file) == artifact.bytes() && LocalModelFiles.matches(file, artifact.sha256(), polling);
            } catch (IOException unavailable) { return false; }
        }

        private Path findRuntime(boolean polling) {
            var checksums = pins.get();
            for (String folder : RUNTIMES) {
                Path candidate = root.resolve(folder);
                try {
                    var libraries = runtimeFiles(candidate, checksums, required);
                    boolean valid = true;
                    for (Path file : libraries) {
                        if (!LocalModelFiles.matches(file, checksums.get(file.getFileName().toString().toLowerCase(Locale.ROOT)), polling)) {
                            valid = false;
                            break;
                        }
                    }
                    if (valid) return candidate;
                } catch (IOException unavailable) {
                    if (Thread.currentThread().isInterrupted()) return null;
                }
            }
            return null;
        }
    }

    private LocalModelInstaller() {}

    private static Path findDirectory() {
        String appData = System.getenv("LOCALAPPDATA");
        if (appData == null || !System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
                || !appData.matches("[A-Za-z]:[\\\\/].*")) return null;
        try {
            return Path.of(appData, "AdaptationWheel", "local-model").normalize();
        } catch (java.nio.file.InvalidPathException invalid) { return null; }
    }

    public static Path directory() { return Installation.DIRECTORY; }
    public static Path runtime() { return Installation.FILES.runtime(); }

    /** Structural allowlist shared by status polling and the native launch guard. Hashes are checked separately. */
    public static List<Path> runtimeFiles(Path directory) throws IOException {
        return runtimeFiles(directory, runtimeChecksums(), REQUIRED_RUNTIME);
    }

    private static List<Path> runtimeFiles(Path directory, Map<String, String> pins, List<String> required) throws IOException {
        if (!RUNTIMES.contains(directory.getFileName().toString()) || !pins.keySet().containsAll(required)) {
            throw new IOException("Unknown local runtime or missing checksums");
        }
        LocalModelFiles.requireDirectory(directory.getParent());
        LocalModelFiles.requireDirectory(directory);
        var names = new HashSet<String>();
        var files = new ArrayList<Path>();
        try (var entries = Files.newDirectoryStream(directory)) {
            for (Path entry : entries) {
                LocalModelFiles.checkInterrupted();
                String name = entry.getFileName().toString();
                if (!name.matches("[A-Za-z0-9][A-Za-z0-9_.-]*") || !names.add(name.toLowerCase(Locale.ROOT))) {
                    throw new IOException("Ambiguous runtime entry");
                }
                LocalModelFiles.size(entry); // Reject nested directories, links and special files, including sidecars.
                if (pins.containsKey(name.toLowerCase(Locale.ROOT))) files.add(entry);
                else if (!licenseNotice(name)) throw new IOException("Unexpected file in llama.cpp runtime");
            }
        }
        if (!names.containsAll(required)) {
            throw new IOException("Incomplete local runtime");
        }
        return files.stream().sorted().toList();
    }

    private static boolean licenseNotice(String name) {
        return name.matches("(?i)license([-_][a-z0-9_-]+)?(\\.txt|\\.md)?");
    }

    private static final class RuntimePins {
        private static final Map<String, String> SHA256 = load();

        private static Map<String, String> load() {
            var properties = new Properties();
            try (var input = LocalModelInstaller.class.getResourceAsStream("/META-INF/llama-b12855-sha256.properties")) {
                if (input == null) throw new IOException("Missing local model runtime checksums");
                properties.load(input);
                var pins = new java.util.HashMap<String, String>();
                for (String name : properties.stringPropertyNames()) pins.put(name, properties.getProperty(name));
                return Map.copyOf(pins);
            } catch (IOException failure) {
                System.getLogger(LocalModelInstaller.class.getName()).log(System.Logger.Level.WARNING,
                        "Could not read local model runtime checksums");
                return Map.of();
            }
        }
    }

    public static Map<String, String> runtimeChecksums() { return RuntimePins.SHA256; }

    public static boolean available(LocalModelProfile profile) {
        if (!supported()) return false;
        Installation.FILES.requestRefresh();
        return Installation.FILES.phase(profile) == Phase.READY;
    }

    public static Snapshot snapshot(LocalModelProfile selected) {
        return supported() ? Installation.FILES.snapshot(selected) : new Snapshot(selected, Phase.UNSUPPORTED, 0, selected.bytes);
    }

    public static LocalModelProfile activeProfile() { return Installation.FILES.active(); }

    /** Explicit asynchronous recheck, including a fresh hash even if the status cache still looks current. */
    public static void install(LocalModelProfile selected) {
        if (supported()) Installation.FILES.install(selected);
    }

    public static void pause() { Installation.FILES.pause(); }

    private static boolean supported() {
        String arch = System.getProperty("os.arch", "");
        return directory() != null && (arch.equalsIgnoreCase("amd64") || arch.equalsIgnoreCase("x86_64"));
    }

    private static Artifact modelArtifact(LocalModelProfile profile) {
        return new Artifact(profile.bytes, modelChecksum(profile));
    }

    public static String modelChecksum(LocalModelProfile profile) {
        return switch (profile) {
            case QWEN3_8B -> "d98cdcbd03e17ce47681435b5150e34c1417f50b5c0019dd560e4882c5745785";
            case QWEN35_9B -> "03b74727a860a56338e042c4420bb3f04b2fec5734175f4cb9fa853daf52b7e8";
        };
    }
}
