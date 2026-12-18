package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.CombatObserver;
import ru.pasha.adaptationwheel.server.DamageCategories;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
@Mod.EventBusSubscriber(modid = AdaptationWheel.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class EffectAndProjectileGameTests {
    private static final String WEAKNESS = "effect:minecraft:weakness";
    private static final String HARM = "effect:minecraft:instant_damage";
    private static final String ARROWS = "damage:minecraft:arrow";
    private static final String OLD_MUTANT_ARROW = "attack:mutantmonsters:dynamic_projectile/mutant_arrow";
    private static final ResourceLocation MUTANT_ARROW = new ResourceLocation("mutantmonsters", "mutant_arrow");

    @SubscribeEvent
    public static void registerMutantArrowFixture(RegisterEvent event) {
        if (!ModList.get().isLoaded("mutantmonsters")) {
            event.register(ForgeRegistries.Keys.ENTITY_TYPES, helper -> helper.register(MUTANT_ARROW,
                    EntityType.Builder.<Arrow>of(Arrow::new, MobCategory.MISC).sized(.5F, .5F).build(MUTANT_ARROW.toString())));
        }
    }

    @GameTest(template = "empty")
    public static void rejectedWeaknessDoesNotAccelerateOrShortenAgain(GameTestHelper h) {
        var p = player(h);
        var state = AdaptationEvents.state(p);
        state.setStage(WEAKNESS, 3, AdaptationProfile.EFFECT);
        h.assertTrue(p.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 1200)), "First weakness accepted");
        end(p);
        int duration = p.getEffect(MobEffects.WEAKNESS).getDuration();
        var first = state.snapshot(WEAKNESS);
        h.assertTrue(duration < 1200 && duration > 100 && first.hits() == 0, "One shortened exposure");
        h.assertTrue(!p.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 100)), "Shorter refresh rejected");
        end(p);
        var next = state.snapshot(WEAKNESS);
        h.assertTrue(p.getEffect(MobEffects.WEAKNESS).getDuration() == duration
                        && next.hits() == 0 && next.speed() == first.speed(),
                "Rejected refresh preserves the active duration and speed");
        h.assertTrue(p.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 1200)), "Longer refresh accepted");
        end(p);
        h.assertTrue(state.snapshot(WEAKNESS).hits() == 1 && p.getEffect(MobEffects.WEAKNESS).getDuration() == duration,
                "Accepted extension earns exactly one hit and is shortened once");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "causal_combat_receipts")
    public static void rejectedDoseDoesNotTeachTheProjectile(GameTestHelper h) {
        var p = player(h);
        var shooter = EntityType.SKELETON.create(h.getLevel());
        var arrow = EntityType.ARROW.create(h.getLevel());
        arrow.setOwner(shooter);
        var impact = p.damageSources().arrow(arrow, shooter);
        String poison = "effect:minecraft:poison";
        h.assertTrue(p.addEffect(new MobEffectInstance(MobEffects.POISON, 600, 1)), "Poison II must be active");
        var before = CombatObserver.knowledge(p).summary(poison);
        damage(p, impact);
        h.assertTrue(!p.addEffect(new MobEffectInstance(MobEffects.POISON, 40), arrow), "Vanilla rejects short Poison I");
        h.assertTrue(CombatObserver.knowledge(p).summary(poison).equals(before)
                        && CombatObserver.attributedProfile(p, ARROWS, impact) == null,
                "The rejected dose must create neither a debuff observation nor projectile evidence");
        h.assertTrue(p.addEffect(new MobEffectInstance(MobEffects.POISON, 800, 1), arrow), "Vanilla accepts the extension");
        h.assertTrue(CombatObserver.attributedProfile(p, ARROWS, impact) == DamageCategories.effectProfile(MobEffects.POISON),
                "A genuine accepted extension with an explicit projectile source must count");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "causal_combat_receipts")
    public static void tippedArrowTeachesOnlyItsOwnContact(GameTestHelper h) {
        var p = player(h);
        var shooter = EntityType.SKELETON.create(h.getLevel());
        var plain = EntityType.ARROW.create(h.getLevel());
        plain.setOwner(shooter);
        var plainImpact = p.damageSources().arrow(plain, shooter);
        damage(p, plainImpact);

        h.assertTrue(p.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 200), shooter),
                "An unrelated effect can apply from the same shooter");
        h.assertTrue(CombatObserver.attributedProfile(p, ARROWS, plainImpact) == null,
                "The shooter alone cannot identify the carrier of an effect");

        var tipped = new Arrow(EntityType.ARROW, h.getLevel()) {
            void hit(ServerPlayer target) {
                super.onHitEntity(new EntityHitResult(target));
            }
        };
        tipped.setOwner(shooter);
        tipped.setDeltaMovement(1, 0, 0);
        tipped.addEffect(new MobEffectInstance(MobEffects.POISON, 200));
        resetHealth(p);
        tipped.hit(p);
        h.assertTrue(p.getHealth() < 20 && p.hasEffect(MobEffects.POISON), "Native tipped arrow must hit and apply poison");
        var tippedImpact = p.damageSources().arrow(tipped, shooter);
        h.assertTrue(CombatObserver.attributedProfile(p, ARROWS, tippedImpact)
                        == DamageCategories.effectProfile(MobEffects.POISON)
                        && CombatObserver.attributedProfile(p, ARROWS, plainImpact) == null,
                "Only the tipped arrow earns poison evidence, even when both arrows share one adaptation key");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "causal_combat_receipts")
    public static void observerCreditsTheWinningProtectionRow(GameTestHelper h) {
        var p = player(h);
        var shooter = EntityType.SKELETON.create(h.getLevel());
        var mutant = (AbstractArrow) ForgeRegistries.ENTITY_TYPES.getValue(MUTANT_ARROW).create(h.getLevel());
        mutant.setOwner(shooter);
        var impact = p.damageSources().arrow(mutant, shooter);
        AdaptationEvents.state(p).setStage(ARROWS, 4, AdaptationProfile.PROJECTILE);
        var foreign = new LivingAttackEvent(p, impact, 2);
        foreign.setCanceled(true);
        MinecraftForge.EVENT_BUS.post(foreign);
        end(p);
        var facts = CombatObserver.knowledge(p);
        h.assertTrue(facts.summary(ARROWS).verified() == 0 && facts.summary(OLD_MUTANT_ARROW).verified() == 0,
                "A foreign cancellation must not verify either adaptation");

        h.assertTrue(damage(p, impact) == 0, "Stage IV of the shared arrow row must really block this hit");
        h.assertTrue(facts.summary(ARROWS).verified() == 1 && facts.summary(OLD_MUTANT_ARROW).verified() == 0
                        && facts.summary(OLD_MUTANT_ARROW).variants() > 0,
                "The observer keeps the mutant-arrow contact but verifies only the adaptation that blocked it");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void consumedAndThrownHarmingUseTheSameProtection(GameTestHelper h) {
        var p = player(h);
        var state = AdaptationEvents.state(p);
        boolean previous = p.server.isPvpAllowed();
        try {
            p.server.setPvpAllowed(true);
            drink(p);
            h.assertTrue(p.getHealth() == 14 && state.snapshot(HARM) != null
                            && state.snapshot("damage:minecraft:indirect_magic") == null,
                    "Unprotected Harming I deals six damage and starts the instant damage row");
            state.setStage(HARM, 1, AdaptationProfile.MAGIC);
            drink(p);
            h.assertTrue(Math.abs(p.getHealth() - 15.2F) < .001F, "Stage I reduces the potion's damage by 20 percent");
            state.setStage(HARM, 4, AdaptationProfile.MAGIC);
            drink(p);
            h.assertTrue(p.getHealth() == 20, "Stage IV blocks consumed Harming I");
            resetHealth(p);
            MobEffects.HARM.applyInstantenousEffect(EntityType.POTION.create(h.getLevel()), null, p, 0, 1);
            h.assertTrue(p.getHealth() == 20, "Stage IV also blocks a splash dose");
            h.assertTrue(damage(p, p.damageSources().indirectMagic(p, p)) == 2,
                    "Other self-attributed indirect magic remains independent");
        } finally {
            p.server.setPvpAllowed(previous);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void onlyTheBossArrowResumesPausedExistence(GameTestHelper h) {
        var p = player(h);
        var state = AdaptationEvents.state(p);
        var boss = EntityType.SKELETON.create(h.getLevel());
        boss.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
        boss.setHealth(100);
        var arrow = EntityType.ARROW.create(h.getLevel());
        arrow.setOwner(boss);
        var impact = p.damageSources().arrow(arrow, boss);
        String species = DamageCategories.forEntity(boss);
        h.assertTrue(damage(p, impact) == 2 && state.snapshot(species).boss(), "First arrow identifies the boss");
        state.setStage(species, 4, AdaptationProfile.PHYSICAL);
        state.setStage(ARROWS, 4, AdaptationProfile.PROJECTILE);
        state.hit(species, true);
        AdaptationEvents.confirmDeath(p);
        h.assertTrue(!state.snapshot(species).running(), "Death paused stage V");
        var ordinary = EntityType.SKELETON.create(h.getLevel());
        var otherArrow = EntityType.ARROW.create(h.getLevel());
        otherArrow.setOwner(ordinary);
        h.assertTrue(damage(p, p.damageSources().arrow(otherArrow, ordinary)) == 0 && !state.snapshot(species).running(),
                "An ordinary skeleton's blocked arrow leaves V paused");
        h.assertTrue(damage(p, impact) == 0 && state.snapshot(species).running(),
                "The boss's blocked arrow resumes V");
        h.assertTrue(damage(p, impact) == 0 && state.snapshot(species).hits() == 0,
                "A second blocked arrow grants no speed bonus");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void mutantArrowUsingVanillaDamageSharesArrowProgress(GameTestHelper h) {
        var p = player(h);
        var state = AdaptationEvents.state(p);
        var shooter = EntityType.SKELETON.create(h.getLevel());
        var mutant = (AbstractArrow) ForgeRegistries.ENTITY_TYPES.getValue(MUTANT_ARROW).create(h.getLevel());
        mutant.setOwner(shooter);
        var source = p.damageSources().arrow(mutant, shooter);
        h.assertTrue(damage(p, source) == 2 && state.snapshot(ARROWS) != null && state.snapshot(OLD_MUTANT_ARROW) == null,
                "The audited projectile's vanilla arrow impact starts the shared row");
        state.setStage(ARROWS, 4, AdaptationProfile.PROJECTILE);
        h.assertTrue(damage(p, source) == 0 && damage(p, p.damageSources().arrow(EntityType.ARROW.create(h.getLevel()), shooter)) == 0,
                "Both arrow identities are blocked at stage IV");
        state.setStage(ARROWS, 1, AdaptationProfile.PROJECTILE);
        state.setStage(OLD_MUTANT_ARROW, 3, AdaptationProfile.PROJECTILE);
        AdaptationEvents.save(p);
        var restored = AdaptationEvents.loadState(p);
        h.assertTrue(restored.stage(ARROWS) == 3 && restored.snapshot(OLD_MUTANT_ARROW) == null,
                "Existing mutant-arrow progress merges into the shared row on load");
        h.succeed();
    }

    private static ServerPlayer player(GameTestHelper h) {
        var level = h.getLevel();
        var p = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "ContactTest"));
        p.connection = new ServerGamePacketListenerImpl(p.server, new Connection(PacketFlow.SERVERBOUND), p);
        for (int tick = 0; tick < 60; tick++) p.tick();
        p.setPos(0, 100, 0);
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return p;
    }

    private static void end(ServerPlayer p) {
        p.tickCount++;
        AdaptationEvents.onTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, p));
    }

    private static void resetHealth(ServerPlayer p) {
        p.setHealth(20);
        p.invulnerableTime = 0;
    }

    private static float damage(ServerPlayer p, DamageSource source) {
        resetHealth(p);
        p.hurt(source, 2);
        float lost = 20 - p.getHealth();
        end(p);
        return lost;
    }

    private static void drink(ServerPlayer p) {
        resetHealth(p);
        PotionUtils.setPotion(new ItemStack(Items.POTION), Potions.HARMING).finishUsingItem(p.level(), p);
        end(p);
    }
}
