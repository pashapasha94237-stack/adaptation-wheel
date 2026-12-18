package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.EvokerFangs;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.server.AdaptationEvents;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OwnerlessFangGameTests {
    private static final String HARM = "effect:minecraft:instant_damage";
    private static final String POISON = "effect:minecraft:poison";
    private static final String INDIRECT_MAGIC = "damage:minecraft:indirect_magic";

    @GameTest(template = "empty")
    public static void ownerlessFangsIgnoreHarmingMastery(GameTestHelper h) {
        var player = player(h);
        var state = AdaptationEvents.state(player);
        state.setStage(HARM, 4, AdaptationProfile.MAGIC);

        float lost = bite(h, player, null);
        h.assertTrue(lost == 6, "Harming IV must not reduce the six damage from ownerless fangs, got " + lost);
        end(player);
        var source = player.getLastDamageSource();
        h.assertTrue(source != null && source.is(DamageTypes.MAGIC) && source.getEntity() == null
                        && source.getDirectEntity() == null && source.getSourcePosition() == null,
                "The ownerless hit keeps vanilla's magic type and unattributed combat behavior");
        h.assertTrue(state.snapshot(INDIRECT_MAGIC) != null, "Ownerless fangs teach the magic attack row");

        resetHealth(player);
        var potion = EntityType.POTION.create(h.getLevel());
        MobEffects.HARM.applyInstantenousEffect(potion, null, player, 0, 1);
        h.assertTrue(player.getHealth() == 20, "Real splash Harming still uses Harming IV");
        state.setStage(INDIRECT_MAGIC, 4, AdaptationProfile.MAGIC);
        h.assertTrue(bite(h, player, null) == 0, "Indirect magic IV blocks ownerless fangs");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void ownerlessFangsIgnorePoisonMasteryDuringPoison(GameTestHelper h) {
        var player = player(h);
        h.assertTrue(player.addEffect(new MobEffectInstance(MobEffects.POISON, 200)), "Poison is active before mastery");
        MobEffects.POISON.applyEffectTick(player, 0);
        h.assertTrue(player.getHealth() == 19, "Without mastery the vanilla Poison tick deals one damage");
        var state = AdaptationEvents.state(player);
        state.setStage(POISON, 4, AdaptationProfile.POISON);

        h.assertTrue(player.hasEffect(MobEffects.POISON), "The fang strikes while Poison is still active");
        float lost = bite(h, player, null);
        h.assertTrue(lost == 6, "Poison IV must not reduce the six damage from ownerless fangs, got " + lost);

        // Check the real damage tick before the end-of-tick cleanup removes the mastered effect.
        h.assertTrue(player.hasEffect(MobEffects.POISON), "Poison is still active for the vanilla damage tick");
        resetHealth(player);
        MobEffects.POISON.applyEffectTick(player, 0);
        h.assertTrue(player.getHealth() == 20, "Poison IV still blocks a real Poison damage tick");
        end(player);
        h.assertTrue(state.snapshot(INDIRECT_MAGIC) != null && state.snapshot(HARM) == null,
                "A fang teaches the magic attack and does not create a Harming row");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void ownedFangsKeepEvokerAndIndirectMagicAttribution(GameTestHelper h) {
        var player = player(h);
        var state = AdaptationEvents.state(player);
        var evoker = EntityType.EVOKER.create(h.getLevel());

        float baseline = bite(h, player, evoker);
        h.assertTrue(baseline > 0, "A vanilla fang with an evoker deals damage");
        end(player);
        state.setStage(HARM, 4, AdaptationProfile.MAGIC);
        float lost = bite(h, player, evoker);
        h.assertTrue(lost == baseline, "Owned fangs deal their usual damage through Harming IV, got " + lost);
        end(player);
        var source = player.getLastDamageSource();
        h.assertTrue(source != null && source.is(DamageTypes.INDIRECT_MAGIC) && source.getEntity() == evoker
                        && source.getDirectEntity() instanceof EvokerFangs,
                "Owned fangs keep the evoker as attacker and the fang as the direct entity");
        h.assertTrue(state.snapshot("mob:minecraft:evoker") != null && state.snapshot(INDIRECT_MAGIC) != null,
                "Owned fangs teach both the evoker and the magic attack");

        state.setStage(INDIRECT_MAGIC, 4, AdaptationProfile.MAGIC);
        h.assertTrue(bite(h, player, evoker) == 0, "Indirect magic IV still blocks owned fangs");
        h.succeed();
    }

    private static ServerPlayer player(GameTestHelper h) {
        var level = h.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "FangTest"));
        player.connection = new ServerGamePacketListenerImpl(player.server, new Connection(PacketFlow.SERVERBOUND), player);
        for (int tick = 0; tick < 60; tick++) player.tick();
        var pos = h.absolutePos(new BlockPos(1, 0, 1)).atY(level.getMaxBuildHeight() - 16);
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return player;
    }

    private static float bite(GameTestHelper h, ServerPlayer player, LivingEntity owner) {
        resetHealth(player);
        var level = player.serverLevel();
        var fang = new EvokerFangs(level, player.getX(), player.getY(), player.getZ(), 0, 0, owner);
        // The entity's normal tick queries the level for its victims on the eighth tick.
        level.addNewPlayer(player);
        try {
            h.assertTrue(level.getEntitiesOfClass(LivingEntity.class, fang.getBoundingBox().inflate(0.2, 0, 0.2))
                    .contains(player), "The player must be in the fang's attack volume");
            for (int tick = 0; tick < 8; tick++) fang.tick();
            return 20 - player.getHealth();
        } finally {
            // A fixture can take another hit after leaving the spatial index.
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            player.revive();
        }
    }

    private static void end(ServerPlayer player) {
        player.tickCount++;
        AdaptationEvents.onTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
    }

    private static void resetHealth(ServerPlayer player) {
        player.setHealth(20);
        player.invulnerableTime = 0;
    }
}
