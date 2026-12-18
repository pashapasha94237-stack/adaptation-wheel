package ru.pasha.adaptationwheel.net;

import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.server.WorldSlash;
import ru.pasha.adaptationwheel.server.SwordAbilities;
import ru.pasha.adaptationwheel.server.SwordAbilities.Ability;
import ru.pasha.adaptationwheel.server.SwordAbilities.Status;

import java.util.Map;
import java.util.WeakHashMap;

/** The client can select or activate an ability. The server supplies all unlock and combat state. */
@Mod.EventBusSubscriber(modid = AdaptationWheel.MOD_ID)
public final class SwordAbilityNetwork {
    public enum Request {
        STATUS, CLEAR, ECHO, ACTIVATE
    }

    private record ReleaseSlash(int slot, float yaw, float pitch) {}
    private record SlashCooldown(long readyAt) {}

    private static final Map<ServerPlayer, Long> LAST_ACTIVATION = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> LAST_STATUS = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> LAST_SELECTION = new WeakHashMap<>();
    private static SimpleChannel channel;

    private SwordAbilityNetwork() {}

    /** Uses four consecutive IDs for ability requests, status, slash release and its cooldown. */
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
        wheelChannel.messageBuilder(ReleaseSlash.class, firstId + 2, NetworkDirection.PLAY_TO_SERVER)
                .encoder((release, buffer) -> buffer.writeByte(release.slot()).writeFloat(release.yaw()).writeFloat(release.pitch()))
                .decoder(buffer -> new ReleaseSlash(buffer.readUnsignedByte(), buffer.readFloat(), buffer.readFloat()))
                .consumerMainThread((release, context) -> {
                    ServerPlayer player = context.get().getSender();
                    if (player != null) WorldSlash.releaseInput(player, release.slot(), release.yaw(), release.pitch());
                    context.get().setPacketHandled(true);
                }).add();
        wheelChannel.messageBuilder(SlashCooldown.class, firstId + 3, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((cooldown, buffer) -> buffer.writeVarLong(cooldown.readyAt()))
                .decoder(buffer -> new SlashCooldown(buffer.readVarLong()))
                .consumerMainThread((cooldown, context) -> {
                    Connection connection = context.get().getNetworkManager();
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientReceiver.cooldown(connection, cooldown));
                    context.get().setPacketHandled(true);
                }).add();
    }

    public static void syncSlashCooldown(ServerPlayer player) {
        int remaining = WorldSlash.remainingCooldown(player);
        if (remaining <= 0 || channel == null || player.connection == null) return;
        Connection connection = player.connection.connection;
        if (connection == null || !connection.isConnected()) return;
        if (!connection.isMemoryConnection() && !channel.isRemotePresent(connection)) return;
        long readyAt = player.serverLevel().getGameTime() + remaining;
        channel.send(PacketDistributor.PLAYER.with(() -> player), new SlashCooldown(readyAt));
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) syncSlashCooldown(player);
    }

    @SubscribeEvent
    public static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) syncSlashCooldown(player);
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) syncSlashCooldown(player);
    }

    public static void releaseSlash(int slot, float yaw, float pitch) {
        channel.sendToServer(new ReleaseSlash(slot, yaw, pitch));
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
        static void cooldown(Connection connection, SlashCooldown cooldown) {
            ru.pasha.adaptationwheel.client.WorldSlashCooldownOverlay.receive(connection, cooldown.readyAt());
        }

        static void status(Status status) {
            ru.pasha.adaptationwheel.client.SwordAbilityScreen.receive(status);
        }
    }
}
