package ru.pasha.adaptationwheel.server;

import com.google.common.collect.MapMaker;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.item.ExterminationSwordItem;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Sword ability selection, unlocks and damage run on the server thread. */
public final class SwordAbilities {
    public enum Ability {
        NONE, ECHO
    }

    public record Status(Ability selected, boolean echoUnlocked) {}

    private static final String DATA = "adaptationwheel_sword_abilities";
    private static final String WARDEN = "mob:minecraft:warden";
    private static final int ECHO_COOLDOWN = 120;
    private static final double MAX_RANGE = 6;
    private static final Map<ServerPlayer, Combat> COMBAT = new MapMaker().weakKeys().makeMap();

    private static final class Combat {
        boolean echoArmed;
        LivingEntity primary;
        float primaryHealth;
        float confirmedDamage;
        LivingDamageEvent damage;
        LivingDeathEvent wardenDeath;
        DamageSource echoSource;
        DamageSource executionSource;
    }

    private SwordAbilities() {}

    static boolean holdsSword(Player player) {
        return player.getMainHandItem().is(AdaptationWheel.EXTERMINATION_SWORD.get());
    }

    private static CompoundTag saved(ServerPlayer player) {
        return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getCompound(DATA);
    }

    private static CompoundTag writable(ServerPlayer player) {
        CompoundTag root = player.getPersistentData();
        if (!root.contains(Player.PERSISTED_NBT_TAG, Tag.TAG_COMPOUND))
            root.put(Player.PERSISTED_NBT_TAG, new CompoundTag());
        CompoundTag persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        if (!persisted.contains(DATA, Tag.TAG_COMPOUND)) persisted.put(DATA, new CompoundTag());
        return persisted.getCompound(DATA);
    }

    public static Status status(ServerPlayer player) {
        CompoundTag data = saved(player);
        Ability selection = data.getString("Selected").equals(Ability.ECHO.name()) ? Ability.ECHO : Ability.NONE;
        return new Status(selection, data.getBoolean("WardenSwordDefeat"));
    }

    public static boolean select(ServerPlayer player, Ability selection) {
        Status status = status(player);
        if (selection == Ability.ECHO && !status.echoUnlocked()) return false;
        if (selection != status.selected()) {
            writable(player).putString("Selected", selection.name());
            Combat combat = COMBAT.get(player);
            if (combat != null) combat.echoArmed = false;
        }
        return true;
    }

    public static boolean activate(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator() || !holdsSword(player)) return false;
        if (!AdaptationEvents.active(player)) return notice(player, "wheel_required", "Equip and enable the Adaptation Wheel");
        Status status = status(player);
        return switch (status.selected()) {
            case NONE -> notice(player, "select", "Choose a sword ability in the wheel menu");
            case ECHO -> status.echoUnlocked() && armEcho(player);
        };
    }

    private static boolean armEcho(ServerPlayer player) {
        Combat combat = COMBAT.computeIfAbsent(player, ignored -> new Combat());
        if (combat.echoArmed) return notice(player, "echo_armed", "Echo is ready for the next charged hit");
        if (!ready(player, "EchoReady", ECHO_COOLDOWN)) return false;
        combat.echoArmed = true;
        notice(player, "echo_armed", "Echo is ready for the next charged hit");
        return true;
    }

    static void beforeAttack(ServerPlayer player, Entity target) {
        Combat combat = COMBAT.get(player);
        if (combat == null || !combat.echoArmed || combat.damage != null) return;
        combat.primary = null;
        combat.confirmedDamage = 0;
        if (!holdsSword(player) || !AdaptationEvents.active(player) || player.getAttackStrengthScale(.5F) < 1) return;
        if (target instanceof EnderDragonPart part) combat.primary = part.parentMob;
        else if (target instanceof LivingEntity living) combat.primary = living;
        if (combat.primary != null) combat.primaryHealth = combat.primary.getHealth();
    }

    /** Wraps the native hurt call before an execution consumes the attack event. */
    static boolean executionHit(ServerPlayer player, LivingEntity target, DamageSource source, BooleanSupplier hurt) {
        Combat combat = COMBAT.computeIfAbsent(player, ignored -> new Combat());
        combat.executionSource = source;
        try {
            return resolveExecutionHit(player, target, combat, hurt);
        } finally {
            combat.executionSource = null;
        }
    }

    private static boolean resolveExecutionHit(ServerPlayer player, LivingEntity target, Combat combat, BooleanSupplier hurt) {
        if (!combat.echoArmed || combat.damage != null) return hurt.getAsBoolean();
        beforeAttack(player, target);
        if (combat.primary != target) return hurt.getAsBoolean();
        ExterminationSwordItem.refreshHeldDamage(player);
        float ordinaryDamage = (float) player.getAttributeValue(Attributes.ATTACK_DAMAGE)
                * ExterminationSwordEvents.energyMultiplier(target)
                * ExterminationSwordEvents.familiarityMultiplier(player, target);
        boolean accepted = hurt.getAsBoolean();
        if (accepted) {
            combat.confirmedDamage = Math.max(0, Math.min(ordinaryDamage, combat.primaryHealth - target.getHealth()));
            combat.primary = null;
        } else {
            combat.damage = null;
            combat.primaryHealth = target.getHealth();
        }
        return accepted;
    }

    static void onSwordDamage(ServerPlayer player, LivingDamageEvent event) {
        Combat combat = COMBAT.get(player);
        if (combat != null && combat.echoArmed && combat.damage == null && event.getEntity() == combat.primary
                && Float.isFinite(event.getAmount()) && event.getAmount() > 0) {
            combat.primaryHealth = event.getEntity().getHealth();
            combat.damage = event;
        }
    }

    /** Vanilla calls the held sword after the accepted melee hit, before control returns to the caller. */
    public static void afterMeleeHit(ServerPlayer player, LivingEntity target) {
        Combat combat = COMBAT.get(player);
        if (combat != null && combat.primary == target && combat.damage != null) {
            combat.confirmedDamage = Math.max(0, combat.primaryHealth - target.getHealth());
            combat.primary = null;
        }
    }

    static void onSwordDefeat(ServerPlayer player, LivingDeathEvent event) {
        if (event.getEntity().getType() == EntityType.WARDEN && !saved(player).getBoolean("WardenSwordDefeat")
                && AdaptationEvents.active(player) && AdaptationEvents.state(player).existenceAdapted(WARDEN)) {
            COMBAT.computeIfAbsent(player, ignored -> new Combat()).wardenDeath = event;
        }
    }

    static void tick(ServerPlayer player) {
        Combat combat = COMBAT.get(player);
        if (combat == null) return;
        LivingDeathEvent death = combat.wardenDeath;
        combat.wardenDeath = null;
        if (death != null && !death.isCanceled() && death.getEntity().isDeadOrDying()) {
            writable(player).putBoolean("WardenSwordDefeat", true);
            notice(player, "echo_unlocked", "Sword ability unlocked: Echo");
        }
        LivingDamageEvent hit = combat.damage;
        combat.damage = null;
        combat.primary = null;
        if (combat.echoArmed && player.isAlive() && AdaptationEvents.active(player)) {
            float damage = confirmedEchoDamage(combat, hit, player);
            if (damage > 0) {
                combat.echoArmed = false;
                cooldown(player, "EchoReady", ECHO_COOLDOWN);
                echo(player, combat, hit.getEntity(), damage);
            } else if (!holdsSword(player)) {
                combat.echoArmed = false;
            }
        } else {
            combat.echoArmed = false;
        }
        if (!combat.echoArmed && combat.wardenDeath == null) COMBAT.remove(player);
    }

    private static float confirmedEchoDamage(Combat combat, LivingDamageEvent hit, ServerPlayer player) {
        if (hit == null || hit.isCanceled() || hit.getEntity().level() != player.level() || !Float.isFinite(hit.getAmount()))
            return 0;
        return Math.min(combat.confirmedDamage, hit.getAmount());
    }

    static boolean isEcho(ServerPlayer player, DamageSource source) {
        Combat combat = COMBAT.get(player);
        return combat != null && combat.echoSource == source;
    }

    static void forgetCombat(ServerPlayer player) {
        COMBAT.remove(player);
    }

    /** These strikes have their own target limits, so the surrounding-mobs splash must skip them. */
    static boolean isAbilityStrike(ServerPlayer player, DamageSource source) {
        Combat combat = COMBAT.get(player);
        return combat != null && (combat.echoSource == source || combat.executionSource == source);
    }

    private static void echo(ServerPlayer player, Combat combat, LivingEntity primary, float damage) {
        ServerLevel level = player.serverLevel();
        List<LivingEntity> candidates = new ArrayList<>(level.getEntitiesOfClass(LivingEntity.class,
                primary.getBoundingBox().inflate(MAX_RANGE), target -> target != primary && opponent(player, target)
                        && primary.distanceToSqr(target) <= MAX_RANGE * MAX_RANGE));
        candidates.sort(Comparator.<LivingEntity>comparingDouble(primary::distanceToSqr).thenComparingInt(Entity::getId));
        int strikes = 0;
        for (LivingEntity target : candidates) {
            if (!opponent(player, target)) continue;
            float amount = damage * (++strikes == 1 ? .5F : .25F);
            DamageSource source = player.damageSources().playerAttack(player);
            combat.echoSource = source;
            try {
                if (target.hurt(source, amount)) {
                    level.sendParticles(ParticleTypes.SWEEP_ATTACK, target.getX(), target.getY(.5), target.getZ(),
                            1, 0, 0, 0, 0);
                }
            } finally {
                combat.echoSource = null;
            }
            if (strikes == 2) break;
        }
    }

    private static boolean opponent(ServerPlayer player, LivingEntity target) {
        if (target == player || !target.isAlive() || !target.isAttackable() || target.isSpectator()
                || target.isInvulnerable() || player.isAlliedTo(target) || target.isAlliedTo(player)
                || target instanceof TamableAnimal tame && tame.isTame()
                || target instanceof OwnableEntity owner && owner.getOwnerUUID() != null) return false;
        if (target instanceof Player other)
            return !other.isCreative() && player.server.isPvpAllowed() && player.canHarmPlayer(other);
        return target instanceof Enemy || target instanceof Mob mob && MobAdaptations.targets(mob, player);
    }

    static int remainingCooldown(ServerPlayer player, String key, int duration) {
        long remaining = saved(player).getLong(key) - now(player);
        return remaining > 0 && remaining <= duration ? (int) remaining : 0;
    }

    private static boolean ready(ServerPlayer player, String key, int duration) {
        long remaining = remainingCooldown(player, key, duration);
        return remaining == 0 || notice(player, "cooldown", "Sword ability recharges in %s s", (remaining + 19) / 20);
    }

    static void cooldown(ServerPlayer player, String key, int duration) {
        writable(player).putLong(key, now(player) + duration);
    }

    private static long now(ServerPlayer player) {
        return player.server.overworld().getGameTime();
    }

    private static boolean notice(ServerPlayer player, String key, String fallback, Object... args) {
        player.displayClientMessage(Component.translatableWithFallback("sword.adaptationwheel." + key, fallback, args), true);
        return false;
    }
}
