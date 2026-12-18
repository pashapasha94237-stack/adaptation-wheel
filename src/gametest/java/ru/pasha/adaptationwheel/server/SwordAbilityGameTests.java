package ru.pasha.adaptationwheel.server;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.server.SwordAbilities.Ability;

import java.util.List;
import java.util.UUID;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SwordAbilityGameTests {
    private static final String WARDEN = "mob:minecraft:warden";
    private static final String BATCH = "sword_abilities";

    @GameTest(template = "empty", batch = BATCH)
    public static void familiarityUsesTheMobStageAndRespectsWheelToggles(GameTestHelper h) {
        TestPlayer player = player(h);
        var state = AdaptationEvents.state(player);
        String key = "mob:minecraft:cow";
        float[] expected = { 8.5F, 10, 11, 12.5F, 14 };
        for (int stage = 0; stage <= 4; stage++) {
            state.setStage(key, stage, AdaptationProfile.PHYSICAL);
            assertDamage(h, player, EntityType.COW, expected[stage]);
        }
        state.setCategoryEnabled(key, false);
        assertDamage(h, player, EntityType.COW, 10);
        state.setCategoryEnabled(key, true);
        state.setEnabled(false);
        assertDamage(h, player, EntityType.COW, 10);
        state.setEnabled(true);
        player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        assertDamage(h, player, EntityType.COW, 10);
        h.assertTrue(ExterminationSwordEvents.familiarityMultiplier(player, player) == 1, "Familiarity never modifies PvP");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void echoUnlockNeedsStageFiveAndAConfirmedSwordDefeat(GameTestHelper h) {
        TestPlayer player = player(h);
        killWarden(player);
        tick(player);
        h.assertTrue(!SwordAbilities.select(player, Ability.ECHO), "A sword defeat before stage V does not unlock Echo");

        learnWarden(h, player);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        killWarden(player);
        tick(player);
        h.assertTrue(!SwordAbilities.status(player).echoUnlocked(), "A Warden defeat with a different weapon does not count");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(AdaptationWheel.EXTERMINATION_SWORD.get()));

        var prevented = bare(EntityType.WARDEN, h.getLevel(), 500, player.position());
        var cancel = new CancelSwordEvents(prevented, false);
        MinecraftForge.EVENT_BUS.register(cancel);
        try {
            prevented.hurt(player.damageSources().playerAttack(player), 1000);
            tick(player);
            h.assertTrue(cancel.seen && prevented.isAlive() && !SwordAbilities.status(player).echoUnlocked(),
                    "A canceled death is never a sword defeat");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(cancel);
        }

        killWarden(player);
        tick(player);
        h.assertTrue(SwordAbilities.status(player).echoUnlocked() && SwordAbilities.select(player, Ability.ECHO),
                "A confirmed sword defeat with stage V unlocks and allows selection");
        var returned = player(h);
        returned.getPersistentData().merge(player.getPersistentData().copy());
        h.assertTrue(SwordAbilities.status(returned).echoUnlocked() && SwordAbilities.status(returned).selected() == Ability.ECHO,
                "Saved player data retains the earned unlock and selection");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void echoWaitsForHealthLossAndHitsOnlyTwoEligibleEnemies(GameTestHelper h) {
        TestPlayer player = player(h);
        unlockEcho(h, player);
        h.assertTrue(SwordAbilities.activate(player), "The selected Echo arms");
        Vec3 centre = player.position().add(0, 0, 1.5);
        var primary = bare(EntityType.CREEPER, h.getLevel(), 20, centre);
        var first = spawn(h, EntityType.ZOMBIE, centre.add(2, 0, 0));
        var second = spawn(h, EntityType.ZOMBIE, centre.add(3, 0, 0));
        var third = spawn(h, EntityType.ZOMBIE, centre.add(4, 0, 0));
        var pet = spawn(h, EntityType.WOLF, centre.add(.7, 0, 0));
        pet.setTame(true);
        pet.setOwnerUUID(UUID.randomUUID());
        pet.setTarget(player);
        var ally = spawn(h, EntityType.ZOMBIE, centre.add(1.3, 0, 0));
        var scoreboard = h.getLevel().getScoreboard();
        var team = scoreboard.addPlayerTeam("sword_echo_audit");
        scoreboard.addPlayerToTeam(player.getScoreboardName(), team);
        scoreboard.addPlayerToTeam(ally.getScoreboardName(), team);
        try {
            player.charge = .6F;
            player.attack(primary);
            tick(player);
            assertHealth(h, first, 20, "An undercharged hit does not spend Echo");
            player.charge = 1;
            primary.invulnerableTime = 0;
            var cancel = new CancelSwordEvents(primary, true);
            MinecraftForge.EVENT_BUS.register(cancel);
            try {
                player.attack(primary);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(cancel);
            }
            tick(player);
            h.assertTrue(cancel.seen, "The late damage cancellation ran");
            assertHealth(h, first, 20, "Canceled damage leaves Echo armed");

            primary.invulnerableTime = 0;
            primary.setAbsorptionAmount(20);
            player.attack(primary);
            tick(player);
            assertHealth(h, first, 20, "Absorption without HP loss leaves Echo armed");

            primary.setHealth(3);
            primary.setAbsorptionAmount(0);
            primary.invulnerableTime = 0;
            player.attack(primary);
            tick(player);
            assertHealth(h, first, 18.5F, "The nearest eligible enemy receives half the actual HP lost");
            assertHealth(h, second, 19.25F, "The second enemy receives a quarter without an additional sword multiplier");
            assertHealth(h, third, 20, "The chain stops after two targets");
            assertHealth(h, ally, 20, "The closer allied mob is skipped");
            assertHealth(h, pet, 20, "The closer tamed animal is skipped even when it targets the player");
            h.assertTrue(!SwordAbilities.activate(player) && player.cooldownNotice(6),
                    "The confirmed hit starts the six-second cooldown and reports it");
        } finally {
            scoreboard.removePlayerTeam(team);
            for (var entity : List.of(primary, first, second, third, pet, ally)) entity.discard();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void executionConsumesEchoWithTheOrdinarySwordDamageCap(GameTestHelper h) {
        TestPlayer player = player(h);
        unlockEcho(h, player);
        h.assertTrue(SwordAbilities.activate(player), "Echo arms before the charged execution");
        Vec3 centre = player.position().add(0, 0, 1.5);
        var warden = bare(EntityType.WARDEN, h.getLevel(), 500, centre);
        var first = spawnWithHealth(h, EntityType.ZOMBIE, centre.add(2, 0, 0), 100);
        var second = spawnWithHealth(h, EntityType.ZOMBIE, centre.add(3, 0, 0), 100);
        try {
            player.attack(warden);
            tick(player);
            h.assertTrue(!warden.isAlive(), "The real stage V attack executed the Warden");
            assertHealth(h, first, 72, "Execution Echo uses the ordinary 10 × 4 × 1.4 sword cap at 50 percent");
            assertHealth(h, second, 86, "Execution Echo uses the same cap at 25 percent");
            h.assertTrue(!SwordAbilities.activate(player) && player.cooldownNotice(6),
                    "The charged execution consumes Echo and starts the cooldown");
        } finally {
            warden.discard();
            first.discard();
            second.discard();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void oldUnderwaterSelectionClearsWithoutLosingEcho(GameTestHelper h) {
        var player = player(h);
        var abilities = new CompoundTag();
        abilities.putString("Selected", "LUNGE");
        abilities.putLong("LungeReady", 60);
        abilities.putBoolean("WardenSwordDefeat", true);
        var persisted = new CompoundTag();
        persisted.put("adaptationwheel_sword_abilities", abilities);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, persisted);
        var state = AdaptationEvents.state(player);
        String drowning = "damage:minecraft:drown";
        state.setStage(drowning, 4, AdaptationProfile.SUFFOCATION);
        var startingPosition = player.position();

        h.assertTrue(SwordAbilities.status(player).selected() == Ability.NONE && SwordAbilities.status(player).echoUnlocked(),
                "A retired ability selection falls back to none and keeps the earned Echo unlock");
        h.assertTrue(!SwordAbilities.activate(player) && player.position().equals(startingPosition),
                "Pressing the ability key with an old selection does not move the player");
        h.assertTrue(state.stage(drowning) == 4, "The shared protection keeps its earned stage");
        h.assertTrue(SwordAbilities.select(player, Ability.ECHO) && SwordAbilities.activate(player),
                "Echo can still be selected and armed from the old save");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void sameTickHealingDoesNotReduceEcho(GameTestHelper h) {
        TestPlayer player = player(h);
        unlockEcho(h, player);
        h.assertTrue(SwordAbilities.activate(player), "Echo must arm");
        Vec3 centre = player.position().add(0, 0, 1.5);
        var primary = bare(EntityType.CREEPER, h.getLevel(), 40, centre);
        var first = spawn(h, EntityType.ZOMBIE, centre.add(2, 0, 0));
        var second = spawn(h, EntityType.ZOMBIE, centre.add(3, 0, 0));
        try {
            player.attack(primary);
            float damage = 40 - primary.getHealth();
            h.assertTrue(damage > 4, "Expected a charged hit before the heal");
            primary.heal(4);
            assertHealth(h, primary, 44 - damage, "The primary must receive the full heal before the tick ends");
            tick(player);
            assertHealth(h, first, 20 - damage / 2, "The first echo uses the original hit");
            assertHealth(h, second, 20 - damage / 4, "The second echo uses the same original hit");
        } finally {
            primary.discard();
            first.discard();
            second.discard();
        }
        h.succeed();
    }

    private static void unlockEcho(GameTestHelper h, TestPlayer player) {
        learnWarden(h, player);
        killWarden(player);
        tick(player);
        h.assertTrue(SwordAbilities.select(player, Ability.ECHO), "A Warden sword defeat at stage V must unlock Echo");
    }

    private static void learnWarden(GameTestHelper h, TestPlayer player) {
        var state = AdaptationEvents.state(player);
        state.hit(WARDEN, true);
        for (int time = 0; time < 40_000 && state.stage(WARDEN) < 5; time++) state.tick();
        h.assertTrue(state.existenceAdapted(WARDEN), "Test prerequisite: stage V against the Warden");
    }

    private static void killWarden(TestPlayer player) {
        var warden = bare(EntityType.WARDEN, player.serverLevel(), 500, player.position());
        warden.hurt(player.damageSources().playerAttack(player), 1000);
        warden.discard();
    }

    private static void assertDamage(GameTestHelper h, TestPlayer player, EntityType<? extends Mob> type, float damage) {
        var mob = bare(type, h.getLevel(), 50, player.position());
        mob.hurt(player.damageSources().playerAttack(player), 10);
        assertHealth(h, mob, 50 - damage, "Expected familiarity and energy at the current stage");
    }

    private static void assertHealth(GameTestHelper h, Mob mob, float expected, String message) {
        h.assertTrue(Math.abs(mob.getHealth() - expected) < 1E-4, message + " (HP " + mob.getHealth() + ")");
    }

    private static <T extends Mob> T spawn(GameTestHelper h, EntityType<T> type, Vec3 point) {
        return spawnWithHealth(h, type, point, 20);
    }

    private static <T extends Mob> T spawnWithHealth(GameTestHelper h, EntityType<T> type, Vec3 point, float health) {
        T mob = bare(type, h.getLevel(), health, point);
        h.assertTrue(h.getLevel().addFreshEntity(mob), "Expected a queryable " + type);
        return mob;
    }

    private static <T extends Mob> T bare(EntityType<T> type, ServerLevel level, float health, Vec3 point) {
        T mob = type.create(level);
        mob.setPos(point);
        mob.setNoAi(true);
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(health);
        mob.getAttribute(Attributes.ARMOR).setBaseValue(0);
        mob.setHealth(health);
        return mob;
    }

    private static TestPlayer player(GameTestHelper h) {
        var player = new TestPlayer(h.getLevel());
        var position = h.absolutePos(new BlockPos(1, 0, 1)).atY(h.getLevel().getMaxBuildHeight() - 16);
        player.setPos(Vec3.atBottomCenterOf(position));
        player.setYRot(0);
        player.setXRot(0);
        return player;
    }

    private static void tick(TestPlayer player) {
        ExterminationSwordEvents.swordTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
    }

    public static final class CancelSwordEvents {
        private final Mob target;
        private final boolean cancelDamage;
        private boolean seen;

        CancelSwordEvents(Mob target, boolean cancelDamage) {
            this.target = target;
            this.cancelDamage = cancelDamage;
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void damage(LivingDamageEvent event) {
            if (cancelDamage && event.getEntity() == target) {
                seen = true;
                event.setCanceled(true);
            }
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void death(LivingDeathEvent event) {
            if (!cancelDamage && event.getEntity() == target) {
                seen = true;
                target.setHealth(1);
                event.setCanceled(true);
            }
        }
    }

    private static final class TestPlayer extends FakePlayer {
        private Component notice;
        float charge = 1;

        TestPlayer(ServerLevel level) {
            super(level, new GameProfile(UUID.randomUUID(), "SwordAbility"));
            setItemSlot(EquipmentSlot.HEAD, new ItemStack(AdaptationWheel.WHEEL.get()));
            setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(AdaptationWheel.EXTERMINATION_SWORD.get()));
        }

        @Override public float getAttackStrengthScale(float partialTick) { return charge; }
        @Override public void displayClientMessage(Component message, boolean actionBar) { notice = message; }
        boolean cooldownNotice(long seconds) {
            return notice != null && notice.getContents() instanceof TranslatableContents text
                    && text.getKey().equals("sword.adaptationwheel.cooldown")
                    && text.getArgs().length == 1 && text.getArgs()[0].equals(seconds);
        }
    }
}
