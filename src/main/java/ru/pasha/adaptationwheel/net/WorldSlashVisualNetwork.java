package ru.pasha.adaptationwheel.net;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import ru.pasha.adaptationwheel.core.SlashPlane;
import ru.pasha.adaptationwheel.server.WorldSlash;

/** A confirmed cast's visual data. Clients never send this packet. */
public final class WorldSlashVisualNetwork {
    public static final int MAX_TARGETS = 24;
    private static SimpleChannel channel;

    private WorldSlashVisualNetwork() {}

    static void register(SimpleChannel wheelChannel, int id) {
        channel = wheelChannel;
        channel.messageBuilder(Cast.class, id, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Cast::encode).decoder(Cast::decode)
                .consumerMainThread((cast, context) -> {
                    var connection = context.get().getNetworkManager();
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                            ClientReceiver.play(connection, cast));
                    context.get().setPacketHandled(true);
                }).add();
    }

    public static void play(ServerPlayer caster, SlashPlane plane, List<Integer> targets) {
        if (channel == null) return;
        var cast = new Cast(plane, List.copyOf(targets));
        for (ServerPlayer viewer : caster.serverLevel().players()) {
            if (viewer.distanceToSqr(plane.ox, plane.oy, plane.oz) >= 192 * 192
                    || viewer.connection == null) continue;
            var connection = viewer.connection.connection;
            if (connection != null && connection.isConnected()
                    && (connection.isMemoryConnection() || channel.isRemotePresent(connection))) {
                channel.send(PacketDistributor.PLAYER.with(() -> viewer), cast);
            }
        }
    }

    private record Cast(SlashPlane plane, List<Integer> targets) {
        void encode(FriendlyByteBuf b) {
            b.writeDouble(plane.ox).writeDouble(plane.oy).writeDouble(plane.oz);
            b.writeDouble(plane.f[0]).writeDouble(plane.f[2]);
            b.writeVarInt(targets.size());
            for (int id : targets) b.writeVarInt(id);
        }

        static Cast decode(FriendlyByteBuf b) {
            double x = b.readDouble(), y = b.readDouble(), z = b.readDouble();
            double dx = b.readDouble(), dz = b.readDouble();
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || !Double.isFinite(dx) || !Double.isFinite(dz) || Math.hypot(dx, dz) < .99
                    || Math.hypot(dx, dz) > 1.01) {
                throw new IllegalArgumentException("Invalid World Slash visual plane");
            }
            int count = b.readVarInt();
            if (count < 0 || count > MAX_TARGETS) throw new IllegalArgumentException("Too many World Slash visual targets");
            List<Integer> targets = new ArrayList<>(count);
            for (int i = 0; i < count; i++) targets.add(b.readVarInt());
            return new Cast(SlashPlane.of(x, y, z, dx, 0, dz, 0,
                    WorldSlash.LENGTH, WorldSlash.SPAN, WorldSlash.THICKNESS), List.copyOf(targets));
        }
    }

    private static final class ClientReceiver {
        static void play(net.minecraft.network.Connection connection, Cast cast) {
            ru.pasha.adaptationwheel.client.WorldSlashVisual.receive(connection, cast.plane(), cast.targets());
        }
    }
}
