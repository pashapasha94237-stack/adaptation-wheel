package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.LearningMode;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.CombatObserver;
import ru.pasha.adaptationwheel.server.LearningController;
import ru.pasha.adaptationwheel.server.LearningGameTestConfig;
import ru.pasha.adaptationwheel.server.SmartAttackAnalyzer;
import ru.pasha.adaptationwheel.server.WorldStudy;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LearningRegressionGameTests {
    private static final String MAGIC = "damage:minecraft:magic";
    private static final String HARM = "effect:minecraft:instant_damage";
    private static final String INDIRECT = "damage:minecraft:indirect_magic";
    private static final String CACTUS = "damage:minecraft:cactus";

    @GameTest(template = "empty", batch = "learning_4525")
    public static void resetStartsFreshProtectionChecks(GameTestHelper h) {
        isolated(() -> {
            var p = wearer(h, "ResetCard");
            AdaptationEvents.state(p).setStage(CACTUS, 4, null);
            h.assertTrue(cactus(p) == 0, "Stage IV must actually block the first cactus hit");
            endTick(p);
            h.assertTrue(SmartAttackAnalyzer.info(p, CACTUS).insight().verified() > 0,
                    "The saved card must start with a successful immunity check");
            AdaptationEvents.save(p);
            int result = p.server.getCommands().performPrefixedCommand(
                    p.createCommandSourceStack().withPermission(0), "adaptation reset");
            h.assertTrue(result == 1 && AdaptationEvents.loadState(p).snapshot(CACTUS) == null,
                    "Owner reset must remove the old cactus row");
            h.assertTrue(cactus(p) == 2, "The first post-reset hit must deal its full 2 HP");
            endTick(p);
            var fresh = AdaptationEvents.state(p).snapshot(CACTUS);
            var card = SmartAttackAnalyzer.info(p, CACTUS);
            h.assertTrue(fresh != null && fresh.stage() == 0 && fresh.running() && card.present()
                            && card.insight().verified() == 0, "The new card inherited a pre-reset immunity check");
            AdaptationEvents.save(p);
            CombatObserver.forget(p);
            h.assertTrue(SmartAttackAnalyzer.info(p, CACTUS).insight().verified() == 0,
                    "Reloading the saved combat statistics brought back a pre-reset check");
            AdaptationEvents.state(p).setStage(CACTUS, 4, null);
            h.assertTrue(cactus(p) == 0, "Earning protection again must block the next hit");
            endTick(p);
            h.assertTrue(SmartAttackAnalyzer.info(p, CACTUS).insight().verified() == 1,
                    "The first successful check of the new card must count once");
        });
        h.succeed();
    }

    @GameTest(template = "empty", batch = "learning_4525")
    public static void oneSplashRecordsOneObservation(GameTestHelper h) {
        isolated(() -> {
            var p = wearer(h, "PotionLearning");
            AdaptationEvents.state(p).setCategoryEnabled(AdaptationProfile.DARK_KEY, false, AdaptationProfile.DARKNESS);
            LearningController.setMode(p, LearningMode.ADAPTIVE);
            var before = LearningController.status(p);
            var fact = LearningController.memory(p).fact(HARM);
            h.assertTrue(before.pretrained() ? fact != null && fact.source().startsWith("seed:") : fact == null,
                    "The fixture must exercise the bundled potion hint in the trained build only");
            float health = p.getHealth();
            MobEffects.HARM.applyInstantenousEffect(EntityType.POTION.create(h.getLevel()), null, p, 0, 1.0);
            h.assertTrue(health - p.getHealth() == 6, "One full-strength splash of Harming I must deal 6 HP");
            endTick(p);
            checkPotionReceipt(h, p, before.observations());
            LearningController.checkpoint(p, true);
            var snapshot = p.saveWithoutId(new CompoundTag());
            LearningController.forget(p);
            p.load(snapshot);
            checkPotionReceipt(h, p, before.observations());
        });
        h.succeed();
    }

    private static void checkPotionReceipt(GameTestHelper h, ServerPlayer p, int before) {
        var model = LearningController.memory(p);
        var rows = model.samples().stream().filter(s -> s.context().key().equals(INDIRECT)
                || s.context().key().equals(HARM)).toList();
        h.assertTrue(LearningController.status(p).observations() == before + 1 && rows.size() == 1
                        && rows.get(0).context().key().equals(INDIRECT) && rows.get(0).observations() == 1
                        && rows.get(0).meanRaw() == 6 && rows.get(0).meanActual() == 6,
                "Expected one measured indirect_magic receipt, got " + rows);
    }

    @GameTest(template = "empty", batch = "learning_4525", timeoutTicks = 400)
    public static void researchResumesOnlyOutstandingDefinitions(GameTestHelper h) {
        var p = wearer(h, "ResearchCursor");
        isolated(() -> LearningController.setMode(p, LearningMode.RESEARCH));
        h.startSequence().thenWaitUntil(() -> isolated(() -> {
            studyTick(p);
            var s = LearningController.status(p);
            h.assertTrue(s.inspected() > 0 && s.inspected() < s.total(), "Waiting for a partial scan");
        })).thenExecute(() -> isolated(() -> {
            int partial = WorldStudy.inspected(p);
            LearningController.setMode(p, LearningMode.FROZEN);
            studyTick(p);
            LearningController.checkpoint(p, true);
            LearningController.forget(p);
            LearningController.setMode(p, LearningMode.RESEARCH);
            h.assertTrue(WorldStudy.inspected(p) == partial, "Pausing a partial scan lost its cursor");
        })).thenWaitUntil(() -> isolated(() -> {
            studyTick(p);
            h.assertTrue(WorldStudy.complete(p), "Waiting for the initial registry scan");
        })).thenExecute(() -> isolated(() -> {
            var before = LearningController.status(p);
            LearningController.setMode(p, LearningMode.FROZEN);
            WorldStudy.tagsUpdated(new TagsUpdatedEvent(p.level().registryAccess(), false, true));
            LearningController.setMode(p, LearningMode.RESEARCH);
            var resumed = LearningController.status(p);
            h.assertTrue(before.inspected() == before.total() && before.learnedFacts() > 0
                            && before.equals(resumed) && !resumed.scanning(),
                    "Identical definitions must stay fully inspected after pause, reload and resume");
            LearningController.checkpoint(p, true);
            LearningController.forget(p);
            h.assertTrue(before.equals(LearningController.status(p)), "An unchanged checkpoint needs no repeat scan");

            // Change one row in the saved comparison baseline, without editing tags shared by other tests.
            var saved = p.getPersistentData().getCompound(AdaptationWheel.MOD_ID + "_learning")
                    .getCompound(before.pretrained() ? "trained" : "untrained");
            h.assertTrue(saved.getCompound("Definitions").contains(MAGIC), "Missing damage baseline");
            saved.getCompound("Definitions").putString(MAGIC, "previous-magic-tags");
            saved.putString("Fingerprint", "previous-registry");
            LearningController.forget(p);
            var changed = LearningController.status(p);
            h.assertTrue(changed.total() == before.total() && changed.inspected() == changed.total() - 1
                            && changed.scanning(), "Only the modified damage definition should need inspection");
            var model = LearningController.memory(p);
            var fact = model.fact(MAGIC);
            h.assertTrue(fact == null || !fact.source().startsWith("world:"), "Stale registry fact survived validation");
            var effect = model.fact(HARM);
            h.assertTrue(effect != null && effect.source().startsWith("world:"),
                    "The unchanged effect that shares the protection key must keep its own registry fact");
        })).thenWaitUntil(() -> isolated(() -> {
            studyTick(p);
            h.assertTrue(WorldStudy.complete(p), "Waiting for the single changed definition");
            var fact = LearningController.memory(p).fact(MAGIC);
            h.assertTrue(fact != null && fact.profile() == AdaptationProfile.MAGIC && fact.source().startsWith("world:"),
                    "Rescanning the changed definition must relearn the current registry fact");
        })).thenSucceed();
    }

    private static float cactus(ServerPlayer p) {
        float before = p.getHealth();
        p.invulnerableTime = 0;
        p.hurt(p.damageSources().cactus(), 2);
        return before - p.getHealth();
    }

    private static void endTick(ServerPlayer p) {
        p.tickCount++;
        AdaptationEvents.onTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, p));
    }

    private static void studyTick(ServerPlayer p) {
        p.tickCount = 20;
        WorldStudy.playerTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, p));
    }

    private static ServerPlayer wearer(GameTestHelper h, String name) {
        var level = h.getLevel();
        var p = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
        var sink = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        p.connection = new ServerGamePacketListenerImpl(level.getServer(), sink, p);
        for (int i = 0; i < 60; i++) p.tick();
        var pos = h.absolutePos(new BlockPos(1, 4, 1));
        p.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        p.setHealth(p.getMaxHealth());
        p.invulnerableTime = 0;
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return p;
    }

    private static void isolated(Runnable action) {
        try (var config = new LearningGameTestConfig()) {
            LearningConfig.SHARE_ACROSS_WORLDS.set(false);
            LearningConfig.DEEP_REVIEW.set(false);
            LearningConfig.NEURAL_ENABLED.set(false);
            LearningConfig.ALLOW_PLAYER_MODE.set(true);
            LearningConfig.STUDY_PER_SECOND.set(4);
            action.run();
        }
    }
}
