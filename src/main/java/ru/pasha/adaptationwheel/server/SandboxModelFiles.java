package ru.pasha.adaptationwheel.server;

import ru.pasha.adaptationwheel.analysis.LocalModelFiles;
import ru.pasha.adaptationwheel.analysis.LocalModelInstaller;
import ru.pasha.adaptationwheel.core.LocalModelProfile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/** The original installation is the only source of executable files. Never trust a previous sandbox copy. */
record SandboxModelFiles(Path runtime, Path model, LocalModelProfile profile, List<Path> binaries) {
    static SandboxModelFiles prepare(Path root, Path runtime, Path model, LocalModelProfile profile) throws IOException {
        if (!root.isAbsolute() || !root.equals(root.normalize()) || !root.equals(runtime.getParent())
                || !root.resolve(profile.fileName).equals(model)) {
            throw new IOException("Unexpected model file location");
        }
        var binaries = LocalModelInstaller.runtimeFiles(runtime);
        if (LocalModelFiles.size(model) != profile.bytes) throw new IOException("Incomplete local model");
        return new SandboxModelFiles(runtime, model, profile, binaries);
    }

    Path executable() { return runtime.resolve("llama-server.exe"); }

    void checkDirectory() throws IOException {
        if (!binaries.equals(LocalModelInstaller.runtimeFiles(runtime))) {
            throw new IOException("Local runtime changed during startup");
        }
    }

    /** Called with Windows handles denying write and delete sharing until the child exits. */
    void verifyLocked() throws IOException {
        checkDirectory();
        var pins = LocalModelInstaller.runtimeChecksums();
        for (Path binary : binaries) {
            String name = binary.getFileName().toString().toLowerCase(Locale.ROOT);
            if (!LocalModelFiles.matches(binary, pins.get(name))) throw new IOException("Invalid llama.cpp binary");
        }
        if (LocalModelFiles.size(model) != profile.bytes || !LocalModelFiles.matches(model, LocalModelInstaller.modelChecksum(profile))) {
            throw new IOException("Invalid local model");
        }
    }
}
