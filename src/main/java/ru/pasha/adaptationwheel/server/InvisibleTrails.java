package ru.pasha.adaptationwheel.server;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.pasha.adaptationwheel.MetaConfig;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.net.TrailNetwork;
import ru.pasha.adaptationwheel.net.TrailNetwork.Kind;

/** Samples only nearby, visible-to-the-eye-line invisible targets of an active wearer. */
public final class InvisibleTrails {
    private static final int SAMPLE_TICKS = 4;
    private static final int MAX_TARGETS = 12;
    private static final Map<ServerPlayer,Map<UUID,Motion>> HISTORY = new WeakHashMap<>();
    private static final Map<LivingEntity,Long> ATTACKS = new WeakHashMap<>();

    private record Motion(Vec3 point,boolean grounded,long tick,long lastAttack,boolean left) {}

    private InvisibleTrails() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void damage(LivingDamageEvent event) {
        if (event.getAmount() <= 0 || !(event.getSource().getEntity() instanceof LivingEntity attacker)
                || attacker.level().isClientSide || !attacker.isInvisible() || attacker == event.getEntity()) return;
        long now = attacker.level().getGameTime();
        ATTACKS.put(attacker,now);
        if (!(event.getEntity() instanceof ServerPlayer wearer) || !canRead(wearer,attacker)
                || !MetaServer.active(wearer,MetaMechanic.UNSEEN)) return;
        int stage = AdaptationEvents.state(wearer).stage(MetaMechanic.UNSEEN.key);
        MetaServer.expose(wearer,MetaMechanic.UNSEEN);
        if (stage > 0 && wearer.distanceToSqr(attacker) <= 144 && wearer.hasLineOfSight(attacker))
            TrailNetwork.send(wearer,Kind.IMPACT,0,attacker.position(),0,20,attacker instanceof ServerPlayer);
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer wearer)
                || wearer.tickCount % SAMPLE_TICKS != 0) return;
        int stage = AdaptationEvents.state(wearer).stage(MetaMechanic.UNSEEN.key);
        if (stage < 2 || !wearer.isAlive() || wearer.isSpectator() || !MetaServer.active(wearer,MetaMechanic.UNSEEN)) {
            HISTORY.remove(wearer);
            return;
        }
        double radius = stage == 2 ? 6 : stage == 3 ? 9 : 12;
        long now = wearer.level().getGameTime();
        var old = HISTORY.getOrDefault(wearer,Map.of());
        var next = new HashMap<UUID,Motion>();
        var targets = wearer.level().getEntitiesOfClass(LivingEntity.class,wearer.getBoundingBox().inflate(radius),
                target -> target != wearer && wearer.distanceToSqr(target) <= radius*radius && canRead(wearer,target));
        targets.sort(Comparator.comparingDouble(wearer::distanceToSqr));
        for (int i = 0,read = 0; i < targets.size() && read < MAX_TARGETS; i++) {
            var target = targets.get(i);
            if (!wearer.hasLineOfSight(target)) continue;
            read++;
            var point = target.position();
            var prior = old.get(target.getUUID());
            boolean fresh = prior != null && now-prior.tick() == SAMPLE_TICKS && point.distanceToSqr(prior.point()) < 36;
            Vec3 delta = fresh ? point.subtract(prior.point()) : Vec3.ZERO;
            boolean ground = target.onGround();
            boolean landing = fresh && ground && !prior.grounded();
            boolean jumping = fresh && !ground && prior.grounded() && delta.y > .05;
            boolean player = target instanceof ServerPlayer;
            boolean walking = delta.horizontalDistanceSqr() > .025;
            boolean running = walking && (target.isSprinting() || !player && delta.horizontalDistanceSqr() > 1);
            long attack = ATTACKS.getOrDefault(target,Long.MIN_VALUE / 2);
            boolean swung = target.swinging && target.swingTime <= SAMPLE_TICKS
                    || now-attack <= SAMPLE_TICKS && (!fresh || prior.lastAttack() != attack);
            boolean left = fresh && prior.left();
            if ((running && ground || landing) && wearer.distanceToSqr(target) <= 36) {
                double yaw = Math.toRadians(target.getYRot());
                double side = left ? -.13 : .13;
                var foot = point.add(Math.cos(yaw)*side,.028,Math.sin(yaw)*side);
                TrailNetwork.send(wearer,Kind.FOOTPRINT,0,foot,target.getYRot(),20,player);
                left = !left;
            }
            if (stage == 4 && (!player || wearer.distanceToSqr(target) <= 9)) {
                reveal(wearer,target,8,player);
            } else if (stage >= 3 && (running || jumping || landing || swung
                    || stage == 4 && walking && !target.isShiftKeyDown())) {
                reveal(wearer,target,stage == 4 ? 60 : 40,player);
            }
            next.put(target.getUUID(),new Motion(point,ground,now,attack,left));
        }
        HISTORY.put(wearer,next);
    }

    private static void reveal(ServerPlayer wearer,LivingEntity target,int ticks,boolean player) {
        TrailNetwork.send(wearer,Kind.SILHOUETTE,target.getId(),Vec3.ZERO,0,ticks,player);
    }

    static boolean canRead(ServerPlayer wearer,LivingEntity target) {
        if (!target.isAlive() || !target.isInvisibleTo(wearer)) return false;
        if (target instanceof ServerPlayer player)
            return !player.isSpectator() && MetaConfig.playerTrails() && wearer.getServer() != null
                    && wearer.getServer().isPvpAllowed() && player.canHarmPlayer(wearer);
        return target instanceof Mob;
    }
}
