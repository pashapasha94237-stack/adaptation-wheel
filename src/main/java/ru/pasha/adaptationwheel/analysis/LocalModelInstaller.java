package ru.pasha.adaptationwheel.analysis;

import ru.pasha.adaptationwheel.core.LocalModelProfile;

import javax.net.ssl.SSLHandshakeException;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipFile;

/** Installs a pinned Windows runtime and model after an explicit local menu action. */
public final class LocalModelInstaller {
    public enum Phase { IDLE, PREPARING, RUNTIME, MODEL, VERIFYING, READY, PAUSED, FAILED, TLS_ERROR, NO_SPACE, BUSY, UNSUPPORTED }

    public record Snapshot(LocalModelProfile profile, Phase phase, long bytes, long total) {
        public boolean running() {
            return phase == Phase.PREPARING || phase == Phase.RUNTIME || phase == Phase.MODEL || phase == Phase.VERIFYING;
        }
    }

    private record Artifact(URI url, long bytes, String sha256) {
        private Artifact(String url, long bytes, String sha256) { this(URI.create(url), bytes, sha256); }
    }

    private static final String VERSION = "b12855";
    private static final String MANAGED_RUNTIME = "runtime-" + VERSION;
    private static final long RUNTIME_SPACE = 192L * 1024 * 1024;
    private static final int BUFFER_SIZE = 256 * 1024;
    private static final Artifact RUNTIME = new Artifact(
            "https://github.com/ggml-org/llama.cpp/releases/download/" + VERSION + "/llama-" + VERSION + "-bin-win-vulkan-x64.zip",
            39_403_968L, "914ede435f4d4ef96879e72812df13cd2d92398a53643aea3489fde8d8d76efc");
    private static final System.Logger LOG = System.getLogger(LocalModelInstaller.class.getName());

    private static final class Installation {
        private static final Path DIRECTORY = findDirectory();
        private static volatile EnumSet<LocalModelProfile> available = inspect();
    }

    private static volatile Snapshot job;
    private static Thread installerThread;

    private LocalModelInstaller() {}

    private static Path findDirectory() {
        String appData = System.getenv("LOCALAPPDATA");
        return appData != null && !appData.isBlank() && System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
                ? Path.of(appData, "AdaptationWheel", "local-model") : null;
    }

    public static Path directory() { return Installation.DIRECTORY; }

    public static Path runtime() {
        Path root = directory();
        if (root == null) return null;
        Path managed = root.resolve(MANAGED_RUNTIME);
        if (hasManagedRuntime(managed)) return managed;
        Path manual = root.resolve("runtime");
        return Files.isRegularFile(manual.resolve("llama-server.exe")) ? manual : null;
    }

    private static boolean hasManagedRuntime(Path dir) {
        return Files.isRegularFile(dir.resolve("llama-server.exe")) && Files.isRegularFile(dir.resolve("llama-server-impl.dll"))
                && Files.isRegularFile(dir.resolve("llama.dll")) && Files.isRegularFile(dir.resolve("ggml-vulkan.dll"));
    }

    private static EnumSet<LocalModelProfile> inspect() {
        var profiles = EnumSet.noneOf(LocalModelProfile.class);
        if (runtime() == null) return profiles;
        for (LocalModelProfile profile : LocalModelProfile.values()) {
            if (size(directory().resolve(profile.fileName)) == profile.bytes) profiles.add(profile);
        }
        return profiles;
    }

    public static boolean available(LocalModelProfile profile) { return Installation.available.contains(profile); }

    public static Snapshot snapshot(LocalModelProfile selected) {
        if (!supported()) return new Snapshot(selected, Phase.UNSUPPORTED, 0, selected.bytes);
        Snapshot current = job;
        if (current != null && (current.running() || current.profile() == selected)) return current;
        return new Snapshot(selected, available(selected) ? Phase.READY : Phase.IDLE, 0, selected.bytes);
    }

    public static synchronized void install(LocalModelProfile selected) {
        if (!supported() || available(selected) || job != null && job.running()) return;
        phase(selected, Phase.PREPARING, 0, selected.bytes);
        installerThread = new Thread(() -> runInstall(selected), "Adaptation-local-model-install");
        installerThread.setDaemon(true);
        installerThread.start();
    }

    public static synchronized void pause() {
        if (installerThread != null && job != null && job.running()) installerThread.interrupt();
    }

    private static boolean supported() {
        String arch = System.getProperty("os.arch", "");
        return directory() != null && (arch.equalsIgnoreCase("amd64") || arch.equalsIgnoreCase("x86_64"));
    }

    private static void runInstall(LocalModelProfile selected) {
        Path root = directory();
        try {
            checkPaused();
            Files.createDirectories(root);
            try (var lockFile = FileChannel.open(root.resolve(".install.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var lock = lockFile.tryLock()) {
                if (lock == null) {
                    phase(selected, Phase.BUSY, 0, selected.bytes);
                    return;
                }
                Path model = root.resolve(selected.fileName);
                Path partialModel = root.resolve(selected.fileName + ".part");
                boolean needsModel = size(model) != selected.bytes;
                boolean needsRuntime = runtime() == null;
                long remaining = needsModel ? selected.bytes - offset(partialModel, selected.bytes) : 0;
                if (needsRuntime) remaining += RUNTIME_SPACE;
                if (Files.getFileStore(root).getUsableSpace() < remaining) {
                    phase(selected, Phase.NO_SPACE, 0, selected.bytes);
                    return;
                }
                if (needsRuntime) installRuntime(root, selected);
                if (needsModel) {
                    download(selected, Phase.MODEL, modelArtifact(selected), partialModel);
                    checkPaused();
                    move(partialModel, model);
                }
                Installation.available = inspect();
                if (!available(selected)) throw new IOException("Local model installation is incomplete");
                phase(selected, Phase.READY, selected.bytes, selected.bytes);
            }
        } catch (IOException | RuntimeException error) {
            Installation.available = inspect();
            if (Thread.currentThread().isInterrupted()) {
                phase(selected, Phase.PAUSED, offset(root.resolve(selected.fileName + ".part"), selected.bytes), selected.bytes);
            } else {
                LOG.log(System.Logger.Level.WARNING, "Local model installation stopped", error);
                phase(selected, error instanceof SSLHandshakeException ? Phase.TLS_ERROR : Phase.FAILED, 0, selected.bytes);
            }
        } finally {
            synchronized (LocalModelInstaller.class) {
                if (installerThread == Thread.currentThread()) installerThread = null;
            }
        }
    }

    private static Artifact modelArtifact(LocalModelProfile profile) {
        return switch (profile) {
            case QWEN3_8B -> new Artifact(
                    "https://huggingface.co/Qwen/Qwen3-8B-GGUF/resolve/7c41481f57cb95916b40956ab2f0b139b296d974/" + profile.fileName,
                    profile.bytes, "d98cdcbd03e17ce47681435b5150e34c1417f50b5c0019dd560e4882c5745785");
            case QWEN35_9B -> new Artifact(
                    "https://huggingface.co/unsloth/Qwen3.5-9B-GGUF/resolve/3885219b6810b007914f3a7950a8d1b469d598a5/" + profile.fileName,
                    profile.bytes, "03b74727a860a56338e042c4420bb3f04b2fec5734175f4cb9fa853daf52b7e8");
        };
    }

    public static String modelChecksum(LocalModelProfile profile) { return modelArtifact(profile).sha256(); }

    private static void installRuntime(Path root, LocalModelProfile selected) throws IOException {
        Path archive = root.resolve(MANAGED_RUNTIME + ".zip.part");
        download(selected, Phase.RUNTIME, RUNTIME, archive);
        Path stage = Files.createTempDirectory(root, MANAGED_RUNTIME + ".staging-");
        try {
            unpackRuntime(archive, stage);
            checkPaused();
            if (!hasManagedRuntime(stage)) throw new IOException("The runtime archive has no usable llama-server");
            Path target = root.resolve(MANAGED_RUNTIME);
            if (Files.exists(target)) move(target, root.resolve(MANAGED_RUNTIME + ".incomplete-" + UUID.randomUUID()));
            move(stage, target);
            Files.deleteIfExists(archive);
        } finally {
            if (Files.exists(stage)) {
                try (var paths = Files.walk(stage)) {
                    for (Path own : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(own);
                }
            }
        }
    }

    private static void unpackRuntime(Path archive, Path stage) throws IOException {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            long total = 0;
            var files = zip.entries();
            while (files.hasMoreElements()) {
                checkPaused();
                var entry = files.nextElement();
                // This release contains flat files. The archive is verified before extraction.
                if (entry.isDirectory() || !entry.getName().matches("[A-Za-z0-9][A-Za-z0-9_.-]*")
                        || entry.getName().endsWith(".") || entry.getSize() < 0 || entry.getSize() > RUNTIME_SPACE - total) {
                    throw new IOException("Unexpected file in llama-server archive");
                }
                total += entry.getSize();
                try (var input = zip.getInputStream(entry)) { Files.copy(input, stage.resolve(entry.getName())); }
            }
        }
    }

    private static void download(LocalModelProfile profile, Phase step, Artifact artifact, Path partial) throws IOException {
        checkPaused();
        long start = offset(partial, artifact.bytes());
        phase(profile, step, start, artifact.bytes());
        if (start != artifact.bytes()) transfer(profile, step, artifact, partial, start);
        phase(profile, Phase.VERIFYING, artifact.bytes(), artifact.bytes());
        if (!sha256(partial).equals(artifact.sha256())) {
            Files.deleteIfExists(partial);
            throw new IOException("Downloaded component SHA-256 does not match the pinned release");
        }
    }

    private static void transfer(LocalModelProfile profile, Phase step, Artifact artifact, Path partial, long start) throws IOException {
        HttpURLConnection connection = connect(artifact.url(), start);
        try {
            int status = connection.getResponseCode();
            long received = status == HttpURLConnection.HTTP_OK ? 0 : start;
            String range = "bytes " + start + "-" + (artifact.bytes() - 1) + "/" + artifact.bytes();
            if (status != HttpURLConnection.HTTP_OK && (status != HttpURLConnection.HTTP_PARTIAL
                    || !range.equals(connection.getHeaderField("Content-Range")))) {
                throw new IOException("Unexpected download response, HTTP " + status);
            }
            long length = connection.getContentLengthLong();
            if (length >= 0 && length != artifact.bytes() - received) throw new IOException("Unexpected component size");
            var openMode = received == 0 ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND;
            phase(profile, step, received, artifact.bytes());
            byte[] buffer = new byte[BUFFER_SIZE];
            try (var input = new BufferedInputStream(connection.getInputStream());
                 var output = Files.newOutputStream(partial, StandardOpenOption.CREATE, StandardOpenOption.WRITE, openMode)) {
                while (received < artifact.bytes()) {
                    checkPaused();
                    int count = input.read(buffer, 0, (int) Math.min(buffer.length, artifact.bytes() - received));
                    checkPaused();
                    if (count < 0) throw new IOException("Download ended early");
                    output.write(buffer, 0, count);
                    received += count;
                    phase(profile, step, received, artifact.bytes());
                }
            }
        } finally { connection.disconnect(); }
    }

    private static HttpURLConnection connect(URI initial, long start) throws IOException {
        URI url = initial;
        for (int hop = 0; hop < 6; hop++) {
            checkPaused();
            if (!"https".equalsIgnoreCase(url.getScheme())) throw new IOException("Download URL must use HTTPS");
            var connection = (HttpURLConnection) url.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20_000);
            connection.setReadTimeout(30_000);
            connection.setRequestProperty("User-Agent", "AdaptationWheel-LocalModel/1");
            if (start > 0) connection.setRequestProperty("Range", "bytes=" + start + "-");
            try {
                int status = connection.getResponseCode();
                if (status < 300 || status >= 400) return connection;
                String location = connection.getHeaderField("Location");
                if (location == null) throw new IOException("Download redirect has no destination");
                url = url.resolve(location);
            } catch (IOException | RuntimeException error) {
                connection.disconnect();
                throw error;
            }
            connection.disconnect();
        }
        throw new IOException("Too many download redirects");
    }

    private static long size(Path path) {
        try { return Files.isRegularFile(path) ? Files.size(path) : -1; }
        catch (IOException ignored) { return -1; }
    }

    private static long offset(Path path, long total) {
        long size = size(path);
        return size > 0 && size <= total ? size : 0;
    }

    private static String sha256(Path path) throws IOException {
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        try (var input = new DigestInputStream(Files.newInputStream(path), sha)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            while (input.read(buffer) != -1) checkPaused();
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    private static void move(Path source, Path target) throws IOException {
        try { Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException unsupported) { Files.move(source, target, StandardCopyOption.REPLACE_EXISTING); }
    }

    private static void phase(LocalModelProfile profile, Phase phase, long bytes, long total) {
        job = new Snapshot(profile, phase, bytes, total);
    }

    private static void checkPaused() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Local model installation paused");
    }
}
