package ru.pasha.adaptationwheel.core;

import java.util.Map;
import java.util.Set;

/** Damage identities provided by Create for Forge 1.20.1. */
public final class CreateHazards {
    public static final String CRUSH = "damage:create:crush";
    public static final String CUT = "damage:create:mechanical_drill";
    public static final String ROLLER = "damage:create:mechanical_roller";
    public static final String TRAIN = "damage:create:run_over";
    public static final String CANNON = "damage:create:potato_cannon";
    public static final String AIRFLOW = "condition:create:airflow";
    private static final Set<String> STANDALONE = Set.of(CRUSH, CUT, ROLLER, TRAIN, CANNON);
    private static final Map<String, String> ALIASES = Map.of(
            "damage:create:mechanical_saw", CUT,
            "damage:create:fan_fire", "damage:minecraft:lava",
            "damage:create:fan_lava", "damage:minecraft:lava",
            "damage:create:cuckoo_surprise", "damage:minecraft:explosion");

    private CreateHazards() {}

    public static boolean isNative(String key) {
        return STANDALONE.contains(key) || ALIASES.containsKey(key);
    }

    public static String canonicalKey(String key) {
        if ("attack:create:dynamic_projectile/potato_projectile".equals(key)) return CANNON;
        return ALIASES.getOrDefault(key, key);
    }

    public static String hintKey(String key) {
        if (AIRFLOW.equals(key)) return "gui.adaptationwheel.create.airflow";
        return key != null && STANDALONE.contains(key)
                ? "gui.adaptationwheel.create." + key.substring("damage:create:".length()) : "";
    }
}
