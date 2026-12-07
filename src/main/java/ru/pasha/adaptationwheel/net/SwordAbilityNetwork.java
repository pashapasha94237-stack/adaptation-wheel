package ru.pasha.adaptationwheel.net;

import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import ru.pasha.adaptationwheel.server.SwordAbilities;
import ru.pasha.adaptationwheel.server.SwordAbilities.Ability;
import ru.pasha.adaptationwheel.server.SwordAbilities.Status;

import java.util.Map;
import java.util.WeakHashMap;

/** The client can select or activate an ability. The server supplies all unlock and combat state. */
public final class SwordAbilityNetwork {
    public enum Request {
        STATUS, CLEAR, ECHO, ACTIVATE
    }

    private static final Map<ServerPlayer, Long> LAST_ACTIVATION = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> LAST_STATUS = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> LAST_SELECTION = new WeakHashMap<>();
    private static SimpleChannel channel;

    private SwordAbilityNetwork() {}

    /** Uses firstId for C2S and firstId + 1 for S2C on the wheel channel. */
    public static void register(SimpleChannel wheelChannel, int firstId) {
        channel = wheelChannel;
        wheelChannel.messageBuilder(Request.class, firstId, NetworkDirection.PLAY_TO_SERVER)
                .encoder((request, buffer) -> buffer.writeEnum(request))
                .decoder(buffer -> buffer.readEnum(Request.class))
                .consumerMainThread((request, context) -> {
                    ServerPlayer player = context.get().getSender();
                    if (player != null) handle(wheelChannel, player, request);
                    context.get().setPacketHandled(true);
                }).add();
        wheelChannel.messageBuilder(Status.class, firstId + 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SwordAbilityNetwork::encodeStatus)
                .decoder(SwordAbilityNetwork::decodeStatus)
                .consumerMainThread((status, context) -> {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientReceiver.status(status));
                    context.get().setPacketHandled(true);
                }).add();
    }

    public static boolean request(Connection connection, Request request) {
        if (channel == null || connection == null || !channel.isRemotePresent(connection)) return false;
        channel.sendToServer(request);
        return true;
    }

    private static void handle(SimpleChannel channel, ServerPlayer player, Request request) {
        long now = player.server.overworld().getGameTime();
        if (request == Request.ACTIVATE) {
            if (allowed(LAST_ACTIVATION, player, now, 4)) SwordAbilities.activate(player);
            return;
        }
        if (!allowed(request == Request.STATUS ? LAST_STATUS : LAST_SELECTION, player, now, 2)) return;
        switch (request) {
            case CLEAR -> SwordAbilities.select(player, Ability.NONE);
            case ECHO -> SwordAbilities.select(player, Ability.ECHO);
            case STATUS -> { }
            default -> throw new IllegalStateException("Unexpected sword ability request " + request);
        }
        channel.send(PacketDistributor.PLAYER.with(() -> player), SwordAbilities.status(player));
    }

    private static boolean allowed(Map<ServerPlayer, Long> requests, ServerPlayer player, long now, int interval) {
        Long last = requests.get(player);
        if (last != null && now >= last && now - last < interval) return false;
        requests.put(player, now);
        return true;
    }

    private static void encodeStatus(Status status, FriendlyByteBuf buffer) {
        buffer.writeEnum(status.selected());
        buffer.writeBoolean(status.echoUnlocked());
    }

    private static Status decodeStatus(FriendlyByteBuf buffer) {
        return new Status(buffer.readEnum(Ability.class), buffer.readBoolean());
    }

    private static final class ClientReceiver {
        static void status(Status status) {
            ru.pasha.adaptationwheel.client.SwordAbilityScreen.receive(status);
        }
    }
}
