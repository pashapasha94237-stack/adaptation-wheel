package ru.pasha.adaptationwheel.server;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import ru.pasha.adaptationwheel.item.ExterminationSwordItem;

/** The client may hold a key. The server alone chooses the crosshair ray and its first visible hit. */
public final class ParryAim {
    private static final Map<ServerPlayer, Integer> MANUAL_UNTIL = new WeakHashMap<>();

    private ParryAim() {}

    public static void setManual(ServerPlayer player, boolean held) {
        if (held && ExterminationSwordItem.isParrying(player)) MANUAL_UNTIL.put(player, player.tickCount + 12);
        else MANUAL_UNTIL.remove(player);
    }

    public static boolean manual(ServerPlayer player) {
        return ExterminationSwordItem.isParrying(player) && MANUAL_UNTIL.getOrDefault(player, -1) >= player.tickCount;
    }

    public record Aim(Vec3 point, LivingEntity entity) {}

    public static Aim aim(ServerPlayer player, Vec3 origin) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(64));
        var level = player.serverLevel();
        Vec3 block = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getLocation();
        var hit = ProjectileUtil.getEntityHitResult(player, eye, block,
                player.getBoundingBox().expandTowards(block.subtract(eye)).inflate(1),
                e -> e instanceof LivingEntity && e.isPickable() && !e.isSpectator(), eye.distanceToSqr(block));
        Vec3 point = hit == null ? block : hit.getLocation();
        if (point.subtract(origin).dot(player.getLookAngle()) <= .01)
            return new Aim(origin.add(player.getLookAngle().scale(64)), null);
        return new Aim(point, hit == null ? null : (LivingEntity)hit.getEntity());
    }

    public static Vec3 direction(ServerPlayer player, Vec3 origin) {
        return aim(player, origin).point().subtract(origin).normalize();
    }
}
