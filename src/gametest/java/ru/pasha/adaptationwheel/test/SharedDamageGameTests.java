package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.DamageCategories;

import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
@Mod.EventBusSubscriber(modid = AdaptationWheel.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SharedDamageGameTests {
    private static final String FIRE = "damage:minecraft:lava";
    private static final String SUFFOCATION = "damage:minecraft:drown";
    private static final String FALLING_BLOCK = "damage:minecraft:falling_block";
    private static final String FALL = "damage:minecraft:fall";
    private static final String PLANTS = "damage:minecraft:cactus";
    private static final String THORNS = "damage:minecraft:thorns";
    private static final String ARROWS = "damage:minecraft:arrow";
    private static final String EXPLOSION = "damage:minecraft:explosion";
    private static final ResourceLocation TEST_PROJECTILE = new ResourceLocation("adaptationwheel", "test_special_arrow");
    private static final ResourceLocation BOLT_DAMAGE = new ResourceLocation("spartanweaponry", "armor_piercing_bolt");
    private static EntityType<Arrow> specialArrow;

    @SubscribeEvent
    public static void registerSharedDamageFixture(RegisterEvent event) {
        event.register(ForgeRegistries.Keys.ENTITY_TYPES, helper -> {
            specialArrow = EntityType.Builder.<Arrow>of(Arrow::new, MobCategory.MISC)
                    .sized(.5F, .5F).build(TEST_PROJECTILE.toString());
            helper.register(TEST_PROJECTILE, specialArrow);
        });
    }

    @GameTest(template = "empty")
    public static void fallingAndHittingAWallShareOneScale(GameTestHelper helper) {
        var player = player(helper);
        var sources = player.damageSources();
        assertSharedProtection(helper, player, FALL, AdaptationProfile.PHYSICAL, sources.fall(), sources.flyIntoWall());
        helper.assertTrue(damage(player, sources.cactus()) > 0, "A mastered impact does not protect from plants");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void contactPlantsAndRetaliationHaveIndependentScales(GameTestHelper helper) {
        var player = player(helper);
        var sources = player.damageSources();
        assertSharedProtection(helper, player, PLANTS, AdaptationProfile.PHYSICAL, sources.cactus(), sources.sweetBerryBush());
        var guardian = EntityType.GUARDIAN.create(helper.getLevel());
        var elderGuardian = EntityType.ELDER_GUARDIAN.create(helper.getLevel());
        var state = AdaptationEvents.state(player);
        state.setStage("mob:minecraft:guardian", 4, AdaptationProfile.PHYSICAL);
        helper.assertTrue(damage(player, sources.thorns(guardian)) > 0,
                "Plant immunity and a learned melee species do not cover the guardian's retaliation");
        assertSharedProtection(helper, player, THORNS, AdaptationProfile.PHYSICAL,
                sources.thorns(guardian), sources.thorns(elderGuardian));
        helper.assertTrue(state.stage(PLANTS) == 4 && state.snapshot("damage:minecraft:sweet_berry_bush") == null,
                "Plant contact remains independent from counterattacks");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void standardArrowsAndRegisteredBoltsShareOneScale(GameTestHelper helper) {
        var player = player(helper);
        var level = helper.getLevel();
        var sources = player.damageSources();
        var skeleton = EntityType.SKELETON.create(level);
        var ordinary = sources.arrow(EntityType.ARROW.create(level), skeleton);
        var spectral = sources.arrow(EntityType.SPECTRAL_ARROW.create(level), skeleton);
        var projectile = specialArrow.create(level);
        var boltType = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE, BOLT_DAMAGE));
        var bolt = new DamageSource(boltType, projectile, skeleton);
        assertSharedProtection(helper, player, ARROWS, AdaptationProfile.PROJECTILE, ordinary, bolt);
        helper.assertTrue(damage(player, spectral) == 0, "The same scale covers spectral arrows");
        helper.assertTrue(damage(player, sources.arrow(projectile, skeleton)) > 0,
                "An unaudited mod projectile keeps its own adaptation even if it reports vanilla arrow damage");
        var trident = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(DamageTypes.TRIDENT);
        helper.assertTrue(damage(player, new DamageSource(trident, EntityType.TRIDENT.create(level), skeleton)) > 0,
                "A trident strike stays independent from arrows");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void badRespawnSharesOrdinaryBlastProtection(GameTestHelper helper) {
        var player = player(helper);
        var sources = player.damageSources();
        var creeper = EntityType.CREEPER.create(helper.getLevel());
        assertSharedProtection(helper, player, EXPLOSION, AdaptationProfile.EXPLOSION,
                sources.explosion(null, null), sources.badRespawnPointExplosion(Vec3.ZERO));
        helper.assertTrue(damage(player, sources.explosion(creeper, creeper)) == 0,
                "The family also protects against attributed vanilla blasts");
        helper.assertTrue(damage(player, sources.fall()) > 0, "Blast protection does not extend to a fall");
        helper.succeed();
    }

    private static void assertSharedProtection(GameTestHelper helper, ServerPlayer player, String key,
            AdaptationProfile profile, DamageSource first, DamageSource second) {
        var state = AdaptationEvents.state(player);
        float freshDamage = damage(player, second);
        helper.assertTrue(freshDamage > 0 && state.snapshot(key) != null, second.getMsgId() + " must start " + key);
        state.setStage(key, 1, profile);
        helper.assertTrue(Math.abs(damage(player, second) - .8F * freshDamage) < .001F,
                second.getMsgId() + " must get the first stage's 20 percent protection");
        state.setStage(key, 4, profile);
        helper.assertTrue(damage(player, first) == 0 && damage(player, second) == 0,
                "Stage IV must protect against both " + first.getMsgId() + " and " + second.getMsgId());
    }

    @GameTest(template = "empty")
    public static void fireSourcesShareProgressAndImmunity(GameTestHelper helper) {
        var player = player(helper);
        var sources = player.damageSources();
        var state = AdaptationEvents.state(player);
        helper.assertTrue(damage(player, sources.lava()) == 10, "Lava causes damage and starts the shared row");
        helper.assertTrue(state.snapshot(FIRE) != null, "The lava and fire row was created");
        state.setStage(FIRE, 1, AdaptationProfile.FIRE);
        helper.assertTrue(damage(player, sources.inFire()) == 8, "Stage I reduces direct fire damage by 20 percent");
        helper.assertTrue(state.snapshots().size() == 1, "Fire must not start a second row");
        state.setStage(FIRE, 4, AdaptationProfile.FIRE);
        for (var source : new DamageSource[]{sources.lava(), sources.inFire(), sources.onFire(), sources.hotFloor()}) {
            helper.assertTrue(damage(player, source) == 0, "Stage IV must block " + source.getMsgId());
        }
        helper.assertTrue(damage(player, sources.fall()) > 0, "A separate damage family still hurts");
        helper.assertTrue(DamageCategories.canonicalKey("damage:minecraft:fireball").equals("damage:minecraft:fireball"),
                "A fireball keeps an independent progression");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void suffocationSourcesShareProgressAndImmunity(GameTestHelper helper) {
        var player = player(helper);
        var sources = player.damageSources();
        var state = AdaptationEvents.state(player);
        helper.assertTrue(damage(player, sources.inWall()) == 10, "Suffocating in a block causes damage");
        helper.assertTrue(state.snapshot(SUFFOCATION) != null, "Suffocation starts the shared row");
        state.setStage(SUFFOCATION, 1, AdaptationProfile.SUFFOCATION);
        helper.assertTrue(damage(player, sources.drown()) == 8, "Stage I reduces drowning damage by 20 percent");
        helper.assertTrue(state.snapshots().size() == 1, "Drowning must not start a second row");
        state.setStage(SUFFOCATION, 4, AdaptationProfile.SUFFOCATION);
        for (var source : new DamageSource[]{sources.inWall(), sources.drown(), sources.cramming()}) {
            helper.assertTrue(damage(player, source) == 0, "Stage IV must block " + source.getMsgId());
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void legacyRowsKeepTheMostAdvancedProgress(GameTestHelper helper) {
        var player = player(helper);
        var state = AdaptationEvents.state(player);
        state.setStage(FIRE, 2, AdaptationProfile.FIRE);
        state.setStage("damage:minecraft:on_fire", 4, AdaptationProfile.FIRE);
        state.setStage(SUFFOCATION, 3, AdaptationProfile.SUFFOCATION);
        state.setStage("damage:minecraft:cramming", 1, AdaptationProfile.SUFFOCATION);
        state.setStage(FALLING_BLOCK, 1, AdaptationProfile.PHYSICAL);
        state.setStage("damage:minecraft:falling_stalactite", 2, AdaptationProfile.PHYSICAL);
        state.setStage("damage:minecraft:fly_into_wall", 4, AdaptationProfile.PHYSICAL);
        state.setStage("damage:minecraft:sweet_berry_bush", 2, AdaptationProfile.PHYSICAL);
        state.setStage("damage:spartanweaponry:armor_piercing_bolt", 4, AdaptationProfile.PROJECTILE);
        state.setStage("damage:minecraft:bad_respawn_point", 3, AdaptationProfile.EXPLOSION);
        AdaptationEvents.save(player);

        var restored = AdaptationEvents.loadState(player);
        helper.assertTrue(restored.snapshots().size() == 7, "Restoring a save must merge duplicate family rows");
        helper.assertTrue(restored.stage(FIRE) == 4 && restored.stage(SUFFOCATION) == 3
                && restored.stage(FALLING_BLOCK) == 2, "Every group keeps its furthest stage");
        helper.assertTrue(restored.stage(FALL) == 4 && restored.stage(PLANTS) == 2
                && restored.stage(ARROWS) == 4 && restored.stage(EXPLOSION) == 3, "New groups import old progress");
        helper.succeed();
    }

    private static ServerPlayer player(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "SharedDamage"));
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player);
        for (int i = 0; i < 60; i++) player.tick();
        player.setPos(0, 100, 0);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return player;
    }

    private static float damage(ServerPlayer player, DamageSource source) {
        player.invulnerableTime = 0;
        player.setHealth(20);
        player.hurt(source, 10);
        float lost = 20 - player.getHealth();
        player.tickCount++;
        AdaptationEvents.onTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
        return lost;
    }
}
