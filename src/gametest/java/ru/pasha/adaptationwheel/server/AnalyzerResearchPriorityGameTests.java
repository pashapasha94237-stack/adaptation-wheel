package ru.pasha.adaptationwheel.server;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.core.AdaptationAnalysis;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.LearningMode;
import ru.pasha.adaptationwheel.core.ResearchMemory;
import ru.pasha.adaptationwheel.core.StageDurations;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AnalyzerResearchPriorityGameTests {
    private static final String ATTACK = "attack:priority_test:opaque";

    @GameTest(template = "empty", batch = "analyzer_research_priority")
    public static void exactKnowledgeOutranksNeighboringAttacks(GameTestHelper h) {
        var level = h.getLevel();
        var attacker = EntityType.ZOMBIE.create(level);
        var source = new DamageSource(level.damageSources().generic().typeHolder(), null, attacker);
        var exact = player(h);
        var control = player(h);
        try (var config = new LearningGameTestConfig()) {
            LearningConfig.SHARE_ACROSS_WORLDS.set(false);
            freezeMemory(exact);
            freezeMemory(control);
            loadAnalogies(exact);
            loadAnalogies(control);
            LearningController.memory(exact).learnFact(
                    new ResearchMemory.Fact(ATTACK, AdaptationProfile.FIRE, 80, "live:measured"));
            SmartAttackAnalyzer.observe(control, ATTACK, false, AdaptationProfile.ENVIRONMENT, source, 4, 4);
            var analogous = AdaptationEvents.state(control).snapshot(ATTACK);
            h.assertTrue(analogous != null && analogous.profile() == AdaptationProfile.COLD
                            && analogous.analysisReason().equals("learned.pattern"),
                    "The control must see a valid analogy from other zombie attacks");
            SmartAttackAnalyzer.observe(exact, ATTACK, false, AdaptationProfile.ENVIRONMENT, source, 4, 4);
            var researched = AdaptationEvents.state(exact).snapshot(ATTACK);
            h.assertTrue(researched != null && researched.profile() == AdaptationProfile.FIRE
                            && researched.analysisReason().equals("learned.research"),
                    "The analyzer must use the recorded category of the actual attack ahead of the analogy");
        } finally {
            LearningController.forget(exact);
            LearningController.forget(control);
            SmartAttackAnalyzer.forget(exact);
            SmartAttackAnalyzer.forget(control);
            CombatObserver.forget(exact);
            CombatObserver.forget(control);
        }
        h.succeed();
    }

    private static void freezeMemory(ServerPlayer player) {
        var saved = new CompoundTag();
        saved.putString("Mode", LearningMode.FROZEN.name());
        player.getPersistentData().put(AdaptationWheel.MOD_ID + "_learning", saved);
        LearningController.memory(player);
    }

    private static ServerPlayer player(GameTestHelper h) {
        var level = h.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "PriorityQA"));
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return player;
    }

    @GameTest(template = "empty", batch = "analyzer_research_priority")
    public static void timingCorrectionSurvivesLegacyAndCurrentNbt(GameTestHelper h) {
        var player = player(h);
        var state = AdaptationEvents.state(player);
        state.applyAnalysis(ATTACK, new AdaptationAnalysis.Decision(AdaptationProfile.MAGIC,
                StageDurations.seconds(31, 65, 99, 133, 167), 40, "name.hint", 1, AdaptationAnalysis.Memory.EMPTY, true));
        state.hit(ATTACK, false);
        for (int tick = 0; tick < 115; tick++) state.tick();
        state.setManualCategory(ATTACK, AdaptationProfile.ELECTRIC);
        AdaptationEvents.save(player);
        var restored = AdaptationEvents.loadState(player);
        h.assertTrue(restored.snapshot(ATTACK).duration() == 388, "Saved electric budget must be 388 ticks");
        restored.setManualCategory(ATTACK, null);
        var after = restored.snapshot(ATTACK);
        h.assertTrue(after.duration() == 620 && Math.abs(after.work() - 115) < 1E-7,
                "Canceling must recover the exact pre-correction budget and work from NBT");
        var row = player.getPersistentData().getCompound(AdaptationWheel.MOD_ID)
                .getList("Entries", net.minecraft.nbt.Tag.TAG_COMPOUND).getCompound(0);
        row.remove("AnalysisAnchorProfile");
        row.remove("AnalysisAnchorTicks");
        h.assertTrue(AdaptationEvents.loadState(player).snapshot(ATTACK).duration() == 388,
                "Old save rows still use their stored timing in the selected category");
        h.succeed();
    }

    private static void loadAnalogies(ServerPlayer player) {
        var rows = new ListTag();
        for (int i = 0; i < 3; i++) {
            var row = new CompoundTag();
            row.putString("Key", "damage:priority_test:other_" + i);
            row.putString("Owner", "minecraft:zombie");
            row.putString("Profile", AdaptationProfile.COLD.name());
            rows.add(row);
        }
        var saved = new CompoundTag();
        saved.put("LearnedPatterns", rows);
        player.getPersistentData().put(AdaptationWheel.MOD_ID, saved);
        SmartAttackAnalyzer.forget(player);
    }
}
