package ru.pasha.adaptationwheel;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.mojang.logging.LogUtils;
import net.minecraftforge.common.ForgeConfigSpec;
import ru.pasha.adaptationwheel.analysis.NeuralTransport;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The settings editor uses the registered Forge values and their original validators. */
public final class WheelSettings {
    public static final int MAX_TEXT = 16_384;

    private WheelSettings() {}

    public enum Scope {
        APPEARANCE(WheelSkinConfig.SPEC, false),
        FPS(FpsAdaptationConfig.SPEC, false),
        MEMORY(MetaConfig.CLIENT, false),
        RULES(AdaptationConfig.SPEC, true),
        UTILITY(MetaConfig.SERVER, true),
        LEARNING(LearningConfig.SPEC, true),
        ONLINE(NeuralConfig.SPEC, false);

        public final ForgeConfigSpec spec;
        public final boolean world;
        private final Map<String, Field> fields;

        Scope(ForgeConfigSpec spec, boolean world) {
            this.spec = spec;
            this.world = world;
            Map<String, Field> all = new TreeMap<>();
            collect(spec, spec.getValues(), all);
            if (spec == FpsAdaptationConfig.SPEC) all.values().removeIf(f -> f.value() != FpsAdaptationConfig.ENABLED);
            fields = Collections.unmodifiableMap(all);
        }

        public Map<String, Field> fields() { return fields; }

        public Field field(ForgeConfigSpec.ConfigValue<?> value) {
            return fields.get(String.join(".", value.getPath()));
        }
    }

    public record Field(ForgeConfigSpec.ConfigValue<?> value, ForgeConfigSpec.ValueSpec spec) {
        public String id() { return String.join(".", value.getPath()); }
        public String current() { return format(value.get()); }
        public String fallback() { return format(value.getDefault()); }

        private static String format(Object item) {
            if (item instanceof List<?> lines) return String.join("\n", lines.stream().map(String::valueOf).toList());
            if (item instanceof Enum<?> choice) return choice.name();
            return String.valueOf(item);
        }

        public Object parse(String text) {
            Object type = value.getDefault(), parsed = text;
            try {
                if (type instanceof Boolean) {
                    if (!text.equals("true") && !text.equals("false")) return null;
                    parsed = Boolean.valueOf(text);
                } else if (type instanceof Integer) {
                    parsed = Integer.valueOf(text.trim());
                } else if (type instanceof Double) {
                    var number = Double.valueOf(text.trim().replace(',', '.'));
                    if (!Double.isFinite(number)) return null;
                    parsed = number;
                } else if (type instanceof Enum<?> choice) {
                    parsed = Arrays.stream(choice.getDeclaringClass().getEnumConstants())
                            .filter(v -> v.name().equals(text)).findFirst().orElse(null);
                } else if (type instanceof List<?>) {
                    parsed = text.lines().map(String::trim).filter(line -> !line.isEmpty()).toList();
                }
                if (value == NeuralConfig.ENDPOINT && !text.isBlank()) NeuralTransport.endpoint(text);
                if (value == NeuralConfig.DEEP_ENDPOINT) NeuralTransport.localEndpoint(text);
                return parsed != null && spec.test(parsed) ? parsed : null;
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
    }

    private static void collect(ForgeConfigSpec spec, UnmodifiableConfig folder, Map<String, Field> fields) {
        for (var entry : folder.entrySet()) {
            if (entry.getValue() instanceof UnmodifiableConfig child) collect(spec, child, fields);
            else if (entry.getValue() instanceof ForgeConfigSpec.ConfigValue<?> value) {
                var field = new Field(value, spec.getSpec().get(value.getPath()));
                fields.put(field.id(), field);
            }
        }
    }

    public record Change(String before, String after) {}
    public enum Result { SAVED, UNAVAILABLE, DENIED, INVALID, CONFLICT, FAILED, BUSY, TOO_LARGE }

    /** Called on the owning game thread. Validate the whole draft before touching the file. */
    public static Result apply(Scope scope, Map<String, Change> changes) {
        if (!scope.spec.isLoaded()) return Result.UNAVAILABLE;
        Map<Field, Object> before = new LinkedHashMap<>(), after = new LinkedHashMap<>();
        for (var entry : changes.entrySet()) {
            Field field = scope.fields().get(entry.getKey());
            if (field == null) return Result.INVALID;
            Change change = entry.getValue();
            Object current = field.value().get();
            Object replacement = field.parse(change.after());
            if (replacement == null) return Result.INVALID;
            if (!Field.format(current).equals(change.before())) return Result.CONFLICT;
            if (!current.equals(replacement)) {
                before.put(field, current);
                after.put(field, replacement);
            }
        }
        if (after.isEmpty()) return Result.SAVED;
        try {
            ConfigWatch.ownSave(scope.spec, () -> {
                try {
                    write(scope, after);
                } catch (RuntimeException failure) {
                    try { write(scope, before); }
                    catch (RuntimeException rollback) { failure.addSuppressed(rollback); }
                    throw failure;
                }
            });
            return Result.SAVED;
        } catch (RuntimeException failure) {
            LogUtils.getLogger().error("Could not save the wheel settings", failure);
            return Result.FAILED;
        }
    }

    private static void write(Scope scope, Map<Field, Object> edits) {
        edits.forEach(WheelSettings::set);
        scope.spec.save();
        if (scope == Scope.RULES) AdaptationConfig.apply();
        if (scope == Scope.LEARNING) ru.pasha.adaptationwheel.server.NeuralAdvisor.refreshSettings();
    }

    @SuppressWarnings("unchecked")
    private static void set(Field field, Object value) {
        ((ForgeConfigSpec.ConfigValue<Object>) field.value()).set(value);
    }
}
