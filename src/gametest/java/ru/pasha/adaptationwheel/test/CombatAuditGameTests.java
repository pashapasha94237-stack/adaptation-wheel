package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.item.BladeGuard;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.DamageCategories;
import ru.pasha.adaptationwheel.server.ProjectileParry;
import ru.pasha.adaptationwheel.server.WorldSlash;

import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CombatAuditGameTests {
    @GameTest(template = "empty", batch = "combat_slash_audit", timeoutTicks = 60)
    public static void slashRespectsPlayerProtection(GameTestHelper h) {
        var level = h.getLevel();
        var base = h.absolutePos(new BlockPos(1, 0, 1)).atY(level.getMaxBuildHeight() - 16);
        var cutter = player(h, "cut", base);
        var target = player(h, "target", base.south(6));
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        target.getAttribute(Attributes.ARMOR).setBaseValue(30);
        target.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 2));
        target.setAbsorptionAmount(10);
        var state = AdaptationEvents.state(target);
        var server = level.getServer();
        boolean pvpWasAllowed = server.isPvpAllowed();
        server.setPvpAllowed(true);
        try {
            level.addNewPlayer(target);
            h.assertTrue(cutter.canHarmPlayer(target), "Test players must be allowed to fight");
            float[] expectedDamage = {300, 240, 180, 90, 0};
            for (int stage = 0; stage <= 4; stage++) {
                if (stage > 0) state.setStage("damage:adaptationwheel:world_slash", stage, AdaptationProfile.PHYSICAL);
                target.setHealth(1000);
                target.invulnerableTime = 0;
                int hits = WorldSlash.cut(cutter, level, WorldSlash.plane(cutter));
                float damage = 1000 - target.getHealth();
                h.assertTrue(hits == (stage == 4 ? 0 : 1) && Math.abs(damage - expectedDamage[stage]) < 0.001
                                && target.getAbsorptionAmount() == 10,
                        "Unexpected slash damage at stage " + stage + ": " + damage);
            }
        } finally {
            level.removePlayerImmediately(target, Entity.RemovalReason.DISCARDED);
            server.setPvpAllowed(pvpWasAllowed);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "combat_trident_audit", timeoutTicks = 60)
    public static void parriedLoyaltyTridentReturnsToThrower(GameTestHelper h) {
        var level = h.getLevel();
        var base = h.absolutePos(new BlockPos(1, 0, 1)).atY(level.getMaxBuildHeight() - 16);
        var defender = player(h, "guard", base);
        var thrower = player(h, "throw", base.south(6));
        var sword = new ItemStack(AdaptationWheel.EXTERMINATION_SWORD.get());
        defender.setItemInHand(InteractionHand.MAIN_HAND, sword);
        defender.startUsingItem(InteractionHand.MAIN_HAND);
        AdaptationEvents.state(defender).setStage(DamageCategories.forEntity(thrower), 1, AdaptationProfile.PHYSICAL);
        var item = new ItemStack(Items.TRIDENT);
        item.enchant(Enchantments.LOYALTY, 3);
        var loyal = new LandingTrident(level, thrower, item);
        var ordinary = new ThrownTrident(level, thrower, new ItemStack(Items.TRIDENT));
        var blade = BladeGuard.edge(defender);
        var centre = blade[0].add(blade[1]).scale(0.5);
        for (var trident : new ThrownTrident[]{loyal, ordinary}) {
            trident.setPos(centre.add(0, 0, 3));
            trident.setDeltaMovement(0, 0, -6);
        }
        var server = level.getServer();
        boolean pvpWasAllowed = server.isPvpAllowed();
        server.setPvpAllowed(true);
        try {
            h.assertTrue(ProjectileParry.tryParry(loyal, defender) && loyal.getOwner() == thrower && loyal.isNoGravity(),
                    "The blade holds the Loyalty trident and keeps the original thrower as the owner");
            h.assertTrue(ProjectileParry.tryParry(ordinary, defender) && ordinary.getOwner() == defender
                            && sword.getDamageValue() == 4,
                    "The plain trident transfers ownership, and both parries spend durability");
        } finally {
            server.setPvpAllowed(pvpWasAllowed);
        }
        h.runAfterDelay(3, () -> {
            h.assertTrue(!loyal.isNoGravity() && loyal.getDeltaMovement().z > 0,
                    "The blade releases the Loyalty trident back toward the thrower");
            loyal.startVanillaReturn();
            h.assertTrue(loyal.isNoPhysics()
                            && loyal.getDeltaMovement().dot(thrower.getEyePosition().subtract(loyal.position())) > 0,
                    "Vanilla Loyalty steers the trident toward the thrower after landing");
            loyal.setPos(defender.position());
            loyal.playerTouch(defender);
            h.assertTrue(!loyal.isRemoved(), "The defender cannot pick up the returning Loyalty trident");
            loyal.setPos(thrower.position());
            loyal.playerTouch(thrower);
            h.assertTrue(loyal.isRemoved() && thrower.getInventory().items.stream().anyMatch(stack -> ItemStack.matches(stack, item)),
                    "The thrower recovers the original enchanted item through vanilla pickup");
            h.succeed();
        });
    }

    private static ServerPlayer player(GameTestHelper helper, String name, BlockPos pos) {
        var level = helper.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player);
        for (int i = 0; i < 60; i++) player.tick();
        player.setPos(Vec3.atBottomCenterOf(pos));
        player.setYRot(0);
        player.setXRot(0);
        player.setNoGravity(true);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        return player;
    }

    private static final class LandingTrident extends ThrownTrident {
        private LandingTrident(ServerLevel level, ServerPlayer thrower, ItemStack item) {
            super(level, thrower, item);
        }

        private void startVanillaReturn() {
            inGroundTime = 5;
            setDeltaMovement(Vec3.ZERO);
            tick();
        }
    }
}
