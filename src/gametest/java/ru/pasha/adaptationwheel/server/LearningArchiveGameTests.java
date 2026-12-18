package ru.pasha.adaptationwheel.server;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.ResearchMemory;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LearningArchiveGameTests {
    private static final Gson JSON = new Gson();
    private static final String JET = "damage:archive_test:jet";
    private static final String CACTUS = "damage:minecraft:cactus";
    private static final String BERRY = "damage:minecraft:sweet_berry_bush";

    @GameTest(template = "empty", batch = "learning_archive")
    public static void archiveRestoresFactsAndHistoryAfterWorldRoundTrip(GameTestHelper h) throws Exception {
        UUID id = UUID.randomUUID();
        Path file = file(id);
        var a = Map.of(JET, "a", CACTUS, "same");
        var b = Map.of(JET, "b", CACTUS, "same");
        try {
            inWorld(h, "a", a, () -> {
                var p = player(h, id);
                var saved = save(p, "previous-a", a);
                var jet = fact(JET, AdaptationProfile.FIRE);
                var cactus = fact(CACTUS, AdaptationProfile.POISON);
                var history = sample(JET, AdaptationProfile.FIRE);
                saved.put("Facts", nbtRows(jet, cactus));
                saved.put("Samples", nbtRows(history));
                saved.put("Metadata", nbtRows(history.context()));
                load(h, p);
                LearningController.checkpoint(p, true);
                awaitIO();
                LearningController.forget(p);
            });
            inWorld(h, "b", b, () -> {
                var p = player(h, id);
                var model = load(h, p);
                h.assertTrue(model.fact(JET) == null && model.samples().stream().noneMatch(s ->
                                s.context().key().equals(JET) && s.trustedObservations() > 0),
                        "B must not learn A's incompatible category or trusted history");
                h.assertTrue(fact(CACTUS, AdaptationProfile.POISON).equals(model.fact(CACTUS)),
                        "B must import the compatible exact cactus fact");
                LearningController.checkpoint(p, true);
                awaitIO();
                LearningController.forget(p);

                var withLocalHistory = player(h, id);
                var saved = save(withLocalHistory, "b", b);
                var history = sample(JET, AdaptationProfile.COLD);
                saved.put("Facts", nbtRows(fact(JET, AdaptationProfile.COLD)));
                saved.put("Samples", nbtRows(history));
                saved.put("Metadata", nbtRows(history.context()));
                load(h, withLocalHistory);
                LearningController.checkpoint(withLocalHistory, true);
                awaitIO();
                LearningController.forget(withLocalHistory);
            });
            inWorld(h, "a", a, () -> checkHistory(h, id, AdaptationProfile.FIRE));
            inWorld(h, "b", b, () -> checkHistory(h, id, AdaptationProfile.COLD));
        } finally {
            Files.deleteIfExists(file);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "learning_archive")
    public static void malformedLegacyRowsLeaveGoodFactsAndHistory(GameTestHelper h) throws Exception {
        UUID id = UUID.randomUUID();
        Path file = file(id);
        var history = sample(JET, AdaptationProfile.FIRE);
        var archive = new JsonObject();
        archive.addProperty("schema", 1);
        archive.addProperty("fingerprint", "legacy");
        archive.add("definitions", JSON.toJsonTree(Map.of(JET, "same")).getAsJsonObject());
        archive.getAsJsonObject("definitions").add(BERRY, null);
        archive.getAsJsonObject("definitions").add("damage:archive_test:bad", new JsonArray());
        archive.add("facts", JSON.toJsonTree(new Object[]{fact(JET, AdaptationProfile.FIRE),
                Map.of("key", BERRY, "profile", "UNKNOWN_CATEGORY", "confidence", 80, "source", "live:registry.test")}));
        archive.add("samples", JSON.toJsonTree(new Object[]{history, Map.of("context", history.context(),
                "profile", "UNKNOWN_CATEGORY", "observations", 5)}));
        archive.add("metadata", JSON.toJsonTree(new Object[]{history.context(), "bad context"}));
        Files.createDirectories(file.getParent());
        Files.writeString(file, archive.toString());
        try {
            inWorld(h, "current", Map.of(JET, "same"), () -> {
                checkHistory(h, id, AdaptationProfile.FIRE);
                var p = player(h, id);
                load(h, p);
                LearningController.checkpoint(p, true);
                awaitIO();
                LearningController.forget(p);
                checkHistory(h, id, AdaptationProfile.FIRE);
            });
        } finally {
            Files.deleteIfExists(file);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "learning_archive")
    public static void changedSiblingKeepsExactLocalCactusFact(GameTestHelper h) throws Exception {
        inWorld(h, "new", Map.of(CACTUS, "same", BERRY, "new"), () -> {
            LearningConfig.SHARE_ACROSS_WORLDS.set(false);
            var p = player(h, UUID.randomUUID());
            var cactus = fact(CACTUS, AdaptationProfile.POISON);
            var saved = save(p, "old", Map.of(CACTUS, "same", BERRY, "old"));
            saved.put("Facts", nbtRows(cactus));
            h.assertTrue(cactus.equals(LearningController.memory(p).fact(CACTUS)),
                    "Changing only the berry bush definition removed the exactly attributed cactus fact");
            LearningController.forget(p);
        });
        h.succeed();
    }

    @GameTest(template = "empty", batch = "learning_archive")
    public static void failedWriteRetriesWithoutAnotherCheckpoint(GameTestHelper h) throws Exception {
        UUID id = UUID.randomUUID();
        Path file = file(id);
        Path blocker = Files.createDirectories(file).resolve("occupied");
        Files.writeString(blocker, "block atomic replacement");
        try {
            inWorld(h, "retry", Map.of(JET, "a"), () -> {
                var p = player(h, id);
                var saved = save(p, "previous-retry", Map.of(JET, "a"));
                saved.put("Facts", nbtRows(fact(JET, AdaptationProfile.FIRE)));
                saved.put("Samples", nbtRows(sample(JET, AdaptationProfile.FIRE)));
                load(h, p);
                LearningController.checkpoint(p, true);
                awaitIO();
                LearningController.forget(p);
                h.assertTrue(Files.isDirectory(file), "The first write must encounter the blocked destination");
            });
        } finally {
            Files.delete(blocker);
            Files.delete(file);
        }
        try {
            // The archive retries on its I/O thread in wall-clock time. GameTest
            // can advance hundreds of ticks before that thread's delay elapses.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!Files.isRegularFile(file) && System.nanoTime() < deadline) Thread.sleep(20);
            h.assertTrue(Files.isRegularFile(file), "The pending write was lost after the first failure");
            inWorld(h, "retry", Map.of(JET, "a"), () -> checkHistory(h, id, AdaptationProfile.FIRE));
        } finally {
            Files.deleteIfExists(file);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "learning_archive")
    public static void resetClearsSharedSectionsOnlyWhileSharing(GameTestHelper h) throws Exception {
        UUID id = UUID.randomUUID();
        Path file = file(id);
        var a = Map.of(JET, "a");
        var b = Map.of(JET, "b");
        try {
            inWorld(h, "a", a, () -> writeHistory(h, id, a, AdaptationProfile.FIRE));
            inWorld(h, "b", b, () -> writeHistory(h, id, b, AdaptationProfile.COLD));
            String before = Files.readString(file);
            inWorld(h, "a", a, () -> {
                LearningConfig.SHARE_ACROSS_WORLDS.set(false);
                var p = player(h, id);
                save(p, "a", a).put("Facts", nbtRows(fact(JET, AdaptationProfile.FIRE)));
                h.assertTrue(LearningController.memory(p).fact(JET) != null, "Missing local pre-reset fact");
                reset(h, p);
                LearningController.forget(p);
            });
            h.assertTrue(Files.readString(file).equals(before),
                    "A local-only reset changed an existing shared archive");

            inWorld(h, "a", a, () -> {
                var p = player(h, id);
                // Leave the archive future attached to the player when issuing the command.
                LearningController.memory(p);
                reset(h, p);
                h.assertTrue(!Files.exists(file), "The command must clear both sections without another checkpoint");
                LearningController.memory(p).learnFact(fact(JET, AdaptationProfile.POISON));
                LearningController.restartStudy(p);
                LearningController.checkpoint(p, true);
                awaitIO();
                LearningController.forget(p);

                var fresh = player(h, id);
                var model = load(h, fresh);
                h.assertTrue(fact(JET, AdaptationProfile.POISON).equals(model.fact(JET)) && model.samples().isEmpty(),
                        "A new same-session save brought back pre-reset facts or history");
                LearningController.forget(fresh);
            });
            inWorld(h, "b", b, () -> {
                var fresh = player(h, id);
                var model = load(h, fresh);
                h.assertTrue(model.fact(JET) == null && model.samples().isEmpty(),
                        "The other registry section survived the reset");
                LearningController.forget(fresh);
            });
        } finally {
            Files.deleteIfExists(file);
        }
        h.succeed();
    }

    private static void writeHistory(GameTestHelper h, UUID id, Map<String, String> definitions, AdaptationProfile profile) {
        var p = player(h, id);
        var saved = save(p, "previous-world", definitions);
        var history = sample(JET, profile);
        saved.put("Facts", nbtRows(fact(JET, profile)));
        saved.put("Samples", nbtRows(history));
        saved.put("Metadata", nbtRows(history.context()));
        load(h, p);
        LearningController.checkpoint(p, true);
        awaitIO();
        LearningController.forget(p);
    }

    private static void reset(GameTestHelper h, ServerPlayer p) {
        var sink = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        p.connection = new ServerGamePacketListenerImpl(p.server, sink, p);
        var root = p.getPersistentData().getCompound("adaptationwheel_learning");
        root.putString("Mode", "FROZEN");
        p.getPersistentData().put("adaptationwheel_learning", root);
        int result = p.server.getCommands().performPrefixedCommand(
                p.createCommandSourceStack().withPermission(0), "adaptation reset");
        awaitIO();
        var model = LearningController.memory(p);
        h.assertTrue(result == 1 && model.fact(JET) == null && model.samples().isEmpty()
                        && root.getString("Mode").equals("FROZEN"),
                "The command must clear local learning and preserve the selected mode");
    }

    private static void checkHistory(GameTestHelper h, UUID id, AdaptationProfile profile) {
        var p = player(h, id);
        try {
            var memory = load(h, p);
            h.assertTrue(fact(JET, profile).equals(memory.fact(JET)),
                    "Expected the archived " + profile + " definition fact");
            h.assertTrue(memory.samples().equals(java.util.List.of(sample(JET, profile))),
                    "Expected only the compatible recorded history, got " + memory.samples());
        } finally {
            LearningController.forget(p);
        }
    }

    private static ResearchMemory.Fact fact(String key, AdaptationProfile profile) {
        return new ResearchMemory.Fact(key, profile, 90, "live:registry.test", key);
    }

    private static ResearchMemory.Sample sample(String key, AdaptationProfile profile) {
        var context = new ResearchMemory.Context(key, "", "", "", "", "unknown");
        return new ResearchMemory.Sample(context, profile, 4, 3, 0, 5, 2, 0.25);
    }

    private static ResearchMemory load(GameTestHelper h, ServerPlayer p) {
        LearningController.memory(p);
        awaitIO();
        h.assertTrue(LearningController.archiveReady(p), "Waiting for the shared archive read");
        return LearningController.memory(p);
    }

    private static void awaitIO() {
        try {
            var method = LearningController.class.getDeclaredMethod("awaitIO");
            method.setAccessible(true);
            method.invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static ServerPlayer player(GameTestHelper h, UUID id) {
        var level = h.getLevel();
        return new ServerPlayer(level.getServer(), level, new GameProfile(id, "ArchiveTest"));
    }

    private static Path file(UUID id) {
        return OutsideServer.home().resolve("learning").resolve(flavor()).resolve(id + ".json");
    }

    private static String flavor() {
        return LearningController.pretrained() ? "trained" : "untrained";
    }

    private static CompoundTag save(ServerPlayer p, String fingerprint, Map<String, String> definitions) {
        var root = new CompoundTag();
        var saved = new CompoundTag();
        var rows = new CompoundTag();
        definitions.forEach(rows::putString);
        saved.putInt("Schema", 1);
        saved.putString("Fingerprint", fingerprint);
        saved.put("Definitions", rows);
        root.put(flavor(), saved);
        p.getPersistentData().put("adaptationwheel_learning", root);
        return saved;
    }

    private static ListTag nbtRows(Object... rows) {
        var result = new ListTag();
        for (Object row : rows) result.add(StringTag.valueOf(JSON.toJson(row)));
        return result;
    }

    @SuppressWarnings("unchecked")
    private static void inWorld(GameTestHelper h, String fingerprint, Map<String, String> definitions,
                                Runnable body) throws ReflectiveOperationException {
        // Override only this controller's cached registry view for the duration of a fixture.
        // The shared GameTest world, player registry and datapack tags are untouched.
        var field = LearningController.class.getDeclaredField("DEFINITIONS");
        field.setAccessible(true);
        var cache = (Map<MinecraftServer, Object>) field.get(null);
        var server = h.getLevel().getServer();
        var baseline = LearningController.class.getDeclaredClasses();
        var type = java.util.Arrays.stream(baseline).filter(c -> c.getSimpleName().equals("Definitions"))
                .findFirst().orElseThrow();
        var constructor = type.getDeclaredConstructor(int.class, String.class, Map.class);
        constructor.setAccessible(true);
        var snapshot = constructor.newInstance(WorldStudy.registryRevision(null), fingerprint, definitions);
        var previous = cache.put(server, snapshot);
        try (var config = new LearningGameTestConfig()) {
            LearningConfig.SHARE_ACROSS_WORLDS.set(true);
            body.run();
        } finally {
            if (previous == null) cache.remove(server);
            else cache.put(server, previous);
        }
    }
}
