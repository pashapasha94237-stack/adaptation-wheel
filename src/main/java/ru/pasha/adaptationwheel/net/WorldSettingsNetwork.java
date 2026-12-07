package ru.pasha.adaptationwheel.net;

import com.electronwill.nightconfig.toml.TomlWriter;
import com.mojang.logging.LogUtils;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import ru.pasha.adaptationwheel.ConfigWatch;
import ru.pasha.adaptationwheel.WheelSettings;
import ru.pasha.adaptationwheel.WheelSettings.Change;
import ru.pasha.adaptationwheel.WheelSettings.Result;
import ru.pasha.adaptationwheel.WheelSettings.Scope;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** Edits only the wheel's three SERVER specs. Client and online-advisor settings are never accepted by this channel. */
public final class WorldSettingsNetwork {
    private static final int MAX_EDIT_BYTES = 28_000, MAX_SETTINGS = 256, MAX_KEY_LENGTH = 128, MAX_SYNC_BYTES = 750_000;
    private static final Map<ServerPlayer, Long> REFRESHES = new WeakHashMap<>(), SAVES = new WeakHashMap<>();

    private WorldSettingsNetwork() {}

    static void register(SimpleChannel channel) {
        channel.messageBuilder(Refresh.class, 14, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p, b) -> {}).decoder(b -> new Refresh()).consumerMainThread((p, ctx) -> {
                    ServerPlayer player = ctx.get().getSender();
                    if (player != null && allowedNow(REFRESHES, player, 20)) {
                        for (Scope scope : Scope.values()) if (scope.world) sync(channel, player, scope);
                    }
                    ctx.get().setPacketHandled(true);
                }).add();
        channel.messageBuilder(Edit.class, 15, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Edit::encode).decoder(Edit::decode).consumerMainThread((edit, ctx) -> {
                    ServerPlayer player = ctx.get().getSender();
                    if (player != null) handle(channel, player, edit);
                    ctx.get().setPacketHandled(true);
                }).add();
        channel.messageBuilder(Snapshot.class, 16, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Snapshot::encode).decoder(Snapshot::decode).consumerMainThread((p, ctx) -> {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientMessages.sync(p));
                    ctx.get().setPacketHandled(true);
                }).add();
        channel.messageBuilder(Reply.class, 17, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Reply::encode).decoder(Reply::decode).consumerMainThread((p, ctx) -> {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientMessages.reply(p));
                    ctx.get().setPacketHandled(true);
                }).add();
    }

    static void request(SimpleChannel channel) { channel.sendToServer(new Refresh()); }

    static boolean save(SimpleChannel channel, int id, Scope scope, Map<String, Change> changes) {
        if (changes.size() > MAX_SETTINGS) return false;
        int size = 16;
        for (var item : changes.entrySet()) {
            size += item.getKey().getBytes(StandardCharsets.UTF_8).length + 9;
            size += item.getValue().before().getBytes(StandardCharsets.UTF_8).length;
            size += item.getValue().after().getBytes(StandardCharsets.UTF_8).length;
            if (size > MAX_EDIT_BYTES || item.getKey().length() > MAX_KEY_LENGTH
                    || item.getValue().before().length() > WheelSettings.MAX_TEXT
                    || item.getValue().after().length() > WheelSettings.MAX_TEXT) return false;
        }
        channel.sendToServer(new Edit(id, scope, Map.copyOf(changes)));
        return true;
    }

    private static boolean allowedNow(Map<ServerPlayer, Long> times, ServerPlayer player, int interval) {
        long tick = player.serverLevel().getServer().overworld().getGameTime();
        if (tick - times.getOrDefault(player, -100L) < interval) return false;
        times.put(player, tick);
        return true;
    }

    private static boolean canEdit(ServerPlayer player) {
        var server = player.getServer();
        return server != null && (player.hasPermissions(2) || server.isSingleplayerOwner(player.getGameProfile()));
    }

    public static Result apply(ServerPlayer player, Scope scope, Map<String, Change> changes) {
        if (!scope.world || !canEdit(player)) return Result.DENIED;
        var config = ConfigWatch.loaded(scope.spec);
        return config == null || config.getType() != net.minecraftforge.fml.config.ModConfig.Type.SERVER
                ? Result.UNAVAILABLE : WheelSettings.apply(scope, changes);
    }

    private static void handle(SimpleChannel channel, ServerPlayer player, Edit edit) {
        Result result = allowedNow(SAVES, player, 6) ? apply(player, edit.scope(), edit.changes()) : Result.BUSY;
        if (result == Result.SAVED) {
            Snapshot snapshot = snapshot(edit.scope());
            for (ServerPlayer viewer : player.serverLevel().getServer().getPlayerList().getPlayers())
                sendSnapshot(channel, viewer, edit.scope(), snapshot);
        } else if (result == Result.CONFLICT) {
            sync(channel, player, edit.scope());
        }
        channel.send(PacketDistributor.PLAYER.with(() -> player), new Reply(edit.id(), result));
    }

    private static void sync(SimpleChannel channel, ServerPlayer player, Scope scope) {
        sendSnapshot(channel, player, scope, player.connection.connection.isMemoryConnection() ? null : snapshot(scope));
    }

    private static void sendSnapshot(SimpleChannel channel, ServerPlayer player, Scope scope, Snapshot snapshot) {
        var connection = player.connection.connection;
        if (connection.isMemoryConnection()) {
            // The integrated server and its host share the same Forge spec. Only notify the host's UI.
            channel.send(PacketDistributor.PLAYER.with(() -> player), new Snapshot(scope, new byte[0]));
        } else if (snapshot != null && channel.isRemotePresent(connection)) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), snapshot);
        }
    }

    private static Snapshot snapshot(Scope scope) {
        if (!scope.world) return null;
        var config = ConfigWatch.loaded(scope.spec);
        if (config == null || config.getConfigData() == null) return null;
        try {
            byte[] data = new TomlWriter().writeToString(config.getConfigData()).getBytes(StandardCharsets.UTF_8);
            return data.length <= MAX_SYNC_BYTES ? new Snapshot(scope, data) : null;
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("Could not sync wheel world settings for {}", scope, failure);
            return null;
        }
    }

    private record Refresh() {}

    private record Edit(int id, Scope scope, Map<String, Change> changes) {
        void encode(FriendlyByteBuf b) {
            b.writeVarInt(id);
            b.writeEnum(scope);
            b.writeVarInt(changes.size());
            changes.forEach((key, value) -> {
                b.writeUtf(key, MAX_KEY_LENGTH);
                b.writeUtf(value.before(), WheelSettings.MAX_TEXT);
                b.writeUtf(value.after(), WheelSettings.MAX_TEXT);
            });
        }

        static Edit decode(FriendlyByteBuf b) {
            if (b.readableBytes() > MAX_EDIT_BYTES) throw new IllegalArgumentException("Wheel settings packet too large");
            int id = b.readVarInt();
            Scope scope = b.readEnum(Scope.class);
            int count = b.readVarInt();
            if (count < 0 || count > MAX_SETTINGS) throw new IllegalArgumentException("Invalid wheel settings count");
            Map<String, Change> values = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                String key = b.readUtf(MAX_KEY_LENGTH);
                Change value = new Change(b.readUtf(WheelSettings.MAX_TEXT), b.readUtf(WheelSettings.MAX_TEXT));
                if (values.putIfAbsent(key, value) != null) throw new IllegalArgumentException("Repeated wheel setting");
            }
            return new Edit(id, scope, values);
        }
    }

    private record Snapshot(Scope scope, byte[] data) {
        void encode(FriendlyByteBuf b) { b.writeEnum(scope); b.writeByteArray(data); }
        static Snapshot decode(FriendlyByteBuf b) { return new Snapshot(b.readEnum(Scope.class), b.readByteArray(MAX_SYNC_BYTES)); }
    }

    private record Reply(int id, Result result) {
        void encode(FriendlyByteBuf b) { b.writeVarInt(id); b.writeEnum(result); }
        static Reply decode(FriendlyByteBuf b) { return new Reply(b.readVarInt(), b.readEnum(Result.class)); }
    }

    private static final class ClientMessages {
        static void sync(Snapshot snapshot) {
            if (!snapshot.scope().world) return;
            if (!net.minecraft.client.Minecraft.getInstance().hasSingleplayerServer()) {
                var config = ConfigWatch.loaded(snapshot.scope().spec);
                if (config == null || snapshot.data().length == 0) return;
                config.acceptSyncedConfig(snapshot.data());
            }
            ru.pasha.adaptationwheel.client.WheelSettingsScreen.worldUpdated(snapshot.scope());
        }

        static void reply(Reply reply) {
            // Quick learning toggles use negative IDs, separate from the settings editor.
            if (reply.id() < 0) ru.pasha.adaptationwheel.client.LearningScreen.worldSaved(reply.id(), reply.result());
            else ru.pasha.adaptationwheel.client.WheelSettingsScreen.worldSaved(reply.id(), reply.result());
        }
    }
}
