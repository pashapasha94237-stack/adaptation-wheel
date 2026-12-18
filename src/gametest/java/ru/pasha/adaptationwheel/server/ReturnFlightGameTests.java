package ru.pasha.adaptationwheel.server;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.SpectralArrow;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ReturnFlightGameTests {
    private static final Vec3 FORWARD = new Vec3(0, 0, 1.5);

    // Stay in the test's loaded chunk, clear of the template and ambient entities.
    private static Vec3 origin(GameTestHelper h) {
        var chunk = new ChunkPos(h.absolutePos(new BlockPos(1, 0, 1)));
        return new Vec3(chunk.getMinBlockX() + 5.5, h.getLevel().getMaxBuildHeight() - 24.5,
                chunk.getMinBlockZ() + 2.5);
    }

    private static LivingEntity shooter(GameTestHelper h, Vec3 body) {
        var mob = EntityType.SKELETON.create(h.getLevel());
        mob.setPos(body.add(0, -mob.getBbHeight() * .65, 0));
        return mob;
    }

    @GameTest(template = "empty", batch = "return_flight")
    public static void returnStagesFollowActualArrowTicks(GameTestHelper h) {
        var level = h.getLevel();
        Vec3 point = origin(h), body = point.add(0, 0, 11);
        var target = shooter(h, body);
        Vec3 stride = new Vec3(.22, 0, 0);
        target.setDeltaMovement(stride);
        var arrow = new Arrow(level, target);
        Vec3 before = arrow.position();
        Vec3 first = ReturnFlight.velocity(arrow, target, point, 1.1, 1);
        Vec3 second = ReturnFlight.velocity(arrow, target, point, 1.1, 2);
        Vec3 third = ReturnFlight.velocity(arrow, target, point, 1.1, 3);
        h.assertTrue(first.distanceTo(new Vec3(0, 0, 1.1)) < 1e-8, "I aims directly at the current body");
        h.assertTrue(second.y > 0 && second.x == 0 && third.x > .2, "II compensates drop and III leads motion");
        h.assertTrue(arrow.position().equals(before) && arrow.getOwner() == target,
                "Computing the vector cannot move the arrow or change ownership");
        checkFlight(h, arrow, point, second, body, Vec3.ZERO, 1.1);
        checkFlight(h, new Arrow(level, target), point, third, body.add(stride.scale(2)), stride, 1.1);
        h.succeed();
    }

    @GameTest(template = "empty", batch = "return_flight")
    public static void manualReturnUsesOnlyTheWorldPoint(GameTestHelper h) {
        var level = h.getLevel();
        Vec3 point = origin(h), aim = point.add(3, 1.25, 11);
        var target = shooter(h, point.add(-2, 0, 8));
        target.setDeltaMovement(-.4, 0, 0);
        var shot = new SpectralArrow(level, target);
        Vec3 manual = ReturnFlight.aimed(shot, point, aim, 1.25);
        checkFlight(h, shot, point, manual, aim, Vec3.ZERO, 1.25);

        var arrow = new Arrow(level, target);
        arrow.setNoGravity(true);
        var direct = aim.subtract(point).normalize();
        h.assertTrue(ReturnFlight.aimed(arrow, point, aim, 100).distanceTo(direct.scale(4)) < 1e-8,
                "No extra lift without gravity and no excessive speed");
        h.assertTrue(ReturnFlight.aimed(arrow, point, point, 2).equals(Vec3.ZERO)
                        && ReturnFlight.aimed(arrow, point, aim, Double.NaN).equals(Vec3.ZERO),
                "A degenerate direction or speed must not create invalid movement");
        var ball = EntityType.SMALL_FIREBALL.create(level);
        ball.xPower = .1;
        h.assertTrue(ReturnFlight.aimed(ball, point, aim, 2).distanceTo(direct.scale(2)) < 1e-8
                        && ball.xPower == .1, "Arrow drop cannot be imposed on a fireball");
        h.succeed();
    }

    // Sample the vanilla entity at the target plane, independently of the solver's drag model.
    private static void checkFlight(GameTestHelper h, AbstractArrow shot, Vec3 point, Vec3 velocity,
                                    Vec3 targetAtRelease, Vec3 stride, double speed) {
        h.assertTrue(Math.abs(velocity.length() - speed) < 1e-8, "Keep the requested launch speed");
        shot.setPos(point);
        shot.setDeltaMovement(velocity);
        for (int tick = 0; tick < 20; tick++) {
            Vec3 from = shot.position();
            shot.tick();
            Vec3 to = shot.position();
            if (to.z < targetAtRelease.z) continue;
            double part = (targetAtRelease.z - from.z) / (to.z - from.z);
            Vec3 expected = targetAtRelease.add(stride.scale(tick + part));
            double miss = from.lerp(to, part).distanceTo(expected);
            h.assertTrue(miss < .02, "Vanilla arrow missed the requested point by " + miss);
            return;
        }
        h.fail("Arrow never crossed the target plane");
    }

    // These arrows stay out of the entity list so only the subscribed Forge tick can steer them.
    private static Arrow released(ServerPlayer owner, Vec3 point, LivingEntity target, int stage) {
        var arrow = new Arrow(owner.level(), owner);
        arrow.setPos(point);
        arrow.setNoGravity(true);
        arrow.setDeltaMovement(FORWARD);
        ReturnFlight.guide(arrow, target, stage);
        return arrow;
    }

    @GameTest(template = "empty", batch = "return_flight", timeoutTicks = 30)
    public static void automaticCorrectionIsShortAndStrongerAtFive(GameTestHelper h) {
        Vec3 point = origin(h);
        var owner = new Fighter(h.getLevel(), "FlightOwner", null);
        var target = shooter(h, point.add(0, 0, 10));
        var third = released(owner, point, target, 3);
        var fourth = released(owner, point, target, 4);
        var fifth = released(owner, point, target, 5);
        var reparried = released(owner, point, target, 5);
        ReturnFlight.forget(reparried);
        target.setPos(target.position().add(1, 0, 0));
        h.runAfterDelay(2, () -> {
            h.assertTrue(third.getDeltaMovement().equals(FORWARD) && reparried.getDeltaMovement().equals(FORWARD),
                    "III and a second parry leave no active guidance");
            h.assertTrue(fourth.getDeltaMovement().x > 0 && fifth.getDeltaMovement().x > fourth.getDeltaMovement().x,
                    "V closes a larger share of the same aiming error than IV");
            for (var arrow : new Arrow[]{fourth, fifth}) {
                h.assertTrue(arrow.position().equals(point) && arrow.getOwner() == owner && arrow.isNoGravity()
                                && Math.abs(arrow.getDeltaMovement().length() - FORWARD.length()) < 1e-8
                                && arrow.hasImpulse && arrow.hurtMarked,
                        "Steering synchronizes direction without moving or accelerating the arrow");
            }
        });
        h.runAfterDelay(6, () -> {
            target.setPos(target.position().add(-2, 0, 0));
            fourth.setDeltaMovement(FORWARD);
            fifth.setDeltaMovement(FORWARD);
        });
        h.runAfterDelay(8, () -> h.assertTrue(fourth.getDeltaMovement().equals(FORWARD)
                && fifth.getDeltaMovement().x < 0, "Only V still follows the second change of direction"));
        h.runAfterDelay(10, () -> fifth.setDeltaMovement(FORWARD));
        h.runAfterDelay(12, () -> {
            h.assertTrue(fifth.getDeltaMovement().equals(FORWARD), "V also expires after a short flight");
            h.succeed();
        });
    }

    @GameTest(template = "empty", batch = "return_flight_wall", timeoutTicks = 30)
    public static void wallOrLostTargetEndsTheLock(GameTestHelper h) {
        var level = h.getLevel();
        Vec3 point = origin(h), body = point.add(1, 0, 10);
        var owner = new Fighter(level, "FlightWall", null);
        var target = shooter(h, body);
        var blocked = released(owner, point, target, 5);
        // The other shots have a clear lane so the wall cannot mask a stale lock.
        Vec3 side = point.add(3, 0, 0);
        var changed = released(owner, side, target, 5);
        changed.setOwner(new Fighter(level, "NextOwner", null));
        var vanished = shooter(h, body);
        var lost = released(owner, side, vanished, 5);
        vanished.discard();
        var passed = released(owner, side, shooter(h, side.add(1, 0, -1)), 5);
        BlockPos wall = BlockPos.containing(point.add(0, 0, 2));
        var previous = level.getBlockState(wall);
        level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
        h.runAfterDelay(2, () -> {
            try {
                h.assertTrue(blocked.getDeltaMovement().equals(FORWARD), "A new wall immediately cancels steering");
                var bolt = new Arrow(level, target);
                bolt.setShotFromCrossbow(true);
                bolt.setCritArrow(true);
                bolt.setPos(point);
                bolt.setDeltaMovement(1, 0, -1);
                var deflected = ReturnFlight.velocity(bolt, target, point, 1.5, 5);
                h.assertTrue(deflected.x < 0 && deflected.y == 0, "No automatic lock through stone");
                bolt.setDeltaMovement(ReturnFlight.aimed(bolt, point, body, 1.5));
                bolt.tick();
                bolt.tick();
                h.assertTrue(GuidedShots.embedded(bolt) && bolt.getZ() < wall.getZ(),
                        "A charged crossbow arrow still collides with the first wall");
            } finally {
                level.setBlockAndUpdate(wall, previous);
            }
        });
        h.runAfterDelay(4, () -> {
            h.assertTrue(blocked.getDeltaMovement().equals(FORWARD), "Removing the wall cannot reacquire a lock");
            h.assertTrue(changed.getDeltaMovement().equals(FORWARD) && lost.getDeltaMovement().equals(FORWARD)
                            && passed.getDeltaMovement().equals(FORWARD),
                    "Change of owner, loss of target or passing the target ends correction");
            h.succeed();
        });
    }

    @GameTest(template = "empty", batch = "return_flight_pvp", timeoutTicks = 30)
    public static void returnGuidanceRechecksPvp(GameTestHelper h) {
        var level = h.getLevel();
        Vec3 point = origin(h);
        var team = new Scoreboard().addPlayerTeam("flight");
        var owner = new Fighter(level, "FlightGuard", team);
        var ally = new Fighter(level, "FlightAlly", team);
        var enemy = new Fighter(level, "FlightEnemy", null);
        ally.setPos(point.add(1, -1, 10));
        enemy.setPos(ally.position());
        var server = level.getServer();
        boolean previous = server.isPvpAllowed();
        boolean scheduled = false;
        try {
            server.setPvpAllowed(false);
            var disabled = released(owner, point, enemy, 5);
            server.setPvpAllowed(true);
            team.setAllowFriendlyFire(true);
            var friendly = released(owner, point, ally, 5);
            var allowed = released(owner, point, enemy, 5);
            team.setAllowFriendlyFire(false);
            h.runAfterDelay(2, () -> {
                try {
                    h.assertTrue(allowed.getDeltaMovement().x > 0, "An allowed opponent is tracked");
                    h.assertTrue(disabled.getDeltaMovement().equals(FORWARD) && friendly.getDeltaMovement().equals(FORWARD),
                            "Disabled PvP at release and a later team restriction both prevent steering");
                } finally {
                    server.setPvpAllowed(previous);
                    ReturnFlight.forget(allowed);
                }
                h.succeed();
            });
            scheduled = true;
        } finally {
            if (!scheduled) server.setPvpAllowed(previous);
        }
    }

    private static final class Fighter extends ServerPlayer {
        private final PlayerTeam team;

        Fighter(ServerLevel level, String name, PlayerTeam team) {
            super(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
            this.team = team;
        }

        @Override public PlayerTeam getTeam() { return team; }
    }
}
