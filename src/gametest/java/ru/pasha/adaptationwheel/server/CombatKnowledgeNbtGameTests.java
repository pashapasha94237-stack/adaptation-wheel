package ru.pasha.adaptationwheel.server;

import com.google.gson.Gson;
import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.CombatKnowledge;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CombatKnowledgeNbtGameTests {
    private static final Gson JSON = new Gson();
    private static final String PULSE = "damage:audit:pulse";
    private static final String OTHER = "damage:audit:other";
    private static final String LAST = "damage:audit:last";
    private static final int VARIANTS = 1700;

    @GameTest(template = "empty", batch = "combat_knowledge_nbt")
    public static void largeCardSurvivesCompressedNbt(GameTestHelper h) {
        var original = player(h);
        var replacement = player(h);
        try {
            var history = CombatObserver.knowledge(original);
            history.describe(fact(OTHER, 0));
            for (int i = 0; i < VARIANTS; i++) history.describe(fact(PULSE, i));
            history.protection(PULSE, false, 0);
            history.protection(PULSE, true, 3.25);
            history.revised(PULSE, AdaptationProfile.FIRE, AdaptationProfile.ELECTRIC);
            history.describe(fact(LAST, 0));
            var expected = history.save();
            h.assertTrue(JSON.toJson(expected.get(1)).getBytes(StandardCharsets.UTF_8).length > 65_535,
                    "The former single-string encoding must exceed the NBT string limit");

            var saved = new CompoundTag();
            saved.putInt("IndependentTag", 42);
            CombatObserver.write(original, saved);
            var checkpoint = roundtrip(saved);
            h.assertTrue(checkpoint.getInt("IndependentTag") == 42, "An unrelated tag must survive");
            var loaded = load(replacement, checkpoint);
            h.assertTrue(loaded.save().equals(expected),
                    "All card data and the insertion order of cards and fingerprints must survive compressed NBT");

            for (int i = 0; i < 100; i++) loaded.describe(fact(PULSE, VARIANTS - 1));
            var rewritten = new CompoundTag();
            rewritten.putInt("IndependentTag", 42);
            CombatObserver.write(replacement, rewritten);
            h.assertTrue(roundtrip(rewritten).equals(checkpoint),
                    "Repeated observations of the same variant must leave the saved data unchanged");
            loaded.describe(fact(PULSE, VARIANTS));
            h.assertTrue(loaded.summary(PULSE).variants() == VARIANTS + 1,
                    "A new variant must extend the restored set");
        } finally {
            CombatObserver.forget(original);
            CombatObserver.forget(replacement);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "combat_knowledge_nbt")
    public static void legacyStringsMigrateAroundCorruptRows(GameTestHelper h) {
        var original = player(h);
        var replacement = player(h);
        try {
            var history = new CombatKnowledge();
            history.describe(fact(OTHER, 0));
            for (int i = 0; i < 200; i++) history.describe(fact(PULSE, i));
            history.protection(PULSE, true, 2.5);
            history.describe(fact(LAST, 0));
            var expected = history.save();
            var rows = new ListTag();
            rows.add(StringTag.valueOf(JSON.toJson(expected.get(0))));
            rows.add(StringTag.valueOf(""));
            var stale=JSON.toJsonTree(expected.get(1)).getAsJsonObject();
            stale.getAsJsonObject("summary").addProperty("predicted","IMPACT:mob:minecraft:slime");
            rows.add(StringTag.valueOf(stale.toString()));
            rows.add(StringTag.valueOf("{\"key\":\"damage:audit:broken\",\"fingerprints\":["));
            rows.add(StringTag.valueOf("{\"key\":\"damage:audit:missing_summary\"}"));
            rows.add(StringTag.valueOf(JSON.toJson(expected.get(2))));

            var transition = new CompoundTag();
            transition.putString("Prefix", "audit:caster|phase|WINDUP:one|PROJECTILE:two");
            transition.putString("Next", "IMPACT:" + PULSE);
            transition.putInt("Count", 100_000);
            var transitions = new ListTag();
            transitions.add(transition);
            var legacy = new CompoundTag();
            legacy.put("CombatKnowledge", rows);
            legacy.put("CombatTransitions", transitions);
            legacy.putString("IndependentTag", "unchanged");
            legacy = roundtrip(legacy);

            var loaded = load(original, legacy);
            h.assertTrue(loaded.save().equals(expected), "Bad legacy rows must not affect neighboring cards");

            CombatObserver.write(original, legacy);
            var rewritten = roundtrip(legacy);
            h.assertTrue(!rewritten.contains("CombatTransitions") && !rewritten.get("CombatKnowledge").toString().contains("predicted"),
                    "Obsolete predictions must not survive the first save");
            h.assertTrue(rewritten.getString("IndependentTag").equals("unchanged"),
                    "Rewriting legacy data must preserve unrelated tags");
            var reloaded = load(replacement, rewritten);
            h.assertTrue(reloaded.save().equals(expected),
                    "The rewritten cards must survive another compressed NBT round trip");
        } finally {
            CombatObserver.forget(original);
            CombatObserver.forget(replacement);
        }
        h.succeed();
    }

    private static CombatKnowledge.Fact fact(String key, int index) {
        return new CombatKnowledge.Fact(key, "", "audit:caster", "audit:orb", "audit:pulse",
                "audit:effect_" + index, "near", "", CombatKnowledge.Kind.IMPACT, index);
    }

    private static ServerPlayer player(GameTestHelper h) {
        var level = h.getLevel();
        return new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "CombatNbtQa"));
    }

    private static CombatKnowledge load(ServerPlayer player, CompoundTag checkpoint) {
        player.getPersistentData().put(AdaptationWheel.MOD_ID, checkpoint);
        return CombatObserver.knowledge(player);
    }

    private static CompoundTag roundtrip(CompoundTag tag) {
        try {
            var bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(tag, bytes);
            return NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
        } catch (IOException failure) {
            throw new AssertionError("Could not round-trip the combat checkpoint", failure);
        }
    }
}
