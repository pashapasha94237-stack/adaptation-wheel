package ru.pasha.adaptationwheel.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import ru.pasha.adaptationwheel.client.ClientWheelState;
import ru.pasha.adaptationwheel.core.CreateHazards;
import ru.pasha.adaptationwheel.net.WheelEntry;

/** Hooks used only by the two optional Create transformers. */
public final class CreateMovement {
    private CreateMovement() {}

    public static void airflow(Entity entity, Vec3 proposed, float speed) {
        if (entity instanceof Player player && eligible(player) && speed > 0) {
            Vec3 velocity = player.getDeltaMovement();
            if (proposed.distanceToSqr(velocity) > 1e-10) {
                if (player instanceof ServerPlayer serverPlayer) {
                    if (AdaptationEvents.active(serverPlayer)) {
                        var state = AdaptationEvents.state(serverPlayer);
                        if (state.stage(CreateHazards.AIRFLOW) < 4)
                            AdaptationEvents.continuousExposure(serverPlayer, CreateHazards.AIRFLOW);
                        double remaining = state.damageMultiplier(CreateHazards.AIRFLOW);
                        if (remaining < 1) proposed = velocity.lerp(proposed, remaining);
                    }
                } else if (player.level().isClientSide) {
                    var entry = clientEntry(player, CreateHazards.AIRFLOW);
                    if (entry != null && entry.reduction() > 0) proposed = velocity.lerp(proposed, 1 - entry.reduction() / 100.0);
                }
            }
        }
        entity.setDeltaMovement(proposed);
    }

    public static boolean canEscapeCrusher(Entity entity) {
        if (!(entity instanceof Player player) || !player.isShiftKeyDown() || !eligible(player)) return false;
        if (player instanceof ServerPlayer serverPlayer) {
            if (!AdaptationEvents.active(serverPlayer)) return false;
            var state = AdaptationEvents.state(serverPlayer);
            return state.categoryEnabled(CreateHazards.CRUSH) && state.stage(CreateHazards.CRUSH) >= 4;
        }
        if (!player.level().isClientSide) return false;
        var entry = clientEntry(player, CreateHazards.CRUSH);
        return entry != null && entry.stage() >= 4;
    }

    public static VoxelShape crusherExitShape(VoxelShape original, BlockState block, BlockPos pos, CollisionContext context) {
        // Keep the entry collision. Only a crouching player already in the chamber can move out through its throat.
        if (original.isEmpty() || !(context instanceof EntityCollisionContext collision)
                || !canEscapeCrusher(collision.getEntity())
                || !(block.getBlock().getStateDefinition().getProperty("valid") instanceof BooleanProperty valid)
                || !block.getValue(valid)) return original;
        return collision.getEntity().getBoundingBox().intersects(new AABB(pos)) ? Shapes.empty() : original;
    }

    private static boolean eligible(Player player) {
        return player.isAlive() && !player.isSpectator() && AdaptationEvents.equipped(player);
    }

    private static WheelEntry clientEntry(Player player, String key) {
        if (!player.isLocalPlayer()) return null;
        var state = ClientWheelState.get(player.getId());
        if (state == null || !state.enabled() || !state.equipped()) return null;
        var entry = state.entry(key);
        return entry != null && entry.enabled() ? entry : null;
    }
}
