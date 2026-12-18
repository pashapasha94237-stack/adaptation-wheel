package ru.pasha.adaptationwheel.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Private cues. No target data is broadcast to other players. */
public final class TrailNetwork {
    public enum Kind { IMPACT, FOOTPRINT, SILHOUETTE, BOUNTY }
    public record Cue(Kind kind,ResourceLocation dimension,int target,Vec3 point,float angle,int ticks,boolean player) {
        void encode(FriendlyByteBuf buffer) {
            buffer.writeEnum(kind);
            buffer.writeResourceLocation(dimension);
            buffer.writeVarInt(target);
            buffer.writeDouble(point.x).writeDouble(point.y).writeDouble(point.z);
            buffer.writeFloat(angle);
            buffer.writeVarInt(ticks).writeBoolean(player);
        }

        static Cue decode(FriendlyByteBuf buffer) {
            Kind kind = buffer.readEnum(Kind.class);
            var dim = buffer.readResourceLocation();
            int target = buffer.readVarInt();
            Vec3 point = new Vec3(buffer.readDouble(),buffer.readDouble(),buffer.readDouble());
            float angle = buffer.readFloat();
            int ticks = buffer.readVarInt();
            boolean player = buffer.readBoolean();
            if (!Double.isFinite(point.lengthSqr()) || !Float.isFinite(angle) || ticks < 0 || ticks > 60)
                throw new IllegalArgumentException("Invalid wheel trail cue");
            return new Cue(kind,dim,target,point,angle,ticks,player);
        }
    }

    private static SimpleChannel channel;

    private TrailNetwork() {}

    static void register(SimpleChannel wheelChannel,int id) {
        channel = wheelChannel;
        channel.messageBuilder(Cue.class,id,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Cue::encode).decoder(Cue::decode).consumerMainThread((cue,context) -> {
                    var source = context.get().getNetworkManager();
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT,() -> () -> Client.receive(source,cue));
                    context.get().setPacketHandled(true);
                }).add();
    }

    public static void send(ServerPlayer viewer,Kind kind,int entity,Vec3 point,float angle,int ticks,boolean player) {
        if (channel == null || viewer.connection == null || !viewer.connection.connection.isConnected()) return;
        channel.send(PacketDistributor.PLAYER.with(() -> viewer),
                new Cue(kind,viewer.level().dimension().location(),entity,point,angle,ticks,player));
    }

    public static void bounty(ServerPlayer viewer,int remaining) {
        send(viewer,Kind.BOUNTY,0,Vec3.ZERO,0,remaining,false);
    }

    private static final class Client {
        static void receive(net.minecraft.network.Connection connection,Cue cue) {
            ru.pasha.adaptationwheel.client.TrailClient.receive(connection,cue);
        }
    }
}
