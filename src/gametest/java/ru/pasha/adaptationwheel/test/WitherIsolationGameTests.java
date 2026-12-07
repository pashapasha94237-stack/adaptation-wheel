package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationAnalysis;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.StageDurations;
import ru.pasha.adaptationwheel.server.AdaptationEvents;

import java.util.Map;
import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WitherIsolationGameTests {
    private static final String EFFECT = "effect:minecraft:wither";
    private static final String BOSS = "mob:minecraft:wither";
    private static final String SKULL = "damage:minecraft:wither_skull";
    private static final AdaptationProfile MAGIC = AdaptationProfile.MAGIC;

    @GameTest(template = "empty")
    public static void witherRoseTicksDoNotAccelerateAnEncounteredBoss(GameTestHelper helper) {
        var player = player(helper);
        var state = AdaptationEvents.state(player);
        touchRose(player);
        helper.assertTrue(player.hasEffect(MobEffects.WITHER), "A vanilla wither rose applied its debuff");
        helper.assertTrue(witherTick(player) > 0, "The rose debuff initially damages the player");
        helper.assertTrue(state.snapshot(EFFECT) != null && state.snapshot(BOSS) == null && state.snapshot(SKULL) == null,
                "The rose starts only its effect row");

        var boss = EntityType.WITHER.create(helper.getLevel());
        var skull = EntityType.WITHER_SKULL.create(helper.getLevel());
        skull.setOwner(boss);
        var impact = player.damageSources().witherSkull(skull, boss);
        helper.assertTrue(damage(player, impact) > 0, "The native skull impact damages the player");
        var bossBefore = state.snapshot(BOSS);
        var skullBefore = state.snapshot(SKULL);
        var effectBefore = state.snapshot(EFFECT);
        helper.assertTrue(bossBefore != null && bossBefore.boss() && skullBefore != null && !skullBefore.boss(),
                "The skull impact starts both the boss adaptation and its own attack adaptation");

        helper.assertTrue(witherTick(player) > 0, "The lingering effect still ticks after the skull impact");
        var bossAfter = state.snapshot(BOSS);
        var skullAfter = state.snapshot(SKULL);
        helper.assertTrue(state.snapshot(EFFECT).hits() == effectBefore.hits() + 1,
                "Only the effect row receives the repeat hit");
        helper.assertTrue(bossAfter.hits() == bossBefore.hits() && skullAfter.hits() == skullBefore.hits()
                        && bossAfter.analysisObservations() == bossBefore.analysisObservations()
                        && skullAfter.analysisObservations() == skullBefore.analysisObservations(),
                "The tick supplies no repeat-hit boost or evidence for the Wither or its skull");
        helper.assertTrue(damage(player, impact) > 0
                        && state.snapshot(BOSS).hits() == bossAfter.hits() + 1
                        && state.snapshot(SKULL).hits() == skullAfter.hits() + 1,
                "A second real skull impact still accelerates both rows");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void masteredRoseEffectDoesNotBlockBossDamage(GameTestHelper helper) {
        var player = player(helper);
        var state = AdaptationEvents.state(player);
        var boss = EntityType.WITHER.create(helper.getLevel());
        var skull = EntityType.WITHER_SKULL.create(helper.getLevel());
        skull.setOwner(boss);
        var sources = player.damageSources();
        var directWither = new DamageSource(sources.wither().typeHolder(), boss);
        var impact = sources.witherSkull(skull, boss);
        state.setStage(EFFECT, 4, MAGIC);
        touchRose(player);
        helper.assertTrue(!player.hasEffect(MobEffects.WITHER) && witherTick(player) == 0,
                "The mastered effect blocks the rose application and an unattributed wither tick");
        helper.assertTrue(damage(player, directWither) > 0 && damage(player, sources.mobAttack(boss)) > 0,
                "The effect grants no protection against damage delivered by the Wither");
        helper.assertTrue(damage(player, impact) > 0 && damage(player, sources.explosion(skull, boss)) > 0,
                "The effect grants no protection against the skull impact or explosion");
        state.setStage(SKULL, 4, MAGIC);
        helper.assertTrue(damage(player, impact) == 0 && damage(player, directWither) > 0,
                "Mastering the skull protects from the impact independently of direct boss damage");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void legacyWitherProgressKeepsSeparateMitigationAndSpeed(GameTestHelper helper) {
        var original = player(helper);
        var originalState = AdaptationEvents.state(original);
        originalState.setStage("damage:minecraft:wither", 4, MAGIC);
        originalState.setStage(EFFECT, 2, MAGIC);
        originalState.setStage(BOSS, 2, MAGIC);
        originalState.setStage(SKULL, 1, MAGIC);
        AdaptationEvents.save(original);

        var saved = original.getPersistentData().getCompound(AdaptationWheel.MOD_ID).copy();
        var player = player(helper, saved);
        var state = AdaptationEvents.state(player);
        helper.assertTrue(state.stage(EFFECT) == 4 && state.snapshot("damage:minecraft:wither") == null,
                "The old damage alias merges only into the effect row, keeping the better stage");
        helper.assertTrue(state.stage(BOSS) == 2 && state.stage(SKULL) == 1,
                "Loading keeps the separately earned boss and skull stages");

        var decision = new AdaptationAnalysis.Decision(MAGIC, StageDurations.defaults(MAGIC), 80,
                "registry.magic", 1, AdaptationAnalysis.Memory.EMPTY, true);
        String otherMagic = "damage:adaptationwheel:test_magic";
        for (String key : new String[]{BOSS, SKULL, otherMagic}) {
            state.applyAnalysis(key, decision);
            state.hit(key, key.equals(BOSS), MAGIC);
        }
        helper.assertTrue(state.mastered(MAGIC, BOSS) == 0 && state.mastered(MAGIC, SKULL) == 0,
                "The mastered legacy effect does not count as boss or skull experience");
        helper.assertTrue(state.experiencePercent(BOSS) == 0 && state.experiencePercent(SKULL) == 0
                        && state.experiencePercents().equals(Map.of(otherMagic, 5)),
                "The single-row and bulk experience calculations keep the same isolation");
        state.tick();
        helper.assertTrue(state.snapshot(BOSS).work() == 1 && state.snapshot(SKULL).work() == 1
                        && Math.abs(state.snapshot(otherMagic).work() - 1.05) < 1e-8,
                "Only an unrelated magic row receives the usual five percent experience bonus");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void blockedWitherSkullCanResumeExistenceButRoseCannot(GameTestHelper helper) {
        var player = player(helper);
        var state = AdaptationEvents.state(player);
        var boss = EntityType.WITHER.create(helper.getLevel());
        var skull = EntityType.WITHER_SKULL.create(helper.getLevel());
        skull.setOwner(boss);
        var impact = player.damageSources().witherSkull(skull, boss);
        helper.assertTrue(damage(player, impact) > 0 && state.snapshot(BOSS).boss(),
                "The Wither was encountered through an actual skull impact");
        state.setStage(BOSS, 4, MAGIC);
        state.setStage(SKULL, 4, MAGIC);
        state.hit(BOSS, true, MAGIC);
        AdaptationEvents.confirmDeath(player);
        touchRose(player);
        helper.assertTrue(witherTick(player) > 0 && !state.snapshot(BOSS).running(),
                "The rose still hurts and cannot resume the finished fourth stage of the boss");

        helper.assertTrue(damage(player, impact) == 0 && state.snapshot(BOSS).running() && state.snapshot(BOSS).boss(),
                "A real blocked skull impact resumes stage V even when the skull's own row blocks it");
        helper.succeed();
    }

    private static ServerPlayer player(GameTestHelper helper) {
        return player(helper, null);
    }

    private static ServerPlayer player(GameTestHelper helper, CompoundTag saved) {
        var level = helper.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "WitherTest"));
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player);
        if (saved != null) player.getPersistentData().put(AdaptationWheel.MOD_ID, saved);
        for (int tick = 0; tick < 60; tick++) player.tick();
        player.setPos(0, 100, 0);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return player;
    }

    private static void touchRose(ServerPlayer player) {
        var rose = Blocks.WITHER_ROSE.defaultBlockState();
        rose.entityInside(player.level(), player.blockPosition(), player);
    }

    private static float witherTick(ServerPlayer player) {
        resetDamage(player);
        MobEffects.WITHER.applyEffectTick(player, 0);
        return finishDamage(player);
    }

    private static float damage(ServerPlayer player, DamageSource source) {
        resetDamage(player);
        player.hurt(source, 2);
        return finishDamage(player);
    }

    private static void resetDamage(ServerPlayer player) {
        player.invulnerableTime = 0;
        player.setHealth(20);
    }

    private static float finishDamage(ServerPlayer player) {
        float lost = 20 - player.getHealth();
        player.tickCount++;
        MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
        return lost;
    }
}
