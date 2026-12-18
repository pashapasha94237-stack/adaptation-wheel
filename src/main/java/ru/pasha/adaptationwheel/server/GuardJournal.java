package ru.pasha.adaptationwheel.server;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec2;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.Event;
import ru.pasha.adaptationwheel.net.GuardHit;
import ru.pasha.adaptationwheel.net.WheelNetwork;
import ru.pasha.adaptationwheel.server.AdaptationEvents.Mitigation;

/** Server-thread only. A hurt proposal becomes a contact when it reaches final damage,
 * or when the wheel itself cancels it. Cooldown hits and foreign cancellations earn no journal credit. */
final class GuardJournal {
    private static final Map<ServerPlayer,Frame> FRAMES = new WeakHashMap<>();
    private static final int MAX_PENDING_HURTS = 16;
    private record Hurt(LivingHurtEvent event, Mitigation guard) {}
    private record Sample(Mitigation guard, String attacker, float before, Event event, Vec2 pulse) {}

    private static final class Frame {
        final ArrayDeque<Hurt> hurts = new ArrayDeque<>();
        Sample sample;
        float beforeHeal = Float.NaN;
        GuardHit total;
        Vec2 pulse;

        void begin(ServerPlayer player, DamageSource raw, Mitigation guard, Event event, boolean blocked) {
            settle(player.getHealth());
            DamageSource source = ModAttackCompatibility.impactSource(player,raw);
            var attacker = source.getEntity();
            if(attacker == null && source.getDirectEntity() instanceof LivingEntity living) attacker = living;
            String id = attacker == null || attacker == player ? "" : BuiltInRegistries.ENTITY_TYPE.getKey(attacker.getType()).toString();
            sample = new Sample(guard,id,player.getHealth(),event,blocked ? direction(player,source) : null);
        }

        void settle(float health) {
            Sample hit = sample;
            if(hit == null) return;
            sample = null;
            float after = Float.isNaN(beforeHeal) ? health : beforeHeal;
            beforeHeal = Float.NaN;
            boolean blocked = hit.pulse() != null;
            if(hit.event().isCanceled() != blocked) return;
            float expected = blocked ? 0 : ((LivingDamageEvent)hit.event()).getAmount();
            if(blocked && pulse == null) pulse = hit.pulse();
            // The event amount only validates the observation. Armor, absorption and overkill
            // can all make a comparison with the original attack amount misleading.
            float loss = hit.before() - after;
            if(loss < 0 || Math.abs(loss - Math.min(hit.before(),expected)) > .001f) loss = -1;
            var guard = hit.guard();
            var row = new GuardHit(guard.sourceKey(),hit.attacker(),guard.key(),guard.stage(),guard.percent(),loss,1);
            total = total == null ? row : combine(total,row);
        }
    }

    private GuardJournal() {}

    private static GuardHit combine(GuardHit all, GuardHit next) {
        boolean sameSource = all.sourceKey().equals(next.sourceKey());
        boolean sameAttacker = all.attackerType().equals(next.attackerType());
        boolean sameGuard = all.protectionKey().equals(next.protectionKey()) && all.stage() == next.stage()
                && all.percent() == next.percent();
        boolean known = all.healthLoss() >= 0 && next.healthLoss() >= 0;
        return new GuardHit(sameSource ? all.sourceKey() : "damage:adaptationwheel:mixed",
                sameAttacker ? all.attackerType() : "", sameGuard ? all.protectionKey() : "",
                sameGuard ? all.stage() : 0, sameGuard ? all.percent() : 0,
                known ? all.healthLoss() + next.healthLoss() : -1, Math.min(Integer.MAX_VALUE - 1,all.contacts()) + 1);
    }

    static Vec2 direction(ServerPlayer player, DamageSource source) {
        var point = source.getSourcePosition();
        double x = point == null ? 0 : point.x - player.getX();
        double z = point == null ? 0 : point.z - player.getZ();
        if(x == 0 && z == 0 && source.getEntity() != null) {
            x = source.getEntity().getX() - player.getX();
            z = source.getEntity().getZ() - player.getZ();
        }
        double length = Math.hypot(x,z);
        return length > 0 && Double.isFinite(length) ? new Vec2((float)(x/length),(float)(z/length)) : Vec2.ZERO;
    }

    private static boolean connected(ServerPlayer player) {
        return player.connection != null && !(player instanceof FakePlayer);
    }

    static void blocked(ServerPlayer player, DamageSource source, Mitigation guard, Event event) {
        CombatObserver.blocked(player, guard.key(), event);
        if(connected(player)) FRAMES.computeIfAbsent(player,p -> new Frame()).begin(player,source,guard,event,true);
    }

    static void hurt(ServerPlayer player, LivingHurtEvent event, Mitigation guard) {
        if(!connected(player)) return;
        var hurts = FRAMES.computeIfAbsent(player,p -> new Frame()).hurts;
        // Usually a single entry. Nested hurt calls unwind in reverse order. Foreign
        // cancellations may leave proposals without a corresponding damage callback.
        if(hurts.size() == MAX_PENDING_HURTS) hurts.removeFirst();
        hurts.addLast(new Hurt(event,guard));
    }

    static void damage(ServerPlayer player, LivingDamageEvent event) {
        Frame frame = FRAMES.get(player);
        if(frame == null) return;
        for(var it = frame.hurts.descendingIterator(); it.hasNext();) {
            var hurt = it.next();
            if(hurt.event().isCanceled() || hurt.event().getAmount() <= 0) { it.remove(); continue; }
            if(hurt.event().getSource() == event.getSource()) {
                it.remove();
                frame.begin(player,event.getSource(),hurt.guard(),event,false);
                return;
            }
        }
    }

    static void beforeHeal(ServerPlayer player) {
        Frame frame = FRAMES.get(player);
        if(frame != null && frame.sample != null && Float.isNaN(frame.beforeHeal)) frame.beforeHeal = player.getHealth();
    }

    static void finishServerTick(MinecraftServer server) {
        if(FRAMES.isEmpty()) return;
        // Only players with proposals/receipts this tick. Packet delivery must not
        // invalidate the iterator. An integrated server shares the client process.
        for(var player : FRAMES.keySet().toArray(ServerPlayer[]::new))
            if(player.serverLevel().getServer()==server) finish(player);
    }

    static void finish(ServerPlayer player) {
        Frame frame = FRAMES.remove(player);
        if(frame == null || !connected(player) || !AdaptationEvents.active(player)) return;
        frame.settle(player.getHealth());
        if(frame.total != null) WheelNetwork.guardHit(player,frame.total);
        if(frame.pulse != null) WheelNetwork.guardPulse(player,frame.pulse.x,frame.pulse.y);
    }

    static void forget(ServerPlayer player) { FRAMES.remove(player); }
    static void clear() { FRAMES.clear(); }
}
