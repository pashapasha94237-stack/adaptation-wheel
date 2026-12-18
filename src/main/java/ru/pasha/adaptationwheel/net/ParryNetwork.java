package ru.pasha.adaptationwheel.net;

import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import ru.pasha.adaptationwheel.item.BladeGuard;
import ru.pasha.adaptationwheel.server.ParryAim;

public final class ParryNetwork {
    private record Aim(boolean held) {}
    private record Arm(int player, float pitch, float yaw, float roll, boolean impact) {}
    private static SimpleChannel channel;

    private ParryNetwork() {}

    static void register(SimpleChannel wheel, int firstId) {
        channel = wheel;
        channel.messageBuilder(Aim.class, firstId, NetworkDirection.PLAY_TO_SERVER)
                .encoder((aim, buf) -> buf.writeBoolean(aim.held))
                .decoder(buf -> new Aim(buf.readBoolean()))
                .consumerMainThread((aim, ctx) -> {
                    var player = ctx.get().getSender();
                    if (player != null) ParryAim.setManual(player, aim.held);
                    ctx.get().setPacketHandled(true);
                }).add();
        channel.messageBuilder(Arm.class, firstId + 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((arm, buf) -> buf.writeVarInt(arm.player).writeFloat(arm.pitch).writeFloat(arm.yaw).writeFloat(arm.roll).writeBoolean(arm.impact))
                .decoder(buf -> new Arm(buf.readVarInt(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readBoolean()))
                .consumerMainThread((arm, ctx) -> {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.accept(arm));
                    ctx.get().setPacketHandled(true);
                }).add();
    }

    public static void aim(Connection connection, boolean held) {
        if (channel != null && (connection.isMemoryConnection() || channel.isRemotePresent(connection)))
            channel.sendToServer(new Aim(held));
    }

    public static void pose(ServerPlayer player, BladeGuard.Pose pose, boolean impact) {
        BladeGuard.move(player, pose, impact);
        if (player.connection == null || !player.connection.connection.isConnected()) return;
        channel.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
                new Arm(player.getId(), pose.pitch(), pose.yaw(), pose.roll(), impact));
    }

    private static final class Client {
        static void accept(Arm arm) {
            var level = net.minecraft.client.Minecraft.getInstance().level;
            if (level != null && level.getEntity(arm.player) instanceof net.minecraft.world.entity.player.Player player)
                BladeGuard.move(player, new BladeGuard.Pose(arm.pitch, arm.yaw, arm.roll), arm.impact);
        }
    }
}
