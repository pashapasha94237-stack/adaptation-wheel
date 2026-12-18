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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.warden.SonicBoom;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.server.AdaptationEvents;
import ru.pasha.adaptationwheel.server.DamageCategories;
import ru.pasha.adaptationwheel.server.ExterminationSwordEvents;
import ru.pasha.adaptationwheel.server.ParryAim;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WardenSonicParryGameTests {
    private static final String SONIC = "damage:minecraft:sonic_boom";

    @GameTest(template = "empty", batch = "warden_sonic_parry")
    public static void frontalWaveIsParriedOnceWithoutMovingEitherCombatant(GameTestHelper h) {
        var player = defender(h);
        var warden = wardenInFront(player);
        learnWarden(player, warden);
        var state = AdaptationEvents.state(player);
        String species = DamageCategories.forEntity(warden);
        state.hit(species, true); // Start work on stage II so each confirmation is counted.
        var momentum = new Vec3(.17, -.08, .23);
        player.setDeltaMovement(momentum);
        var wardenMomentum = warden.getDeltaMovement();
        float wardenHealth = warden.getHealth();
        fire(h, warden, player);
        advance(h, 16);
        h.assertTrue(player.getHealth() == 20 && player.getDeltaMovement().equals(momentum),
                "The parried wave must preserve health and pre-existing velocity");
        h.assertTrue(player.getMainHandItem().getDamageValue() == 2, "One wave costs exactly two durability");
        h.assertTrue(warden.getHealth() == wardenHealth && warden.getDeltaMovement().equals(wardenMomentum),
                "Stage I must absorb the wave without delayed damage or knockback to the Warden");
        player.tickCount++;
        MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
        h.assertTrue(state.snapshot(species).hits() == 1, "The parry must record exactly one Warden contact");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "warden_sonic_parry")
    public static void returnedBoomReachesUnspawnedWardenAtHalfFullAndDoubleDamage(GameTestHelper h) {
        for (int stage = 2; stage <= 4; stage++) {
            var player = defender(h);
            var warden = wardenInFront(player);
            var state = AdaptationEvents.state(player);
            String species = DamageCategories.forEntity(warden);
            state.setStage(species, stage, AdaptationProfile.MAGIC);
            state.setStage(SONIC, 4, AdaptationProfile.MAGIC);
            state.hit(species, true);
            player.setYRot(45); // Frontal guard, but the crosshair misses the Warden.
            Vec3 momentum = new Vec3(.17, -.08, .23);
            player.setDeltaMovement(momentum);
            float health = warden.getHealth();
            fire(h, warden, player);
            advance(h, 6);
            advance(h, 2);
            h.assertTrue(!warden.isAddedToWorld() && warden.getHealth() == health,
                    "The return must travel before hitting the unspawned Warden six blocks away");
            advance(h, 1);
            var source = warden.getLastDamageSource();
            float expected = stage == 2 ? 5 : stage == 3 ? 10 : 20;
            h.assertTrue(warden.getHealth() == health - expected && source != null
                            && source.is(DamageTypes.SONIC_BOOM) && source.getEntity() == player,
                    "Stage " + stage + " must return " + expected + " sonic damage from the defender");
            h.assertTrue(player.getHealth() == 20 && player.getDeltaMovement().equals(momentum)
                            && player.getMainHandItem().getDamageValue() == 2,
                    "Returning the wave must preserve the guard and cost two durability once");
            player.tickCount++;
            MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
            h.assertTrue(state.snapshot(species).hits() == 1, "The return must not teach a second Warden contact");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "warden_sonic_parry")
    public static void ordinaryReturnStopsAtNearestHitboxInSameStep(GameTestHelper h) {
        var player = defender(h);
        var warden = wardenInFront(player);
        // Add the farther mob first. Both hitboxes enter the second two-block step.
        var far = spawn(h, EntityType.ZOMBIE, player.position().add(0, 0, 4.3));
        var near = spawn(h, EntityType.ZOMBIE, player.position().add(0, 0, 3.1));
        try {
            for (int stage = 2; stage <= 4; stage++) {
                AdaptationEvents.state(player).setStage(DamageCategories.forEntity(warden), stage, AdaptationProfile.MAGIC);
                near.invulnerableTime = 0;
                float before = near.getHealth();
                fire(h, warden, player);
                advance(h, 16);
                h.assertTrue(near.getHealth() < before && far.getHealth() == far.getMaxHealth()
                                && warden.getHealth() == warden.getMaxHealth(),
                        "Stage " + stage + " must stop at the nearest enemy, regardless of entity order");
            }
        } finally {
            near.discard();
            far.discard();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "warden_sonic_parry")
    public static void manualReturnLocksCrosshairBeforeBladeBreaks(GameTestHelper h) {
        var player = defender(h);
        var warden = wardenInFront(player);
        AdaptationEvents.state(player).setStage(DamageCategories.forEntity(warden), 3, AdaptationProfile.MAGIC);
        player.setYRot(-45);
        player.setXRot(0);
        var enemy = spawn(h, EntityType.ZOMBIE, player.position().add(4, 0, 4));
        try {
            var sword = player.getMainHandItem();
            sword.setDamageValue(sword.getMaxDamage() - 1);
            ParryAim.setManual(player, true);
            fire(h, warden, player);
            ParryAim.setManual(player, false);
            player.setYRot(0);
            advance(h, 16);
            h.assertTrue(sword.isEmpty() && enemy.getHealth() == enemy.getMaxHealth() - 10
                            && warden.getHealth() == warden.getMaxHealth(),
                    "The raised blade must capture manual aim before breaking and never steer back to the Warden");
        } finally {
            ParryAim.setManual(player, false);
            enemy.discard();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "warden_sonic_parry")
    public static void existenceReturnPiercesEachEnemyOnceBeyondTheWarden(GameTestHelper h) {
        var player = defender(h);
        var warden = wardenInFront(player);
        String species = DamageCategories.forEntity(warden);
        var state = AdaptationEvents.state(player);
        state.setStage(species, 4, AdaptationProfile.MAGIC);
        state.hit(species, true);
        for (int i = 0; i < 40_000 && state.stage(species) < 5; i++) state.tick();
        h.assertTrue(state.existenceAdapted(species), "The Warden must have earned stage V");
        var first = spawn(h, EntityType.ZOMBIE, player.position().add(0, 0, 4));
        var behind = spawn(h, EntityType.ZOMBIE, player.position().add(0, 0, 9));
        var aside = spawn(h, EntityType.ZOMBIE, player.position().add(2, 0, 5));
        try {
            h.assertTrue(h.getLevel().addFreshEntity(warden), "Expected a queryable Warden");
            fire(h, warden, player);
            advance(h, 6);
            h.assertTrue(first.getHealth() == first.getMaxHealth(), "No damage during the six-tick windup");
            advance(h, 2);
            h.assertTrue(first.getHealth() == first.getMaxHealth() - 40 && warden.getHealth() == warden.getMaxHealth(),
                    "The stronger return must reach the first enemy before reaching the Warden");
            first.invulnerableTime = 0; // A wide hitbox straddles the next segment. Do not rely on hurt cooldown.
            advance(h, 1);
            h.assertTrue(warden.getHealth() == warden.getMaxHealth() - 40 && behind.getHealth() == behind.getMaxHealth(),
                    "The Warden must also take the piercing hit as the rings reach it");
            warden.invulnerableTime = 0;
            advance(h, 13);
            h.assertTrue(first.getHealth() == first.getMaxHealth() - 40 && warden.getHealth() == warden.getMaxHealth() - 40
                            && behind.getHealth() == behind.getMaxHealth() - 40 && aside.getHealth() == aside.getMaxHealth()
                            && player.getHealth() == 20 && player.getMainHandItem().getDamageValue() == 2,
                    "One parry must hit each enemy on the line exactly once, including enemies behind the Warden");
        } finally {
            first.discard();
            behind.discard();
            aside.discard();
            warden.discard();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "warden_sonic_parry")
    public static void returnSkipsTeammatePetAndProtectedPlayer(GameTestHelper h) {
        var level = h.getLevel();
        var player = defender(h);
        var warden = wardenInFront(player);
        AdaptationEvents.state(player).setStage(DamageCategories.forEntity(warden), 3, AdaptationProfile.MAGIC);
        var ally = spawn(h, EntityType.ZOMBIE, player.position().add(0, 0, 1.5));
        var pet = spawn(h, EntityType.WOLF, player.position().add(0, 1, 2.5));
        pet.setTame(true);
        pet.setOwnerUUID(UUID.randomUUID());
        pet.setTarget(player);
        var other = testPlayer(h, "WavePeer");
        other.setPos(player.position().add(0, 0, 4));
        var scoreboard = level.getScoreboard();
        var team = scoreboard.addPlayerTeam("sonic_guard");
        var server = level.getServer();
        boolean oldPvp = server.isPvpAllowed();
        try {
            team.setAllowFriendlyFire(true);
            scoreboard.addPlayerToTeam(player.getScoreboardName(), team);
            scoreboard.addPlayerToTeam(ally.getScoreboardName(), team);
            level.addNewPlayer(other);
            float petHealth = pet.getHealth();
            server.setPvpAllowed(false);
            fire(h, warden, player);
            advance(h, 16);
            h.assertTrue(ally.getHealth() == ally.getMaxHealth() && pet.getHealth() == petHealth
                            && other.getHealth() == 20 && warden.getHealth() == warden.getMaxHealth() - 10,
                    "Teammates, another owner's angry pet and a protected player must let the return pass safely");
            server.setPvpAllowed(true);
            h.assertTrue(player.canHarmPlayer(other) && other.canHarmPlayer(player),
                    "The two players must be allowed to fight in the PvP control");
            float wardenBefore = warden.getHealth();
            warden.invulnerableTime = 0;
            fire(h, warden, player);
            advance(h, 16);
            h.assertTrue(warden.getHealth() == wardenBefore && player.getMainHandItem().getDamageValue() == 4,
                    "The second parry must stop at the opposing player before reaching the Warden");
            // SonicBoom uses DamageScaling.ALWAYS. Player.hurt scales the stage III base of 10.
            float expectedDamage = switch (level.getDifficulty()) {
                case PEACEFUL -> 0;
                case EASY -> 6;
                case NORMAL -> 10;
                case HARD -> 15;
            };
            h.assertTrue(other.getHealth() == 20 - expectedDamage,
                    "Stage III against a player on " + level.getDifficulty() + " expected "
                            + expectedDamage + " damage, got " + (20 - other.getHealth()));
        } finally {
            server.setPvpAllowed(oldPvp);
            level.removePlayerImmediately(other, Entity.RemovalReason.DISCARDED);
            scoreboard.removePlayerTeam(team);
            ally.discard();
            pet.discard();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "warden_sonic_parry")
    public static void waveRequiresLearnedEnabledSpeciesWheelAndFrontalGuard(GameTestHelper h) {
        var player = defender(h);
        var warden = wardenInFront(player);
        var state = AdaptationEvents.state(player);
        state.setStage(SONIC, 1, AdaptationProfile.MAGIC);
        expectUnparriedWave(h, warden, player, "Only the damage type is learned");
        learnWarden(player, warden);
        String species = DamageCategories.forEntity(warden);
        state.setCategoryEnabled(species, false);
        expectUnparriedWave(h, warden, player, "Warden row disabled");
        state.setCategoryEnabled(species, true);
        state.setEnabled(false);
        expectUnparriedWave(h, warden, player, "Wheel disabled");
        state.setEnabled(true);
        var wheel = player.getItemBySlot(EquipmentSlot.HEAD);
        player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        expectUnparriedWave(h, warden, player, "Wheel removed");
        player.setItemSlot(EquipmentSlot.HEAD, wheel);
        player.setYRot(180);
        expectUnparriedWave(h, warden, player, "Warden behind the blade");
        player.setYRot(0);
        player.stopUsingItem();
        expectUnparriedWave(h, warden, player, "Blade lowered");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "warden_sonic_parry")
    public static void damageImmunityAloneDoesNotStopTheWaveImpulse(GameTestHelper h) {
        var player = defender(h);
        var warden = wardenInFront(player);
        learnWarden(player, warden);
        AdaptationEvents.state(player).setStage(SONIC, 4, AdaptationProfile.MAGIC);
        player.stopUsingItem();
        player.setDeltaMovement(Vec3.ZERO);
        fire(h, warden, player);
        h.assertTrue(player.getHealth() == 20 && player.getDeltaMovement().z < -1
                        && player.getMainHandItem().getDamageValue() == 0,
                "Wheel immunity cancels damage at HIGHEST but vanilla still pushes the unguarded target");
        player.startUsingItem(InteractionHand.MAIN_HAND);
        var momentum = player.getDeltaMovement();
        fire(h, warden, player);
        h.assertTrue(player.getHealth() == 20 && player.getDeltaMovement().equals(momentum)
                        && player.getMainHandItem().getDamageValue() == 2,
                "An active sword parry must block the next impulse even with full damage immunity");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "warden_sonic_parry")
    public static void standaloneSonicDamageAndOtherBeamDamageBypassSonicParry(GameTestHelper h) {
        var player = defender(h);
        var warden = wardenInFront(player);
        learnWarden(player, warden);
        h.assertTrue(player.hurt(player.damageSources().sonicBoom(warden), 4) && player.getHealth() < 20,
                "An ordinary sonic damage source attributed to the same Warden is not the wave behavior");
        var guardian = EntityType.GUARDIAN.create(h.getLevel());
        guardian.setPos(warden.position());
        AdaptationEvents.state(player).setStage(DamageCategories.forEntity(guardian), 1, AdaptationProfile.MAGIC);
        player.invulnerableTime = 0;
        player.setHealth(20);
        h.assertTrue(player.hurt(player.damageSources().indirectMagic(guardian, guardian), 4) && player.getHealth() < 20,
                "The guarded target still takes a guardian beam's indirect magic damage");
        h.assertTrue(player.getMainHandItem().getDamageValue() == 0, "Neither damage source may spend blade durability");
        h.succeed();
    }

    private static void advance(GameTestHelper h, int ticks) {
        var end = new TickEvent.ServerTickEvent(TickEvent.Phase.END, () -> true, h.getLevel().getServer());
        for (int i = 0; i < ticks; i++) ExterminationSwordEvents.sonicReturns(end);
    }

    private static <T extends Mob> T spawn(GameTestHelper h, EntityType<T> type, Vec3 point) {
        T mob = type.create(h.getLevel());
        mob.setPos(point);
        mob.setNoAi(true);
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(80);
        mob.setHealth(mob.getMaxHealth());
        h.assertTrue(h.getLevel().addFreshEntity(mob), "Expected a queryable " + type);
        return mob;
    }

    private static ServerPlayer testPlayer(GameTestHelper h, String name) {
        var level = h.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player);
        for (int i = 0; i < 60; i++) player.tick(); // Expire vanilla login protection.
        return player;
    }

    private static ServerPlayer defender(GameTestHelper h) {
        var player = testPlayer(h, "WaveGuard");
        var base = h.absolutePos(new BlockPos(1, 2, 1)).atY(h.getLevel().getMaxBuildHeight() - 16);
        player.setPos(Vec3.atCenterOf(base));
        player.setYRot(0);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(AdaptationWheel.EXTERMINATION_SWORD.get()));
        player.startUsingItem(InteractionHand.MAIN_HAND);
        return player;
    }

    private static Warden wardenInFront(ServerPlayer player) {
        var warden = EntityType.WARDEN.create(player.level());
        warden.setPos(player.position().add(0, 0, 6));
        return warden;
    }

    private static void learnWarden(ServerPlayer player, Warden warden) {
        AdaptationEvents.state(player).setStage(DamageCategories.forEntity(warden), 1, AdaptationProfile.MAGIC);
    }

    private static void fire(GameTestHelper h, Warden warden, ServerPlayer player) {
        var brain = warden.getBrain();
        brain.setMemory(MemoryModuleType.ATTACK_TARGET, player);
        brain.eraseMemory(MemoryModuleType.SONIC_BOOM_COOLDOWN);
        brain.eraseMemory(MemoryModuleType.SONIC_BOOM_SOUND_COOLDOWN);
        var behavior = new SonicBoom();
        long now = h.getLevel().getGameTime();
        h.assertTrue(behavior.tryStart(h.getLevel(), warden, now), "Vanilla SonicBoom must acquire the target");
        brain.eraseMemory(MemoryModuleType.SONIC_BOOM_SOUND_DELAY);
        behavior.tickOrStop(h.getLevel(), warden, now + 1);
    }

    private static void expectUnparriedWave(GameTestHelper h, Warden warden, ServerPlayer player, String condition) {
        player.invulnerableTime = 0;
        player.setHealth(20);
        player.setDeltaMovement(Vec3.ZERO);
        fire(h, warden, player);
        h.assertTrue(player.getHealth() < 20 && player.getDeltaMovement().z < -1
                        && player.getMainHandItem().getDamageValue() == 0,
                condition + " must allow vanilla damage and push without spending durability");
    }
}
