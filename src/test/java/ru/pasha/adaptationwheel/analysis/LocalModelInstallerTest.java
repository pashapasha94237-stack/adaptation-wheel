package ru.pasha.adaptationwheel.analysis;

import ru.pasha.adaptationwheel.analysis.LocalModelInstaller.Consent;
import ru.pasha.adaptationwheel.analysis.LocalModelInstaller.Phase;
import ru.pasha.adaptationwheel.analysis.LocalModelInstaller.Readiness;
import ru.pasha.adaptationwheel.analysis.LocalModelInstaller.Snapshot;
import ru.pasha.adaptationwheel.core.LocalModelProfile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

public final class LocalModelInstallerTest {
    private static final LocalModelProfile FIRST = LocalModelProfile.QWEN3_8B;
    private static final LocalModelProfile SECOND = LocalModelProfile.QWEN35_9B;
    private static final String SERVER = "llama-server.exe";
    private static final Map<String, String> PINS = Map.of(SERVER, pin("runtime"), "ggml-vulkan.dll", pin("vulkan"), "llama-cli.exe", pin("tool"));
    private static final List<String> REQUIRED = List.of(SERVER);

    private LocalModelInstallerTest() {}

    public static void main(String[] args) { run(); }

    public static void run() {
        try {
            Path root = Files.createTempDirectory("wheel-model-test-").toRealPath();
            try {
                missingFiles(root.resolve("absent"));
                installedFiles(root);
                cancellation(root);
            } finally {
                try (var files = Files.walk(root)) {
                    for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
                }
            }
        } catch (Exception failure) {
            throw new AssertionError("Local model regression failed", failure);
        }
        System.out.println("LocalModelInstallerTest: read-only verification, consent, both profiles, legacy paths, contamination and cancellation passed.");
    }

    private static LocalModelInstaller.Artifact artifact(LocalModelProfile profile) {
        return new LocalModelInstaller.Artifact(5, pin(profile == FIRST ? "first" : "other"));
    }

    private static Readiness files(Path root) {
        return new Readiness(root, LocalModelInstallerTest::artifact, () -> PINS, REQUIRED);
    }

    private static void missingFiles(Path root) throws Exception {
        Readiness files = files(root);
        check(new Snapshot(FIRST, files.phase(FIRST), 0, FIRST.bytes).consent() == Consent.WAIT, "Cold status waits");
        files.requestRefresh();
        await(() -> files.phase(FIRST) != Phase.CHECKING);
        check(files.snapshot(FIRST).consent() == Consent.ASK && files.active() == null, "Declining starts no manual job");
        verify(files, FIRST, Phase.IDLE);
        check(!Files.exists(root), "Verification must not create even the installation directory");
    }

    private static void installedFiles(Path root) throws Exception {
        var old = Files.createDirectory(root.resolve("runtime-b12855"));
        var model = Files.writeString(root.resolve(FIRST.fileName), "first");
        var second = Files.writeString(root.resolve(SECOND.fileName), "other");
        Files.writeString(old.resolve(SERVER), "runtime");
        Files.writeString(old.resolve("llama-cli.exe"), "tool");
        Files.writeString(old.resolve("LICENSE-LLVM-OpenMP"), "license");
        var files = files(root);
        files.requestRefresh();
        await(() -> files.phase(SECOND) != Phase.CHECKING);
        check(files.phase(FIRST) == Phase.READY && files.phase(SECOND) == Phase.READY && old.equals(files.runtime()),
                "Both preinstalled GGUF profiles share the verified b12855 runtime");
        check(files.snapshot(FIRST).consent() == Consent.ASK, "Preinstalled files do not authorize a launch");
        check(!LocalModelInstaller.modelChecksum(FIRST).equals(LocalModelInstaller.modelChecksum(SECOND)), "Independent GGUF pins");

        var manual = Files.createDirectory(root.resolve("runtime"));
        var executable = Files.writeString(manual.resolve(SERVER), "runtime");
        var optional = Files.writeString(manual.resolve("ggml-vulkan.dll"), "vulkan");
        verify(files, SECOND, Phase.READY);
        check(manual.equals(files.runtime()), "Prefer the new manual directory");
        Files.writeString(optional, "broken");
        verify(files, FIRST, Phase.READY);
        check(old.equals(files.runtime()), "A corrupt optional DLL disqualifies its entire runtime");
        Files.delete(old.resolve(SERVER));
        verify(files, FIRST, Phase.REPAIR);
        check(files.phase(SECOND) != Phase.READY && files.runtime() == null, "Invalid runtime revokes readiness for both models");
        Files.writeString(optional, "vulkan");
        verify(files, FIRST, Phase.READY);

        // A preserved size and timestamp must never make an explicit check trust a cached hash.
        var stamp = Files.getLastModifiedTime(executable);
        Files.writeString(executable, "changed");
        Files.setLastModifiedTime(executable, stamp);
        verify(files, FIRST, Phase.REPAIR);
        check(Files.readString(executable).equals("changed"), "The verifier must not replace the executable");
        Files.writeString(executable, "runtime");
        verify(files, FIRST, Phase.READY);
        var alias = Files.createLink(root.resolve("alias"), model);
        stamp = Files.getLastModifiedTime(model);
        Files.writeString(alias, "wrong");
        Files.setLastModifiedTime(alias, stamp);
        verify(files, FIRST, Phase.REPAIR);
        check(Files.isSameFile(alias, model) && Files.readString(model).equals("wrong"), "A failed check leaves links alone");
        Files.delete(alias);
        Files.writeString(model, "first");
        verify(files, FIRST, Phase.READY);
        Files.writeString(second, "first");
        verify(files, SECOND, Phase.REPAIR);
        check(files.phase(FIRST) == Phase.READY, "Do not exchange models with different pins");

        for (String name : List.of("ggml-cpu-other.dll", "license-extra.dll", "VULKAN-1.DLL", "unknown.exe",
                "llama-server.exe.local", "llama-server.exe.manifest", "driver.json")) {
            Path extra = Files.writeString(manual.resolve(name), "untrusted");
            verify(files, FIRST, Phase.REPAIR);
            check(Files.readString(extra).equals("untrusted"), "Unexpected files must never be fixed or deleted");
            Files.delete(extra);
        }
        Path subdir = Files.createDirectory(manual.resolve("nested"));
        verify(files, FIRST, Phase.REPAIR);
        Files.delete(subdir);
        Files.writeString(manual.resolve("LICENSE.txt"), "license");
        verify(files, FIRST, Phase.READY);
        Files.delete(executable);
        Path stale = Files.createDirectory(root.resolve("sandbox-runtime-b12855"));
        Files.writeString(stale.resolve(SERVER), "runtime");
        Files.writeString(Files.createDirectory(root.resolve("runtime-b12345")).resolve(SERVER), "runtime");
        Path partial = Files.writeString(root.resolve(FIRST.fileName + ".part"), "first");
        verify(files, FIRST, Phase.REPAIR);
        check(files.runtime() == null && Files.readString(partial).equals("first"), "Never reuse a sandbox copy, wrong version or partial");
        Files.writeString(executable, "runtime");
        Files.delete(model);
        verify(files, FIRST, Phase.IDLE);
        check(!Files.exists(model) && Files.exists(partial), "No partial promotion");
        Files.writeString(model, "first");
    }

    private static void cancellation(Path root) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var task = new AtomicReference<Thread>();
        var files = new Readiness(root, LocalModelInstallerTest::artifact, () -> {
            if (task.compareAndSet(null, Thread.currentThread())) {
                entered.countDown();
                // Simulate a filesystem read that returns successfully after cancellation.
                try { release.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException ignored) { /* deliberately consume the interruption */ }
            }
            return PINS;
        }, REQUIRED);
        files.install(FIRST);
        try {
            check(entered.await(5, TimeUnit.SECONDS) && task.get() != Thread.currentThread(), "Manual check must run asynchronously");
            check(files.snapshot(FIRST).running() && files.snapshot(FIRST).consent() == Consent.WAIT, "Await a running verification");
            files.install(SECOND);
            check(files.active() == FIRST, "Only one manual check can run");
            files.pause();
        } finally { release.countDown(); }
        task.get().join(5000);
        check(!task.get().isAlive() && files.active() == null && files.phase(FIRST) == Phase.PAUSED, "A stale result cannot undo pause");
        files.requestRefresh();
        await(() -> files.phase(SECOND) != Phase.CHECKING);
        check(files.phase(FIRST) == Phase.PAUSED && files.snapshot(FIRST).consent() == Consent.ASK, "Polling must not resume a cancelled check");
        verify(files, FIRST, Phase.READY);
    }

    private static void verify(Readiness files, LocalModelProfile profile, Phase expected) throws Exception {
        files.install(profile);
        await(() -> files.active() == null);
        check(files.phase(profile) == expected, "Expected " + expected + " but got " + files.phase(profile));
    }

    private static void await(BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!done.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(5);
        check(done.getAsBoolean(), "Timed out waiting for background verification");
    }

    private static String pin(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
