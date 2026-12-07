package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.item.BladeGuard;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.DamageCategories;
import ru.pasha.adaptationwheel.server.GuidedShots;
import ru.pasha.adaptationwheel.server.MetaServer;

import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GuidedShotsAuditGameTests {
    private static final double SPEED = 2.75;
    private static final double EPSILON = 1e-7;

    private enum Route { SWEEP, CANCELLED_IMPACT, FRIENDLY_SWEEP }

    @GameTest(template = "empty", batch = "guided_shots_sweep_audit", timeoutTicks = 40)
    public static void guidedArrowReturnsToShooterAfterSweepParry(GameTestHelper helper) {
        auditParry(helper, Route.SWEEP);
    }

    @GameTest(template = "empty", batch = "guided_shots_impact_audit", timeoutTicks = 40)
    public static void guidedArrowReturnsToShooterAfterImpactParry(GameTestHelper helper) {
        auditParry(helper, Route.CANCELLED_IMPACT);
    }

    @GameTest(template = "empty", batch = "guided_shots_friendly_audit", timeoutTicks = 40)
    public static void sameTeamArrowPassesBladeWithFriendlyFireOff(GameTestHelper helper) {
        auditParry(helper, Route.FRIENDLY_SWEEP);
    }

    @GameTest(template = "empty", batch = "guided_shots_canceled_contact_audit", timeoutTicks = 40)
    public static void ignoredEntityCollisionsKeepGuidance(GameTestHelper h) {
        var level = h.getLevel();
        var column = h.absolutePos(new BlockPos(1, 0, 1));
        var origin = Vec3.atBottomCenterOf(column.atY(level.getMaxBuildHeight() - 16));
        var shooter = new AuditPlayer(level, "AuditSuggest", origin, 0, null);
        var target = EntityType.ZOMBIE.create(level);
        target.setPos(origin.add(0, 0, 5));
        target.setNoAi(true);
        var arrow = new VelocityProbe(level);
        arrow.setOwner(shooter);
        arrow.setPos(origin.add(0, 1, 2));
        AdaptationEvents.state(shooter).setStage(MetaMechanic.MISSES.key, 4, AdaptationProfile.ENVIRONMENT);
        var listener = new OtherImpactListener(arrow);
        try {
            h.assertTrue(level.addFreshEntity(target), "A target must be registered for guidance");
            arrow.setDeltaMovement(new Vec3(SPEED, 0, 0));
            h.assertTrue(level.addFreshEntity(arrow), "A guided shot must be tracked");
            var originalGuided = arrow.getDeltaMovement();
            h.assertTrue(originalGuided.z > 2, "The fixture arrow locks to the zombie");
            MinecraftForge.EVENT_BUS.register(listener);
            var hit = new EntityHitResult(target);
            h.assertTrue(ForgeEventFactory.onProjectileImpactResultNullable(arrow, hit) == null,
                    "A different listener canceled the collision");
            h.assertTrue(steerAfterImpact(level, arrow).distanceTo(originalGuided) < EPSILON,
                    "An arrow keeps steering after a canceled collision");

            listener.result = ProjectileImpactEvent.ImpactResult.SKIP_ENTITY;
            h.assertTrue(ForgeEventFactory.onProjectileImpactResultNullable(arrow, hit) == listener.result,
                    "A different listener explicitly skipped the collision");
            h.assertTrue(steerAfterImpact(level, arrow).distanceTo(originalGuided) < EPSILON,
                    "An arrow keeps steering after SKIP_ENTITY");

            listener.result = ProjectileImpactEvent.ImpactResult.DEFAULT;
            h.assertTrue(ForgeEventFactory.onProjectileImpactResultNullable(arrow, hit) == listener.result,
                    "The control collision is allowed");
            h.assertTrue(steerAfterImpact(level, arrow).equals(new Vec3(SPEED, 0, 0)),
                    "An accepted impact ends guidance");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            arrow.discard();
            target.discard();
        }
        h.succeed();
    }

    private static Vec3 steerAfterImpact(ServerLevel level, Arrow arrow) {
        GuidedShots.tick(new TickEvent.LevelTickEvent(LogicalSide.SERVER, TickEvent.Phase.END, level, () -> true));
        arrow.setDeltaMovement(new Vec3(SPEED, 0, 0));
        GuidedShots.tick(new TickEvent.LevelTickEvent(LogicalSide.SERVER, TickEvent.Phase.START, level, () -> true));
        return arrow.getDeltaMovement();
    }

    public static final class OtherImpactListener {
        private final Arrow arrow;
        private ProjectileImpactEvent.ImpactResult result;
        private OtherImpactListener(Arrow arrow) { this.arrow = arrow; }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void changeImpact(ProjectileImpactEvent event) {
            if (event.getProjectile() == arrow) {
                if (result == null) event.setCanceled(true);
                else event.setImpactResult(result);
            }
        }
    }

    private static void auditParry(GameTestHelper helper, Route route) {
        ServerLevel level = helper.getLevel();
        boolean friendly = route == Route.FRIENDLY_SWEEP;
        PlayerTeam team = null;
        if (friendly) {
            team = new Scoreboard().addPlayerTeam("audit_friends");
            team.setAllowFriendlyFire(false);
        }
        // Use the test's chunk, above the flat world's ambient mobs and outside their homing range.
        BlockPos column = helper.absolutePos(new BlockPos(1, 0, 1));
        Vec3 base = Vec3.atBottomCenterOf(column.atY(level.getMaxBuildHeight() - 16));
        var defender = new AuditPlayer(level, "AuditDefender", base, 0, team);
        var shooter = new AuditPlayer(level, "AuditShooter", base.add(0, 0, 6), 180, team);
        AdaptationEvents.state(shooter).setStage(MetaMechanic.MISSES.key, 4, AdaptationProfile.ENVIRONMENT);
        AdaptationEvents.state(defender).setStage(DamageCategories.forEntity(shooter), 1, AdaptationProfile.PHYSICAL);
        var sword = new ItemStack(AdaptationWheel.EXTERMINATION_SWORD.get());
        defender.setItemInHand(InteractionHand.MAIN_HAND, sword);
        defender.startUsingItem(InteractionHand.MAIN_HAND);

        var edge = BladeGuard.edge(defender);
        Vec3 blade = edge[0].add(edge[1]).scale(0.5);
        Vec3 target = defender.getBoundingBox().getCenter();
        Vec3 start = target.add(blade.subtract(target).normalize().scale(2.4));
        Vec3 incoming = blade.add(0.12, 0, 0).subtract(start).normalize().scale(SPEED);
        var arrow = new VelocityProbe(level);
        arrow.setOwner(shooter);
        arrow.setPos(start);
        arrow.setDeltaMovement(incoming);

        boolean scheduled = false;
        boolean previousPvp = level.getServer().isPvpAllowed();
        level.getServer().setPvpAllowed(true);
        try {
            helper.assertTrue(MetaServer.full(shooter, MetaMechanic.MISSES), "Shooter must have active MISSES IV");
            helper.assertTrue(shooter.isAlliedTo(defender) == friendly && shooter.canHarmPlayer(defender) != friendly,
                    "Hostile trials require PvP and the friendly trial requires the same team with friendly fire off");
            level.addNewPlayer(defender);
            helper.assertTrue(level.addFreshEntity(arrow), "Arrow must enter the level through the Forge join hook");
            Vec3 atJoin = arrow.getDeltaMovement();
            if (friendly) {
                helper.assertTrue(atJoin.distanceTo(incoming) < EPSILON,
                        "A friendly arrow retained its launch velocity: " + atJoin);
            } else {
                helper.assertTrue(atJoin.distanceTo(incoming) > 0.05 && alignment(atJoin, target.subtract(start)) > 0.999,
                        "The join hook guided the original arrow toward the defender: " + atJoin);
            }
            helper.assertTrue(BladeGuard.contact(defender, start, start.add(atJoin)) != null,
                    "The incoming path intersects the raised blade");

            if (route == Route.CANCELLED_IMPACT) {
                // Supply the defender hit to Forge before the level-start sweep can take it.
                var result = ForgeEventFactory.onProjectileImpactResultNullable(arrow, new EntityHitResult(defender));
                helper.assertTrue(result == null && arrow.getOwner() == defender && sword.getDamageValue() == 2,
                        "The production impact listener must parry and cancel the entity impact");
            } else if (friendly) {
                var result = ForgeEventFactory.onProjectileImpactResultNullable(arrow, new EntityHitResult(defender));
                helper.assertTrue(result == ProjectileImpactEvent.ImpactResult.DEFAULT
                                && arrow.getOwner() == shooter && sword.getDamageValue() == 0,
                        "A non-hostile contact cannot trigger the impact parry");
            }
            helper.runAfterDelay(4, () -> {
                try {
                    boolean defenderOwnsArrow = arrow.getOwner() == defender;
                    int durabilitySpent = sword.getDamageValue();
                    Vec3 released = arrow.getDeltaMovement();
                    double towardDefender = alignment(released, target.subtract(arrow.position()));
                    Vec3 returnPoint = shooter.position().add(0, shooter.getBbHeight() * 0.65, 0);
                    double towardShooter = alignment(released, returnPoint.subtract(arrow.position()));
                    LogUtils.getLogger().info(
                            "GUIDED SHOTS AUDIT {} held={} defenderOwnsArrow={} durabilitySpent={} join={} release={} defenderDot={} shooterDot={}",
                            route, arrow.heldAtBlade, defenderOwnsArrow, durabilitySpent,
                            atJoin, released, towardDefender, towardShooter);
                    if (friendly) {
                        helper.assertTrue(!arrow.heldAtBlade && !arrow.isNoGravity() && arrow.getOwner() == shooter
                                        && durabilitySpent == 0 && released.distanceTo(incoming) < EPSILON,
                                "The blade leaves a non-hostile arrow and the defender's sword untouched");
                    } else {
                        helper.assertTrue(arrow.heldAtBlade && !arrow.isNoGravity() && defenderOwnsArrow && durabilitySpent == 2,
                                "The same arrow must be held, released with the defender as owner, and cost two durability");
                        helper.assertTrue(Math.abs(released.length() - SPEED) < EPSILON,
                                "Release speed must match the launch speed: " + released.length());
                        helper.assertTrue(towardShooter > 0.999 && towardDefender < -0.5,
                                "The reflected arrow keeps heading toward the shooter: " + released);
                    }
                } finally {
                    remove(level, defender, arrow, previousPvp);
                }
                helper.succeed();
            });
            scheduled = true;
        } finally {
            if (!scheduled) remove(level, defender, arrow, previousPvp);
        }
    }

    private static double alignment(Vec3 velocity, Vec3 direction) {
        return velocity.normalize().dot(direction.normalize());
    }

    private static void remove(ServerLevel level, ServerPlayer defender, Arrow arrow, boolean previousPvp) {
        try {
            arrow.discard();
            level.removePlayerImmediately(defender, Entity.RemovalReason.DISCARDED);
        } finally {
            level.getServer().setPvpAllowed(previousPvp);
        }
    }

    // Let Forge run both level-tick handlers while sampling their velocity in place.
    // Suppressing vanilla flight here also prevents damage and a second collision.
    private static final class VelocityProbe extends Arrow {
        private boolean heldAtBlade;

        private VelocityProbe(ServerLevel level) {
            super(EntityType.ARROW, level);
        }

        @Override
        public void tick() {
            heldAtBlade |= isNoGravity() && getDeltaMovement().lengthSqr() == 0;
        }
    }

    private static final class AuditPlayer extends ServerPlayer {
        private final PlayerTeam team;

        private AuditPlayer(ServerLevel level, String name, Vec3 position, float yaw, PlayerTeam team) {
            super(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
            this.team = team;
            connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), this) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };
            setPos(position);
            setYRot(yaw);
            setXRot(0);
            setNoGravity(true);
            setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        }

        @Override
        public PlayerTeam getTeam() {
            return team;
        }
    }
}
