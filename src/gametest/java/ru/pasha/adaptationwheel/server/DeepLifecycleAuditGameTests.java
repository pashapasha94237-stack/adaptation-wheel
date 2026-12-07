package ru.pasha.adaptationwheel.server;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.CombatKnowledge;
import ru.pasha.adaptationwheel.core.LearningMode;
import ru.pasha.adaptationwheel.core.ResearchMemory;

import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DeepLifecycleAuditGameTests {
    private static final Gson JSON = new Gson();
    private static final String ARROW = "damage:minecraft:arrow";
    private static final String ALIAS = "attack:adaptationwheel:dynamic_projectile/audit_bolt";
    private static final String TAGGED_DAMAGE = "damage:adaptationwheel:opaque_override";

    @GameTest(template = "empty", batch = "followup_deep_analyzer")
    public static void pendingReviewIsSessionOnlyAcrossSaveLogoutAndLogin(GameTestHelper h) {
        offline(h, LearningMode.FROZEN, true, () -> {
            var original = player(h, new GameProfile(UUID.randomUUID(), "DeepAudit"));
            // Let vanilla spawn protection expire before using the actual hurt pipeline.
            for (int i = 0; i < 60; i++) original.tick();
            equip(h, original);
            var waitingBefore = DeepAttackReview.diagnostics().cpuWaiting();
            boolean loggedOut = false;
            try {
                var arrow = EntityType.ARROW.create(h.getLevel());
                var shooter = EntityType.SKELETON.create(h.getLevel());
                var source = original.damageSources().arrow(arrow, shooter);
                float health = original.getHealth();
                h.assertTrue(original.hurt(source, 2) && original.getHealth() < health,
                        "A vanilla projectile damage receipt must come from a committed hurt");
                endPlayerTick(original);

                var liveKnowledge = CombatObserver.knowledge(original);
                var live = liveKnowledge.summary(ARROW);
                h.assertTrue(live.direct().equals("minecraft:arrow") && live.advisor().equals("deep_wait"),
                        "The hit must open a real review for the arrow, got " + live);
                h.assertTrue(DeepAttackReview.diagnostics().cpuWaiting() == waitingBefore + 1,
                        "The review must be pending before logout within the same server tick");

                AdaptationEvents.save(original);
                var legacySnapshot = original.saveWithoutId(new CompoundTag());
                var legacy = reload(h, original, legacySnapshot);
                try {
                    var knowledge = wheel(legacy).getList("CombatKnowledge", Tag.TAG_STRING);
                    int row = arrowRow(knowledge);
                    var saved = JSON.fromJson(knowledge.getString(row), CombatKnowledge.Saved.class);
                    h.assertTrue(saved.summary().advisor().equals("local")
                                    && liveKnowledge.summary(ARROW).advisor().equals("deep_wait"),
                            "A checkpoint must omit pending status while the live job remains pending");
                    // Recreate a pre-fix save with the original pending summary and unchanged observations.
                    knowledge.set(row, StringTag.valueOf(JSON.toJson(new CombatKnowledge.Saved(ARROW,
                            saved.fingerprints(), live))));
                    var migrated = CombatObserver.knowledge(legacy).summary(ARROW);
                    h.assertTrue(migrated.advisor().equals("local") && migrated.variants() == live.variants()
                                    && migrated.direct().equals(live.direct()),
                            "A legacy pending marker must disappear without losing the projectile observations");
                } finally {
                    CombatObserver.forget(legacy);
                }

                MinecraftForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(original));
                loggedOut = true;
                h.assertTrue(DeepAttackReview.diagnostics().cpuWaiting() == waitingBefore,
                        "Logout must remove the pending review");
                h.assertTrue(liveKnowledge.summary(ARROW).advisor().equals("local"),
                        "Cancellation must clear the status on the original cached knowledge");

                var rejoined = reload(h, original, original.saveWithoutId(new CompoundTag()));
                try {
                    // The fixture omits Forge's unrelated network negotiation on login.
                    AdaptationEvents.onLogin(new PlayerEvent.PlayerLoggedInEvent(rejoined));
                    var restored = CombatObserver.knowledge(rejoined).summary(ARROW);
                    h.assertTrue(restored.direct().equals("minecraft:arrow") && restored.advisor().equals("local"),
                            "Rejoin must restore the projectile observations with no pending review, got " + restored);
                    h.assertTrue(DeepAttackReview.diagnostics().cpuWaiting() == waitingBefore,
                            "Login must not restart that review");
                    LogUtils.getLogger().info("DEEP AUDIT arrow advisor live={} cancelled={} rejoined={} waitingDelta={}",
                            live.advisor(), liveKnowledge.summary(ARROW).advisor(), restored.advisor(),
                            DeepAttackReview.diagnostics().cpuWaiting() - waitingBefore);
                } finally {
                    MinecraftForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(rejoined));
                }
            } finally {
                if (!loggedOut) MinecraftForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(original));
            }
        });
        h.succeed();
    }

    @GameTest(template = "empty", batch = "followup_deep_analyzer")
    public static void changedDamageDefinitionRemovesAliasAuthorityAndKeepsMeasurements(GameTestHelper h) {
        offline(h, LearningMode.ADAPTIVE, false, () -> {
            var original = player(h, new GameProfile(UUID.randomUUID(), "AliasAudit"));
            equip(h, original);
            try {
                var type = ResourceKey.create(Registries.DAMAGE_TYPE,
                        ResourceLocation.tryBuild(AdaptationWheel.MOD_ID, "opaque_override"));
                var holder = h.getLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                        .getHolderOrThrow(type);
                var source = new DamageSource(holder, EntityType.ARROW.create(h.getLevel()),
                        EntityType.SKELETON.create(h.getLevel()));
                // Supply the resolved dynamic key at the receipt boundary. Use the same
                // tagged source for a direct-key control and the production learning path.
                AdaptationEvents.recordExposure(original, ALIAS, false, source, 4, 2);
                AdaptationEvents.recordExposure(original, TAGGED_DAMAGE, false, source, 4, 2);
                endPlayerTick(original);
                var learned = LearningController.memory(original);
                var before = canonicalSample(h, learned);
                h.assertTrue(before.context().direct().equals("minecraft:arrow") && before.observations() == 1
                                && before.trustedObservations() == 1 && before.profile() == AdaptationProfile.MAGIC
                                && before.meanRaw() == 4 && before.meanActual() == 2,
                        "Both keys must share one trusted, measured canonical receipt, got " + before);
                h.assertTrue(isTaggedFact(learned.fact(ALIAS)) && isTaggedFact(learned.fact(TAGGED_DAMAGE))
                                && learned.fact(ALIAS).definition().equals(TAGGED_DAMAGE),
                        "The trusted registry verdict must produce both the alias and direct-key control facts");
                var aliasContext = new ResearchMemory.Context(ALIAS, before.context().owner(), before.context().direct(),
                        before.context().effects(), before.context().phase(), before.context().range());
                AdaptationEvents.save(original);
                LearningController.checkpoint(original, true);
                h.assertTrue(pattern(wheel(original), ALIAS).getString("Definition").equals(TAGGED_DAMAGE),
                        "A transfer example must persist the damage definition behind its alias");

                var unchanged = reload(h, original, original.saveWithoutId(new CompoundTag()));
                try {
                    var same = LearningController.memory(unchanged);
                    h.assertTrue(isTaggedFact(same.fact(ALIAS)) && isTaggedFact(same.fact(TAGGED_DAMAGE))
                                    && canonicalSample(h, same).equals(before),
                            "An unchanged definitions snapshot must retain the facts and sample");
                } finally {
                    LearningController.forget(unchanged);
                }

                var legacy = reload(h, original, original.saveWithoutId(new CompoundTag()));
                try {
                    // Old saves can already carry the current fingerprint alongside an orphaned alias.
                    var facts = learning(legacy).getList("Facts", Tag.TAG_STRING);
                    for (int i = 0; i < facts.size(); i++) {
                        var fact = JsonParser.parseString(facts.getString(i)).getAsJsonObject();
                        if (!fact.get("key").getAsString().equals(ALIAS)) continue;
                        fact.remove("definition");
                        facts.set(i, StringTag.valueOf(JSON.toJson(fact)));
                    }
                    pattern(wheel(legacy), ALIAS).remove("Definition");
                    var migrated = LearningController.memory(legacy);
                    h.assertTrue(migrated.infer(aliasContext) == null && isTaggedFact(migrated.fact(TAGGED_DAMAGE))
                                    && canonicalSample(h, migrated).equals(before),
                            "Legacy migration must remove unverifiable alias authority and retain trusted direct evidence");
                    var rewritten = new CompoundTag();
                    SmartAttackAnalyzer.write(legacy, rewritten);
                    h.assertTrue(pattern(rewritten, ALIAS).isEmpty(), "Legacy transfer examples need verifiable provenance");
                } finally {
                    SmartAttackAnalyzer.forget(legacy);
                    LearningController.forget(legacy);
                }

                var changed = reload(h, original, original.saveWithoutId(new CompoundTag()));
                try {
                    // Model a changed definition at load by changing exactly one row in the
                    // saved comparison baseline. The shared server's live tags stay untouched.
                    var saved = learning(changed);
                    var definitions = saved.getCompound("Definitions");
                    h.assertTrue(definitions.contains(TAGGED_DAMAGE) && !definitions.contains(ALIAS)
                                    && !saved.getString("Fingerprint").isEmpty(),
                            "Checkpoint must contain a fingerprint and the source damage definition only");
                    definitions.putString(TAGGED_DAMAGE, "different-prior-definition");
                    saved.putString("Fingerprint", "different-prior-fingerprint");

                    var revalidated = LearningController.memory(changed);
                    var after = canonicalSample(h, revalidated);
                    var expected = new ResearchMemory.Sample(before.context(), before.profile(), before.observations(),
                            0, before.contradictions(), before.meanRaw(), before.meanActual(), before.meanFraction());
                    h.assertTrue(after.equals(expected), "Revalidation must strip sample trust and retain measurements: " + after);
                    h.assertTrue(!isTaggedFact(revalidated.fact(TAGGED_DAMAGE)),
                            "Revalidation must drop the stale directly keyed fact");
                    var proposal = revalidated.infer(aliasContext);
                    h.assertTrue(proposal == null && revalidated.fact(ALIAS) == null,
                            "A changed damage definition must revoke the alias category, got " + proposal);
                    var rewritten = new CompoundTag();
                    SmartAttackAnalyzer.write(changed, rewritten);
                    h.assertTrue(pattern(rewritten, ALIAS).isEmpty() && pattern(rewritten, TAGGED_DAMAGE).isEmpty(),
                            "Transfer examples must be removed under both keys");
                    LogUtils.getLogger().info("DEEP AUDIT changed damage definition sampleTrust={}->{} aliasProposal={}",
                            before.trustedObservations(), after.trustedObservations(), proposal);
                } finally {
                    SmartAttackAnalyzer.forget(changed);
                    LearningController.forget(changed);
                }
            } finally {
                MinecraftForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(original));
            }
        });
        h.succeed();
    }

    private static int arrowRow(net.minecraft.nbt.ListTag rows) {
        for (int i = 0; i < rows.size(); i++) {
            if (JSON.fromJson(rows.getString(i), CombatKnowledge.Saved.class).key().equals(ARROW)) return i;
        }
        throw new AssertionError("Expected persisted projectile observations");
    }

    private static CompoundTag wheel(ServerPlayer player) {
        return player.getPersistentData().getCompound(AdaptationWheel.MOD_ID);
    }

    private static CompoundTag learning(ServerPlayer player) {
        return player.getPersistentData().getCompound(AdaptationWheel.MOD_ID + "_learning")
                .getCompound(LearningController.pretrained() ? "trained" : "untrained");
    }

    private static CompoundTag pattern(CompoundTag wheel, String key) {
        var patterns = wheel.getList("LearnedPatterns", Tag.TAG_COMPOUND);
        for (int i = 0; i < patterns.size(); i++) {
            var row = patterns.getCompound(i);
            if (row.getString("Key").equals(key)) return row;
        }
        return new CompoundTag();
    }

    private static ResearchMemory.Sample canonicalSample(GameTestHelper h, ResearchMemory memory) {
        var samples = memory.samples().stream().filter(sample -> sample.context().key().equals(TAGGED_DAMAGE)).toList();
        h.assertTrue(samples.size() == 1, "Expected exactly one sample keyed by the damage type, got " + samples);
        return samples.get(0);
    }

    private static boolean isTaggedFact(ResearchMemory.Fact fact) {
        return fact != null && fact.profile() == AdaptationProfile.MAGIC && fact.source().equals("live:registry.magic");
    }

    private static void offline(GameTestHelper h, LearningMode mode, boolean deep, Runnable test) {
        h.assertTrue(LearningConfig.SPEC.isLoaded(), "The learning server config must be loaded");
        boolean share = LearningConfig.SHARE_ACROSS_WORLDS.get();
        boolean neural = LearningConfig.NEURAL_ENABLED.get();
        boolean review = LearningConfig.DEEP_REVIEW.get();
        var defaultMode = LearningConfig.DEFAULT_MODE.get();
        try {
            LearningConfig.SHARE_ACROSS_WORLDS.set(false);
            LearningConfig.NEURAL_ENABLED.set(false);
            LearningConfig.DEEP_REVIEW.set(deep);
            LearningConfig.DEFAULT_MODE.set(mode);
            test.run();
        } finally {
            LearningConfig.DEFAULT_MODE.set(defaultMode);
            LearningConfig.DEEP_REVIEW.set(review);
            LearningConfig.NEURAL_ENABLED.set(neural);
            LearningConfig.SHARE_ACROSS_WORLDS.set(share);
        }
    }

    private static ServerPlayer player(GameTestHelper h, GameProfile profile) {
        var level = h.getLevel();
        var player = new ServerPlayer(level.getServer(), level, profile);
        var sink = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), sink, player);
        return player;
    }

    private static void equip(GameTestHelper h, ServerPlayer player) {
        var pos = h.absolutePos(new BlockPos(1, 3, 1));
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        player.setHealth(player.getMaxHealth());
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
    }

    private static void endPlayerTick(ServerPlayer player) {
        player.tickCount++;
        MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
    }

    private static ServerPlayer reload(GameTestHelper h, ServerPlayer original, CompoundTag snapshot) {
        var replacement = player(h, original.getGameProfile());
        replacement.load(snapshot);
        return replacement;
    }
}
