package ru.pasha.adaptationwheel.server;

import com.mojang.logging.LogUtils;
import ru.pasha.adaptationwheel.analysis.LocalModelFiles;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Advapi32;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef.DWORD;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinNT.HANDLEByReference;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.LongByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Starts the verified Windows model with a zero-capability AppContainer token. */
final class WindowsModelSandbox implements AutoCloseable {
    private static final String PROFILE = "AdaptWheel.Qwen";
    private static final int PROFILE_EXISTS = 0x800700B7;
    private static final int FILE_GENERIC_READ = 0x00120089;
    private static final int FILE_GENERIC_EXECUTE = 0x001200A0;
    private static final int DACL_SECURITY_INFORMATION = 4;
    private static final int FILE_OBJECT = 1;
    private static final int FILE_READ_ATTRIBUTES = 0x80;
    private static final int READ_CONTROL_AND_WRITE_DAC = 0x00060000;
    private static final int OPEN_EXISTING = 3;
    private static final int SHARE_READ = 1;
    private static final int SHARE_READ_WRITE = 3;
    private static final int OPEN_REPARSE_POINT_AND_DIRECTORY = 0x02200000;
    private static final int TOKEN_QUERY = 8;
    private static final int TOKEN_IS_APP_CONTAINER = 29;
    private static final int TOKEN_CAPABILITIES = 30;
    private static final int TOKEN_APP_CONTAINER_SID = 31;
    private static final int CREATE_FLAGS = 0x08000000 | 0x00080000 | 0x00000400 | 0x00000004;
    private static final long SECURITY_CAPABILITIES = 0x20009L;
    private static final long HANDLE_LIST = 0x20002L;
    private static final int JOB_EXTENDED_LIMIT_INFORMATION = 9;
    private static final int JOB_KILL_ON_CLOSE = 0x00002000;
    private static final int JOB_ACTIVE_PROCESS_LIMIT = 0x00000008;

    private final Path work;
    private final Path socket;
    private final SandboxModelFiles files;
    private final List<HANDLE> held;
    private HANDLE workHandle;
    private HANDLE process;
    private HANDLE job;
    private long pid;
    private boolean closed;

    private WindowsModelSandbox(Path work, SandboxModelFiles files, List<HANDLE> held) {
        this.work = work;
        this.socket = work.resolve("qwen.sock");
        this.files = files;
        this.held = held;
    }

    Path work() { return work; }
    Path socket() { return socket; }
    synchronized long pid() { return pid; }
    synchronized boolean isAlive() {
        return process != null && Kernel32.INSTANCE.WaitForSingleObject(process, 0) == 258;
    }

    @FunctionalInterface
    interface LaunchCheck { void check() throws IOException; }

    static WindowsModelSandbox prepare(SandboxModelFiles files, LaunchCheck allowed) throws IOException {
        allowed.check();
        if (Native.POINTER_SIZE != 8) throw new IOException("The local model requires 64-bit Windows");
        List<HANDLE> held = new ArrayList<>();
        boolean transferred = false;
        try {
            // Pin paths before hashing. Never give the AppContainer access to an alias of someone else's file.
            hold(held, files.runtime().getParent(), FILE_READ_ATTRIBUTES);
            int access = READ_CONTROL_AND_WRITE_DAC | FILE_READ_ATTRIBUTES;
            HANDLE directory = hold(held, files.runtime(), access);
            List<HANDLE> binaries = new ArrayList<>();
            for (Path binary : files.binaries()) {
                // Check the whole distribution, but never grant execution of the other command line tools.
                boolean needed = binary.equals(files.executable())
                        || binary.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".dll");
                HANDLE locked = hold(held, binary, needed ? access | FILE_GENERIC_READ : FILE_GENERIC_READ);
                if (needed) binaries.add(locked);
            }
            HANDLE weights = hold(held, files.model(), access | FILE_GENERIC_READ);
            files.verifyLocked();
            allowed.check();

            Pointer sid = profileSid(true);
            try {
                grant(directory, sid, FILE_GENERIC_READ | FILE_GENERIC_EXECUTE);
                for (HANDLE binary : binaries) grant(binary, sid, FILE_GENERIC_READ | FILE_GENERIC_EXECUTE);
                grant(weights, sid, FILE_GENERIC_READ);

                Path folder = profileFolder(sid);
                Files.createDirectories(folder);
                LocalModelFiles.requireDirectory(folder);
                // No inherited environment, writable cache or working directory from an earlier process.
                Path work = folder.resolve("aw-" + UUID.randomUUID().toString().substring(0, 8));
                var sandbox = new WindowsModelSandbox(work, files, held);
                if (sandbox.socket.toString().getBytes(StandardCharsets.UTF_8).length >= 108)
                    throw new IOException("The AppContainer socket path is too long");
                Files.createDirectory(work);
                sandbox.workHandle = openOrdinaryPath(work, FILE_READ_ATTRIBUTES, SHARE_READ_WRITE);
                transferred = true;
                return sandbox;
            } finally { Api.SECURITY.FreeSid(sid); }
        } finally {
            if (!transferred) held.forEach(WindowsModelSandbox::closeHandle);
        }
    }

    private static HANDLE hold(List<HANDLE> held, Path path, int rights) throws IOException {
        LocalModelFiles.checkInterrupted();
        HANDLE handle = openOrdinaryPath(path, rights, SHARE_READ);
        held.add(handle);
        if (hasExtraLinks(handle)) throw new IOException("A shared NTFS file cannot be used by the model");
        return handle;
    }

    private void checkLaunch(ProcessBuilder builder, Path key, LaunchCheck allowed) throws IOException {
        allowed.check();
        files.checkDirectory();
        if (!files.executable().toString().equals(builder.command().get(0)) || !work.equals(key.getParent())) {
            throw new IOException("Unexpected sandbox command or key path");
        }
        try (var entries = Files.list(work)) {
            if (!entries.toList().equals(List.of(key))) throw new IOException("Unexpected file in model workspace");
        }
        LocalModelFiles.checkInterrupted();
    }

    synchronized void launch(ProcessBuilder builder, Path key, LaunchCheck allowed) throws IOException {
        if (closed || process != null) throw new IOException("The model sandbox is already in use");
        checkLaunch(builder, key, allowed);
        Pointer sid = profileSid(false);
        WinBase.PROCESS_INFORMATION child = new WinBase.PROCESS_INFORMATION();
        HANDLE childJob = null;
        boolean transferred = false;
        try {
            childJob = Api.PROCESS.CreateJobObjectW(null, null);
            requireHandle(childJob, "CreateJobObject");
            var limit = new JobLimits();
            limit.basic.flags = JOB_KILL_ON_CLOSE | JOB_ACTIVE_PROCESS_LIMIT;
            limit.basic.activeProcesses = 1;
            limit.write();
            require(Api.PROCESS.SetInformationJobObject(childJob, JOB_EXTENDED_LIMIT_INFORMATION, limit.getPointer(), limit.size()), "SetInformationJobObject");
            checkLaunch(builder, key, allowed);
            createChild(builder, sid, child);
            require(Api.PROCESS.AssignProcessToJobObject(childJob, child.hProcess), "AssignProcessToJobObject");
            verifyContainer(child.hProcess, sid);
            checkLaunch(builder, key, allowed);
            if (Api.PROCESS.ResumeThread(child.hThread) != 1) throw nativeFailure("ResumeThread");
            process = child.hProcess;
            job = childJob;
            pid = child.dwProcessId.longValue();
            transferred = true;
        } finally {
            closeHandle(child.hThread);
            if (!transferred) {
                if (child.hProcess != null) Kernel32.INSTANCE.TerminateProcess(child.hProcess, 1);
                closeHandle(child.hProcess);
                closeHandle(childJob);
            }
            Api.SECURITY.FreeSid(sid);
        }
    }

    private void createChild(ProcessBuilder builder, Pointer sid, WinBase.PROCESS_INFORMATION child) throws IOException {
        var attributes = new LongByReference();
        Api.PROCESS.InitializeProcThreadAttributeList(null, 2, 0, attributes);
        if (attributes.getValue() <= 0) throw nativeFailure("Size of startup attributes");
        var inheritable = new WinBase.SECURITY_ATTRIBUTES();
        inheritable.bInheritHandle = true;
        // Never pass a game log or a user-controlled output path to the model.
        HANDLE output = Kernel32.INSTANCE.CreateFile("NUL", 0x40000000, SHARE_READ_WRITE, inheritable, OPEN_EXISTING, 0x80, null);
        requireHandle(output, "Open model stdout");
        try {
            HANDLE input = Kernel32.INSTANCE.CreateFile("NUL", 0x80000000, 3, inheritable, 3, 0x80, null);
            try {
                requireHandle(input, "Open model stdin");
                try (var list = new Memory(attributes.getValue()); var handles = new Memory(2L * Native.POINTER_SIZE);
                     var environment = environment(builder.environment())) {
                    require(Api.PROCESS.InitializeProcThreadAttributeList(list, 2, 0, attributes), "InitializeProcThreadAttributeList");
                    try {
                        var capabilities = new SecurityCapabilities();
                        capabilities.appContainerSid = sid;
                        capabilities.write();
                        addAttribute(list, SECURITY_CAPABILITIES, capabilities.getPointer(), capabilities.size());
                        handles.setPointer(0, input.getPointer());
                        handles.setPointer(Native.POINTER_SIZE, output.getPointer());
                        addAttribute(list, HANDLE_LIST, handles, handles.size());

                        var startup = new Startup();
                        startup.info.cb = new DWORD(startup.size());
                        startup.info.dwFlags = 0x100;
                        startup.info.hStdInput = input;
                        startup.info.hStdOutput = output;
                        startup.info.hStdError = output;
                        startup.attributes = list;
                        List<String> command = builder.command();
                        var args = (String.join(" ", command.stream().map(WindowsModelSandbox::quote).toList()) + '\0').toCharArray();
                        require(Api.PROCESS.CreateProcessW(new WString(command.get(0)), args, null, null, true, CREATE_FLAGS,
                                environment, new WString(work.toString()), startup, child), "CreateProcessW (AppContainer)");
                        // Keep the security attribute and its SID pointer alive until CreateProcessW has consumed them.
                        java.lang.ref.Reference.reachabilityFence(capabilities);
                    } finally { Api.PROCESS.DeleteProcThreadAttributeList(list); }
                }
            } finally { closeHandle(input); }
        } finally { closeHandle(output); }
    }

    private static void verifyContainer(HANDLE process, Pointer sid) throws IOException {
        var token = new HANDLEByReference();
        require(Advapi32.INSTANCE.OpenProcessToken(process, TOKEN_QUERY, token), "Open model process token");
        try (var result = new Memory(256)) {
            readToken(token.getValue(), TOKEN_IS_APP_CONTAINER, result);
            if (result.getInt(0) != 1) throw new IOException("Windows did not apply AppContainer isolation");
            readToken(token.getValue(), TOKEN_CAPABILITIES, result);
            if (result.getInt(0) != 0) throw new IOException("Unexpected model AppContainer capabilities");
            readToken(token.getValue(), TOKEN_APP_CONTAINER_SID, result);
            if (result.getPointer(0) == null || !Api.SECURITY.EqualSid(sid, result.getPointer(0)))
                throw new IOException("Unexpected model AppContainer identity");
        } finally { closeHandle(token.getValue()); }
    }

    private static void readToken(HANDLE token, int type, Memory result) throws IOException {
        require(Api.SECURITY.GetTokenInformation(token, type, result, (int) result.size(), new IntByReference()), "Read model sandbox token");
    }

    private static Pointer profileSid(boolean create) throws IOException {
        var sid = new PointerByReference();
        int result = create ? Api.PROFILE.CreateAppContainerProfile(new WString(PROFILE), new WString("Adaptation Wheel Qwen"),
                new WString("Local model runtime"), null, 0, sid) : PROFILE_EXISTS;
        if (result == PROFILE_EXISTS) result = Api.PROFILE.DeriveAppContainerSidFromAppContainerName(new WString(PROFILE), sid);
        if (result != 0 || sid.getValue() == null) throw new IOException("Could not resolve the model AppContainer (HRESULT 0x" + Integer.toHexString(result) + ")");
        return sid.getValue();
    }

    private static Path profileFolder(Pointer sid) throws IOException {
        var name = new PointerByReference();
        require(Api.SECURITY.ConvertSidToStringSidW(sid, name), "Convert AppContainer SID");
        try {
            var location = new PointerByReference();
            int result = Api.PROFILE.GetAppContainerFolderPath(new WString(name.getValue().getWideString(0)), location);
            if (result != 0 || location.getValue() == null) throw new IOException("Could not resolve the AppContainer data directory");
            try { return Path.of(location.getValue().getWideString(0)); }
            finally { Ole32.INSTANCE.CoTaskMemFree(location.getValue()); }
        } finally { Kernel32.INSTANCE.LocalFree(name.getValue()); }
    }

    private static HANDLE openOrdinaryPath(Path path, int rights, int sharing) throws IOException {
        // Apply ACLs to the checked object handle. A junction or a rename must never widen the grant.
        HANDLE file = Kernel32.INSTANCE.CreateFile(path.toString(), rights, sharing, null, OPEN_EXISTING,
                OPEN_REPARSE_POINT_AND_DIRECTORY, null);
        requireHandle(file, "Open exact model path");
        try {
            checkOrdinaryPath(file, path);
            return file;
        } catch (IOException | RuntimeException error) {
            closeHandle(file);
            throw error;
        }
    }

    private static void checkOrdinaryPath(HANDLE file, Path path) throws IOException {
        try (var attributes = new Memory(8)) {
            require(Kernel32.INSTANCE.GetFileInformationByHandleEx(file, 9, attributes, new DWORD(8)), "Read model path attributes");
            if ((attributes.getInt(0) & 0x400) != 0) throw new IOException("Reparse point in model paths");
            char[] name = new char[4096];
            int length = Api.PROCESS.GetFinalPathNameByHandleW(file, name, name.length, 0);
            if (length <= 0 || length >= name.length) throw nativeFailure("Resolve exact model path");
            String actual = new String(name, 0, length);
            if (actual.startsWith("\\\\?\\UNC\\")) actual = "\\\\" + actual.substring(8);
            else if (actual.startsWith("\\\\?\\")) actual = actual.substring(4);
            if (!path.equals(Path.of(actual))) throw new IOException("The checked model path was redirected");
        }
    }

    private static void grant(HANDLE file, Pointer sid, int mask) throws IOException {
        var dacl = new PointerByReference();
        var descriptor = new PointerByReference();
        try {
            if (hasExtraLinks(file)) throw new IOException("A shared NTFS file cannot be granted to the model sandbox");
            requireCode(Advapi32.INSTANCE.GetSecurityInfo(file, FILE_OBJECT, DACL_SECURITY_INFORMATION,
                    null, null, dacl, null, descriptor), "Read model file ACL");
            var access = new ExplicitAccess();
            access.mask = mask;
            access.mode = 2;  // SET_ACCESS for this AppContainer SID alone.
            access.trustee.sid = sid;
            var replacement = new PointerByReference();
            requireCode(Api.SECURITY.SetEntriesInAclW(1, access, dacl.getValue(), replacement), "Prepare model file ACL");
            try {
                requireCode(Advapi32.INSTANCE.SetSecurityInfo(file, FILE_OBJECT, DACL_SECURITY_INFORMATION,
                        null, null, replacement.getValue(), null), "Apply model file ACL");
            } finally { Kernel32.INSTANCE.LocalFree(replacement.getValue()); }
        } finally {
            if (descriptor.getValue() != null) Kernel32.INSTANCE.LocalFree(descriptor.getValue());
        }
    }

    private static boolean hasExtraLinks(HANDLE file) throws IOException {
        try (var info = new Memory(24)) {
            require(Kernel32.INSTANCE.GetFileInformationByHandleEx(file, 1, info, new DWORD(24)), "Read model file link count");
            return info.getByte(21) == 0 && info.getInt(16) != 1; // FILE_STANDARD_INFO.Directory and NumberOfLinks.
        }
    }

    private static Memory environment(Map<String, String> values) {
        var rows = new ArrayList<String>();
        values.forEach((key, value) -> rows.add(key + '=' + value));
        rows.sort(String.CASE_INSENSITIVE_ORDER);
        String env = String.join("\0", rows) + "\0\0";
        byte[] utf16 = env.getBytes(StandardCharsets.UTF_16LE);
        var buffer = new Memory(utf16.length);
        buffer.write(0, utf16, 0, utf16.length);
        return buffer;
    }

    private static String quote(String value) {
        var result = new StringBuilder("\"");
        int slashes = 0;
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current == '\\') {
                slashes++;
            } else {
                result.append("\\".repeat(current == '"' ? 2 * slashes + 1 : slashes)).append(current);
                slashes = 0;
            }
        }
        return result.append("\\".repeat(2 * slashes)).append('"').toString();
    }

    private static void addAttribute(Pointer list, long kind, Pointer value, long size) throws IOException {
        require(Api.PROCESS.UpdateProcThreadAttribute(list, 0, kind, value, size, null, null), "Update startup isolation attributes");
    }

    private static void requireCode(int code, String operation) throws IOException {
        if (code != 0) throw new IOException(operation + " failed (Windows error " + code + ")");
    }

    private static IOException nativeFailure(String operation) {
        return new IOException(operation + " failed (Windows error " + Native.getLastError() + ")");
    }

    private static void require(boolean success, String operation) throws IOException {
        if (!success) throw nativeFailure(operation);
    }

    private static void requireHandle(HANDLE handle, String operation) throws IOException {
        if (handle == null || WinBase.INVALID_HANDLE_VALUE.equals(handle)) throw nativeFailure(operation);
    }

    private static void closeHandle(HANDLE handle) {
        if (handle != null && !WinBase.INVALID_HANDLE_VALUE.equals(handle)) Kernel32.INSTANCE.CloseHandle(handle);
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        closeHandle(job);  // Windows also terminates the child if the JVM exits abruptly.
        HANDLE child = process;
        process = null;
        job = null;
        if (child == null) {
            held.forEach(WindowsModelSandbox::closeHandle);
            removeWork();
            return;
        }
        var cleanup = new Thread(() -> {
            try {
                if (Kernel32.INSTANCE.WaitForSingleObject(child, 3_000) == 0) removeWork();
                else { closeHandle(workHandle); workHandle = null; }
            } finally {
                closeHandle(child);
                held.forEach(WindowsModelSandbox::closeHandle);
            }
        }, "Adaptation-model-sandbox-cleanup");
        cleanup.setDaemon(true);
        cleanup.start();
    }

    private void removeWork() {
        // The socket has a filesystem entry on Windows even after the endpoint closes.
        try {
            if (workHandle != null) {
                try { Files.deleteIfExists(socket); }
                finally { closeHandle(workHandle); workHandle = null; }
            }
            Files.deleteIfExists(work);
        } catch (IOException failure) {
            LogUtils.getLogger().debug("Could not remove local model sandbox workspace", failure);
        }
    }

    static Path systemDirectory() {
        char[] path = new char[4096];
        int length = Api.PROCESS.GetSystemDirectoryW(path, path.length);
        if (length <= 0 || length >= path.length) throw new IllegalStateException("Windows system directory unavailable");
        Path system = Path.of(new String(path, 0, length));
        if (!system.isAbsolute() || system.getParent() == null) throw new IllegalStateException("Invalid Windows system directory");
        return system;
    }

    private static final class Api {
        private static final ProcessApi PROCESS = Native.load("kernel32", ProcessApi.class);
        private static final ProfileApi PROFILE = Native.load(systemDirectory().resolve("userenv.dll").toString(), ProfileApi.class);
        private static final SecurityApi SECURITY = Native.load(systemDirectory().resolve("advapi32.dll").toString(), SecurityApi.class);
    }

    public interface ProcessApi extends StdCallLibrary {
        boolean InitializeProcThreadAttributeList(Pointer list, int count, int flags, LongByReference size);
        boolean UpdateProcThreadAttribute(Pointer list, int flags, long attribute, Pointer value, long size, Pointer previous, Pointer returned);
        void DeleteProcThreadAttributeList(Pointer list);
        HANDLE CreateJobObjectW(Pointer attributes, WString name);
        boolean SetInformationJobObject(HANDLE job, int type, Pointer data, int bytes);
        boolean AssignProcessToJobObject(HANDLE job, HANDLE process);
        int ResumeThread(HANDLE thread);
        int GetFinalPathNameByHandleW(HANDLE file, char[] name, int capacity, int flags);
        int GetSystemDirectoryW(char[] buffer, int capacity);
        boolean CreateProcessW(WString executable, char[] command, Pointer processAttributes, Pointer threadAttributes,
                               boolean inherit, int flags, Pointer environment, WString directory, Startup startup,
                               WinBase.PROCESS_INFORMATION child);
    }

    public interface ProfileApi extends StdCallLibrary {
        int CreateAppContainerProfile(WString name, WString display, WString description, Pointer capabilities, int count, PointerByReference result);
        int DeriveAppContainerSidFromAppContainerName(WString name, PointerByReference result);
        int GetAppContainerFolderPath(WString sid, PointerByReference result);
    }

    public interface SecurityApi extends StdCallLibrary {
        int SetEntriesInAclW(int count, ExplicitAccess entries, Pointer oldAcl, PointerByReference newAcl);
        boolean ConvertSidToStringSidW(Pointer sid, PointerByReference string);
        boolean EqualSid(Pointer first, Pointer second);
        boolean GetTokenInformation(HANDLE token, int type, Pointer result, int size, IntByReference needed);
        Pointer FreeSid(Pointer sid);
    }

    @Structure.FieldOrder({"info", "attributes"})
    public static class Startup extends Structure {
        public WinBase.STARTUPINFO info = new WinBase.STARTUPINFO();
        public Pointer attributes;
    }

    @Structure.FieldOrder({"appContainerSid", "capabilities", "count", "reserved"})
    public static class SecurityCapabilities extends Structure {
        public Pointer appContainerSid, capabilities;
        public int count, reserved;
    }

    @Structure.FieldOrder({"previous", "operation", "form", "type", "sid"})
    public static class Trustee extends Structure {
        public Pointer previous;
        public int operation, form, type;
        public Pointer sid;
    }

    @Structure.FieldOrder({"mask", "mode", "inheritance", "trustee"})
    public static class ExplicitAccess extends Structure {
        public int mask, mode, inheritance;
        public Trustee trustee = new Trustee();
    }

    @Structure.FieldOrder({"processTime", "jobTime", "flags", "minimumWorkingSet", "maximumWorkingSet", "activeProcesses",
            "affinity", "priority", "scheduling"})
    public static class BasicJobLimits extends Structure {
        public long processTime, jobTime;
        public int flags;
        public long minimumWorkingSet, maximumWorkingSet;
        public int activeProcesses;
        public long affinity;
        public int priority, scheduling;
    }

    @Structure.FieldOrder({"basic", "ioCounters", "processMemory", "jobMemory", "peakProcessMemory", "peakJobMemory"})
    public static class JobLimits extends Structure {
        public BasicJobLimits basic = new BasicJobLimits();
        public long[] ioCounters = new long[6];
        public long processMemory, jobMemory, peakProcessMemory, peakJobMemory;
    }
}
