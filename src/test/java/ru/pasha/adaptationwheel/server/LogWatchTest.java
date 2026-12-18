package ru.pasha.adaptationwheel.server;

public final class LogWatchTest {
    private LogWatchTest() {}

    public static void run() {
        String prefix="private marker ".repeat(20);
        String hash=LogWatch.fingerprint("logger","WARN",prefix+"one","Example");
        check(hash.matches("[0-9a-f]{64}"),"Only a SHA-256 digest should enter the repeat limiter");
        check(hash.equals(LogWatch.fingerprint("logger","WARN",prefix+"one","Example")),"Identical warnings must group");
        check(!hash.equals(LogWatch.fingerprint("logger","WARN",prefix+"two","Example")),"Suffix after 200 characters was ignored");
        check(!hash.equals(LogWatch.fingerprint("other","WARN",prefix+"one","Example")),"Distinct loggers were merged");
        check(!hash.equals(LogWatch.fingerprint("logger","ERROR",prefix+"one","Example")),"Distinct levels were merged");
        check(!hash.equals(LogWatch.fingerprint("logger","WARN",prefix+"one","Other")),"Distinct exception types were merged");
    }

    private static void check(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }
}
