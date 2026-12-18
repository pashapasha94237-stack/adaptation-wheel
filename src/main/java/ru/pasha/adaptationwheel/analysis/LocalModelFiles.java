package ru.pasha.adaptationwheel.analysis;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.ConcurrentHashMap;

/** Read-only checks. Only passive status polling may reuse a previous hash. */
public final class LocalModelFiles {
    private static final long MAX_CHECK_AGE = Duration.ofHours(1).toNanos();
    private static final ConcurrentHashMap<Path, Check> CHECKS = new ConcurrentHashMap<>();

    private record Stamp(long size, FileTime modified, FileTime created, Object key) {}
    private record Check(Stamp stamp, String hash, long checkedAt) {}

    private LocalModelFiles() {}

    public static void requireDirectory(Path path) throws IOException {
        var attrs = attributes(path);
        if (!attrs.isDirectory() || !path.equals(path.toRealPath())) {
            throw new IOException("Unexpected local model directory");
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        checkInterrupted();
        var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attrs.isSymbolicLink() || attrs.isOther()) throw new IOException("Redirected local model path");
        return attrs;
    }

    public static long size(Path path) throws IOException { return stamp(path).size(); }

    public static boolean matches(Path file, String pin) throws IOException {
        return matches(file, pin, false);
    }

    static boolean matches(Path file, String pin, boolean polling) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        Stamp before = stamp(path);
        Check cached = polling ? CHECKS.get(path) : null;
        if (cached != null && cached.stamp().equals(before) && System.nanoTime() - cached.checkedAt() < MAX_CHECK_AGE) {
            return cached.hash().equals(pin);
        }
        MessageDigest sha = digest();
        try (var input = new DigestInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS), sha)) {
            byte[] buffer = new byte[256 * 1024];
            while (input.read(buffer) != -1) checkInterrupted();
        }
        if (!before.equals(stamp(path))) throw new IOException("Local model file changed during verification");
        var result = new Check(before, HexFormat.of().formatHex(sha.digest()), System.nanoTime());
        CHECKS.put(path, result);
        return result.hash().equals(pin);
    }

    private static Stamp stamp(Path path) throws IOException {
        var attrs = attributes(path);
        if (!attrs.isRegularFile()) throw new IOException("Not a regular local model file");
        return new Stamp(attrs.size(), attrs.lastModifiedTime(), attrs.creationTime(), attrs.fileKey());
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    public static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Local model operation interrupted");
    }
}
