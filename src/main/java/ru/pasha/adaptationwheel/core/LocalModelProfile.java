package ru.pasha.adaptationwheel.core;

/** The verified GGUF builds understood by the managed local runtime. */
public enum LocalModelProfile {
    QWEN3_8B("Qwen3 8B", "wheel-qwen3-8b", "Qwen3-8B-Q4_K_M.gguf", 5_027_783_488L),
    QWEN35_9B("Qwen3.5 9B", "wheel-qwen35-9b", "Qwen3.5-9B-Q4_K_M.gguf", 5_680_522_464L);

    public final String label, alias, fileName;
    public final long bytes;

    LocalModelProfile(String label, String alias, String fileName, long bytes) {
        this.label = label;
        this.alias = alias;
        this.fileName = fileName;
        this.bytes = bytes;
    }
}
