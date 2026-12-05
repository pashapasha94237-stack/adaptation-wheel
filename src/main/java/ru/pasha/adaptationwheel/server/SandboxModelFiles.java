package ru.pasha.adaptationwheel.server;

import ru.pasha.adaptationwheel.analysis.LocalModelInstaller;
import ru.pasha.adaptationwheel.core.LocalModelProfile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/** Supplies private, verified files when a former installation used shared filesystem links. */
record SandboxModelFiles(Path runtime, Path model) {
    private static final String PINS = "/META-INF/llama-b12855-sha256.properties";

    static SandboxModelFiles prepare(Path root, Path runtime, Path model, LocalModelProfile profile) throws IOException {
        root = root.toRealPath();
        Path sourceRuntime = directChild(root, runtime);
        Path sourceModel = directChild(root, model);
        Path managed = Files.createDirectories(root.resolve("sandbox-runtime-b12855"));
        Path privateRuntime = directChild(root, managed);
        var pins = new Properties();
        try (var input = SandboxModelFiles.class.getResourceAsStream(PINS)) {
            if (input == null) throw new IOException("Missing sandbox runtime checksums");
            pins.load(input);
        }
        for (String required : List.of("llama-server.exe", "llama-server-impl.dll", "llama.dll", "ggml.dll", "ggml-base.dll", "ggml-vulkan.dll")) {
            if (!Files.isRegularFile(sourceRuntime.resolve(required), LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("An essential llama.cpp file is missing: " + required);
            }
        }
        try (var entries = Files.list(sourceRuntime)) {
            for (Path entry : entries.toList()) {
                String name = entry.getFileName().toString().toLowerCase(Locale.ROOT);
                String pin = pins.getProperty(name);
                if (pin != null) verifyCopy(directChild(sourceRuntime, entry), privateRuntime.resolve(name), pin);
            }
        }
        try (var entries = Files.list(privateRuntime)) {
            for (Path entry : entries.toList()) {
                String name = entry.getFileName().toString().toLowerCase(Locale.ROOT);
                if ((name.endsWith(".dll") || name.endsWith(".exe")) && pins.getProperty(name) == null) {
                    throw new IOException("Unexpected executable in the managed sandbox runtime");
                }
            }
        }
        Path privateModel = sourceModel;
        if (WindowsModelSandbox.hasExtraLinks(sourceModel)) {
            // A DACL belongs to the underlying NTFS object. Never grant a shared model's other aliases.
            privateModel = root.resolve("sandbox-" + profile.fileName);
            verifyCopy(sourceModel, privateModel, LocalModelInstaller.modelChecksum(profile));
        }
        return new SandboxModelFiles(privateRuntime, privateModel);
    }

    private static Path directChild(Path parent, Path input) throws IOException {
        Path resolved = input.toRealPath();
        if (!parent.equals(resolved.getParent()) || Files.isSymbolicLink(input)) throw new IOException("A sandbox asset was redirected");
        return resolved;
    }

    private static void verifyCopy(Path source, Path target, String pin) throws IOException {
        if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && !WindowsModelSandbox.hasExtraLinks(target)
                && checksum(target).equals(pin)) return;
        Path stage = Files.createTempFile(target.getParent(), "sandbox-stage-", ".tmp");
        try {
            MessageDigest digest = digest();
            try (var in = new DigestInputStream(Files.newInputStream(source), digest); var out = Files.newOutputStream(stage)) {
                in.transferTo(out);
            }
            if (!HexFormat.of().formatHex(digest.digest()).equals(pin)) {
                throw new IOException("Sandbox asset does not match the pinned distribution: " + source.getFileName());
            }
            Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(stage); }
    }

    private static String checksum(Path file) throws IOException {
        MessageDigest digest = digest();
        try (var in = new DigestInputStream(Files.newInputStream(file), digest)) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }
}
