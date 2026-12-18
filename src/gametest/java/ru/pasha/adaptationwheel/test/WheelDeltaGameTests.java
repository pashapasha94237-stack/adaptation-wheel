package ru.pasha.adaptationwheel.test;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.AdaptationProfile;
import ru.pasha.adaptationwheel.net.WheelEntry;
import ru.pasha.adaptationwheel.net.WheelNetwork;
import ru.pasha.adaptationwheel.server.AdaptationEvents;

@GameTestHolder(AdaptationWheel.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WheelDeltaGameTests {
    private static final ResourceLocation CHANNEL=new ResourceLocation(AdaptationWheel.MOD_ID,"state");
    private static final String BOSS="mob:minecraft:warden";
    private static final String OLD="damage:wheeltest:old";
    private static final String SECRET="damage:wheeltest:private_row";

    @GameTest(template="empty")
    public static void wheelStateSendsOwnerDeltasAndVisualOnlyToWatchers(GameTestHelper helper) throws Exception {
        var owner=peer(helper,"DeltaOwner");
        var watcher=peer(helper,"DeltaWatcher");
        try {
            owner.player.setItemSlot(EquipmentSlot.HEAD,new ItemStack(AdaptationWheel.WHEEL.get()));
            var state=AdaptationEvents.state(owner.player);
            state.setStage(OLD,4,AdaptationProfile.FIRE);
            state.setStage(BOSS,4,AdaptationProfile.MAGIC);
            state.hit(BOSS,true,AdaptationProfile.MAGIC);
            state.setStage(SECRET,4,AdaptationProfile.COLD);

            WheelNetwork.sendTo(owner.player,owner.player);
            var initial=owner.only(0).decode("StatePacket");
            helper.assertTrue(flag(initial,"full") && keys(initial).equals(List.of(OLD,BOSS,SECRET)),
                "Only the owner gets the complete ordered baseline");
            WheelNetwork.sendTo(owner.player,watcher.player);
            var remote=watcher.only(22);
            var visual=remote.decode("VisualPacket");
            helper.assertTrue(watcher.frames.stream().map(Frame::id).toList().equals(List.of(22,7))
                    && remote.bytes.length<32 && flag(visual,"existence") && flag(visual,"equipped"),
                "Tracking gets a short visual update and the skin, without the adaptation history");

            owner.frames.clear();
            state.tick();
            WheelNetwork.sync(owner.player);
            var delta=owner.only(0).decode("StatePacket");
            helper.assertTrue(!flag(delta,"full") && keys(delta).equals(List.of(BOSS)) && rows(delta).get(0).work()>0
                    && rows(delta).get(0).progressing() && sequence(delta)==sequence(initial)+1,
                "Only the advancing row is sent, with its exact new work and progress flags");
            owner.frames.clear();
            WheelNetwork.sync(owner.player);
            var heartbeat=owner.only(0);
            helper.assertTrue(keys(heartbeat.decode("StatePacket")).isEmpty() && heartbeat.bytes.length<32,
                "Unchanged rows stay out of subsequent time samples");

            owner.frames.clear();
            state.forget(OLD);
            state.setStage(OLD,4,AdaptationProfile.FIRE);
            state.forget(SECRET);
            WheelNetwork.sync(owner.player);
            var moved=owner.only(0).decode("StatePacket");
            helper.assertTrue(keys(moved).equals(List.of(OLD)) && removed(moved).containsAll(List.of(OLD,SECRET)),
                "A recreated key moves to the tail and a discarded key is removed");
            owner.frames.clear();
            state.reset();
            WheelNetwork.sync(owner.player);
            var reset=owner.only(0).decode("StatePacket");
            helper.assertTrue(keys(reset).isEmpty() && removed(reset).containsAll(List.of(BOSS,OLD)),
                "Reset removes the remaining rows from an established baseline");
            owner.frames.clear();
            WheelNetwork.sendTo(owner.player,owner.player);
            var newBase=owner.only(0).decode("StatePacket");
            helper.assertTrue(flag(newBase,"full") && keys(newBase).isEmpty(),
                "Re-establishing the baseline sends a complete empty snapshot");
        } finally {
            WheelNetwork.forget(owner.player);
            WheelNetwork.forget(watcher.player);
        }
        helper.succeed();
    }

    @GameTest(template="empty")
    public static void largeWheelUpdatesFitVanillaPayloadAndKeepOrder(GameTestHelper helper) throws Exception {
        var owner=peer(helper,"ChunkedWheel");
        try {
            var state=AdaptationEvents.state(owner.player);
            List<String> expected=new ArrayList<>();
            for (int i=0;i<4600;i++) {
                String key="damage:wheeltest:"+"long_key_".repeat(17)+i;
                state.setStage(key,4,AdaptationProfile.FIRE);
                expected.add(key);
            }
            WheelNetwork.sendTo(owner.player,owner.player);
            List<Frame> parts=owner.frames.stream().filter(frame -> frame.id==0).toList();
            helper.assertTrue(parts.size()>1,"The large owner history must be split");
            List<String> received=new ArrayList<>();
            for (int i=0;i<parts.size();i++) {
                var part=parts.get(i);
                var decoded=part.decode("StatePacket");
                helper.assertTrue(part.bytes.length<=768*1024 && (Integer)value(decoded,"chunk")==i && sequence(decoded)==1
                        && flag(decoded,"full") && flag(decoded,"last")== (i==parts.size()-1),
                    "Every part fits the vanilla payload and has the correct batch metadata");
                received.addAll(keys(decoded));
            }
            helper.assertTrue(received.equals(expected),"Chunking transmits every row in order");
        } finally {
            WheelNetwork.forget(owner.player);
        }
        helper.succeed();
    }

    private static Peer peer(GameTestHelper helper,String name) {
        var level=helper.getLevel();
        var player=new ServerPlayer(level.getServer(),level,new GameProfile(UUID.randomUUID(),name));
        List<Frame> frames=new ArrayList<>();
        var recipient=new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) {
                if (!(packet instanceof ClientboundCustomPayloadPacket payload) || !payload.getIdentifier().equals(CHANNEL)) return;
                FriendlyByteBuf buffer=payload.getData();
                try {
                    int id=buffer.readVarInt();
                    byte[] bytes=new byte[buffer.readableBytes()];
                    buffer.readBytes(bytes);
                    frames.add(new Frame(id,bytes));
                } finally {
                    buffer.release();
                }
            }
            @Override public void send(Packet<?> packet,PacketSendListener listener) { send(packet); }
        };
        player.connection=new ServerGamePacketListenerImpl(level.getServer(),recipient,player);
        return new Peer(player,frames);
    }

    private record Peer(ServerPlayer player,List<Frame> frames) {
        Frame only(int id) {
            List<Frame> matches=frames.stream().filter(frame -> frame.id==id).toList();
            if (matches.size()!=1) throw new AssertionError("Expected one packet "+id+", got packet IDs "
                    +frames.stream().map(Frame::id).toList());
            return matches.get(0);
        }
    }
    private record Frame(int id,byte[] bytes) {
        Object decode(String name) throws Exception {
            var type=Class.forName(WheelNetwork.class.getName()+"$"+name);
            var method=type.getDeclaredMethod("decode",FriendlyByteBuf.class);
            method.setAccessible(true);
            var buffer=new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
            try {
                Object decoded=method.invoke(null,buffer);
                if (buffer.isReadable()) throw new AssertionError("Unconsumed packet bytes");
                return decoded;
            } finally {
                buffer.release();
            }
        }
    }
    private static Object value(Object packet,String field) throws Exception {
        var method=packet.getClass().getDeclaredMethod(field);
        method.setAccessible(true);
        return method.invoke(packet);
    }
    private static boolean flag(Object packet,String field) throws Exception { return (Boolean)value(packet,field); }
    private static long sequence(Object packet) throws Exception { return (Long)value(packet,"sequence"); }
    @SuppressWarnings("unchecked")
    private static List<WheelEntry> rows(Object packet) throws Exception { return (List<WheelEntry>)value(packet,"entries"); }
    @SuppressWarnings("unchecked")
    private static List<String> removed(Object packet) throws Exception { return (List<String>)value(packet,"removed"); }
    private static List<String> keys(Object packet) throws Exception { return rows(packet).stream().map(WheelEntry::key).toList(); }
}
