package ru.pasha.adaptationwheel.server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import ru.pasha.adaptationwheel.item.BladeGuard;
import ru.pasha.adaptationwheel.net.ParryNetwork;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One straight, server-side return of a parried vanilla SonicBoom. */
final class SonicReturn {
    private static final float BOOM_DAMAGE = 10;
    private static final int RANGE = 32;
    private static final int SPEED = 2;
    private static final double RADIUS = .35;
    private static final int WINDUP = 6;
    private static final DustParticleOptions CYAN = new DustParticleOptions(new org.joml.Vector3f(.29F, .98F, 1F), .85F);
    private static final ArrayDeque<SonicReturn> ACTIVE = new ArrayDeque<>();

    private record Contact(LivingEntity target, double distance) {}

    private final ServerLevel level;
    private final ServerPlayer player;
    private final Warden warden;
    private final Vec3 direction;
    private final float damage;
    private final boolean piercing;
    private final Set<Integer> struck = new HashSet<>();
    private Vec3 front;
    private int travelled;
    private int windup = WINDUP;

    static void launch(ServerPlayer player, Warden warden) {
        var state = AdaptationEvents.state(player);
        String key = DamageCategories.forEntity(warden);
        int stage = state.stage(key);
        if (!BladeGuard.locked(player)) {
            var guard = BladeGuard.rest(player);
            ParryNetwork.pose(player, new BladeGuard.Pose(guard.pitch() - .38F, guard.yaw() * .8F), false);
        }
        if (stage < 2) return;
        boolean piercing = state.existenceAdapted(key);
        float factor = piercing ? 4F : switch (stage) {
            case 2 -> .5F;
            case 3 -> 1F;
            default -> 2F; // IV also applies when an earned V is disabled.
        };
        ACTIVE.addLast(new SonicReturn(player, warden, BOOM_DAMAGE * factor, piercing));
    }

    private SonicReturn(ServerPlayer player, Warden warden, float damage, boolean piercing) {
        this.level = player.serverLevel();
        this.player = player;
        this.warden = warden;
        this.damage = damage;
        this.piercing = piercing;
        front = player.getEyePosition();
        // Reverse the vanilla chest-to-eye ray. Both aim modes lock at the instant of parry.
        direction = ParryAim.manual(player) ? ParryAim.direction(player, front)
                : warden.position().add(0, 1.6F, 0).subtract(front).normalize();
    }

    static void tick(MinecraftServer server) {
        // A hurt callback can enqueue another wave. Advance each existing wave only once.
        for (int i = ACTIVE.size(); i > 0; i--) {
            SonicReturn wave = ACTIVE.removeFirst();
            if (wave.level.getServer() == server && wave.advance()) ACTIVE.addLast(wave);
        }
    }

    static void clear() {
        ACTIVE.clear();
    }

    private boolean advance() {
        if (!player.isAlive() || player.isSpectator() || player.level() != level) return false;
        // Let the incoming rings collapse before sending the return out along the locked ray.
        if (windup > 0) {
            double radius = .43 * windup / WINDUP;
            Vec3 focus = front.add(direction.scale(.78));
            level.sendParticles(CYAN, focus.x, focus.y, focus.z, 7, radius, radius, radius, 0);
            windup--;
            return true;
        }
        if (travelled == 0) level.playSound(null, front.x, front.y, front.z,
                SoundEvents.TRIDENT_RETURN, SoundSource.PLAYERS, 1F, .84F);
        Vec3 end = front.add(direction.scale(SPEED));
        // SonicBoom passes through blocks. Test just the current segment against live hitboxes.
        var targets = level.getEntitiesOfClass(LivingEntity.class, new AABB(front, end).inflate(RADIUS));
        // The attacking Warden can run its behavior before being added to the level.
        if (!warden.isAddedToWorld() && warden.level() == level) targets.add(warden);
        var contacts = new ArrayList<Contact>();
        for (LivingEntity target : targets) {
            if (struck.contains(target.getId()) || !opponent(target)) continue;
            AABB box = target.getBoundingBox().inflate(RADIUS);
            Vec3 entry = box.contains(front) ? front : box.clip(front, end).orElse(null);
            if (entry != null) contacts.add(new Contact(target, front.distanceTo(entry)));
        }
        contacts.sort(Comparator.comparingDouble(Contact::distance).thenComparingInt(c -> c.target().getId()));
        double length = !piercing && !contacts.isEmpty() ? contacts.get(0).distance() : SPEED;
        for (int step = 1; step <= SPEED; step++) {
            Vec3 ring = front.add(direction.scale(Math.min(step, length)));
            level.sendParticles(ParticleTypes.SONIC_BOOM, ring.x, ring.y, ring.z, 1, 0, 0, 0, 0);
            level.sendParticles(CYAN, ring.x, ring.y, ring.z, 6, .18, .18, .18, 0);
            if (step >= length) break;
        }
        for (Contact contact : contacts) {
            LivingEntity target = contact.target();
            if (!opponent(target) || !struck.add(target.getId())) continue;
            if (target.hurt(level.damageSources().sonicBoom(player), damage)) {
                double push = 1 - target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE);
                target.push(direction.x * 2.5 * push, direction.y * .5 * push, direction.z * 2.5 * push);
            }
            if (!piercing) return false;
        }
        front = end;
        travelled += SPEED;
        return travelled < RANGE;
    }

    private boolean opponent(LivingEntity target) {
        if (target == player || !target.isAlive() || !target.isAttackable() || target.isSpectator()
                || target.isInvulnerable() || player.isAlliedTo(target) || target.isAlliedTo(player)
                || target instanceof OwnableEntity pet && pet.getOwnerUUID() != null
                || target instanceof TamableAnimal tame && tame.isTame()
                || target instanceof AbstractHorse horse && horse.isTamed()) return false;
        if (target instanceof Player other)
            return !other.isCreative() && player.server.isPvpAllowed() && player.canHarmPlayer(other);
        return target instanceof Enemy || target instanceof Mob mob && MobAdaptations.targets(mob, player);
    }
}
