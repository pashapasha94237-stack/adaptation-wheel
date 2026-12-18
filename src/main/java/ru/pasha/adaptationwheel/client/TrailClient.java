package ru.pasha.adaptationwheel.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.Connection;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.MetaConfig;
import ru.pasha.adaptationwheel.core.MetaMechanic;
import ru.pasha.adaptationwheel.net.TrailNetwork.Cue;
import ru.pasha.adaptationwheel.net.TrailNetwork.Kind;

@Mod.EventBusSubscriber(modid = AdaptationWheel.MOD_ID,value = Dist.CLIENT)
public final class TrailClient {
    private static final record Trace(Cue cue,long ends) {}
    private static final ArrayDeque<Trace> GROUND = new ArrayDeque<>();
    private static final Map<Integer,Trace> BODIES = new HashMap<>();
    private static final MultiBufferSource.BufferSource FILLS = MultiBufferSource.immediate(new BufferBuilder(2048));
    private static final MultiBufferSource.BufferSource LINES = MultiBufferSource.immediate(new BufferBuilder(2048));
    private static long tick;
    private static int bounty = 5;

    private TrailClient() {}

    public static int bounty() { return bounty; }

    public static void receive(Connection connection,Cue cue) {
        var mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.getConnection().getConnection() != connection) return;
        if (cue.kind() == Kind.BOUNTY) {
            bounty = Math.max(0,Math.min(5,cue.ticks()));
            return;
        }
        if (mc.level == null || !mc.level.dimension().location().equals(cue.dimension())) return;
        var trace = new Trace(cue,tick+cue.ticks());
        if (cue.kind() == Kind.SILHOUETTE) {
            if (BODIES.size() >= 48 && !BODIES.containsKey(cue.target())) return;
            BODIES.merge(cue.target(),trace,(old,fresh) -> fresh.ends() >= old.ends() ? fresh : old);
        } else {
            if (GROUND.size() >= 64) GROUND.removeFirst();
            GROUND.addLast(trace);
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        tick++;
        if (stage() == 0) {
            GROUND.clear();
            BODIES.clear();
        } else {
            GROUND.removeIf(trace -> trace.ends() <= tick);
            BODIES.values().removeIf(trace -> trace.ends() <= tick);
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        GROUND.clear();
        BODIES.clear();
        bounty = 5;
    }

    private static int stage() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || !mc.player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD).is(AdaptationWheel.WHEEL.get())
                || !MetaConfig.enabled(MetaMechanic.UNSEEN)) return 0;
        var state = ClientWheelState.get(mc.player.getId());
        if (state == null || !state.enabled() || !state.equipped()) return 0;
        var entry = state.entry(MetaMechanic.UNSEEN.key);
        return entry != null && entry.enabled() ? entry.stage() : 0;
    }

    /** Allows vanilla to draw its normal textured, opaque model for the wheel's viewer. */
    public static boolean revealBody(boolean visible,LivingEntity entity) {
        if (visible || BODIES.isEmpty() || !entity.isAlive()) return visible;
        var trace = BODIES.get(entity.getId());
        if (trace == null || trace.ends() <= tick || CutRibbon.shadowPass()) return false;
        var cue = trace.cue();
        var mc = Minecraft.getInstance();
        int stage = stage();
        if (stage < 3 || mc.player == entity || mc.level != entity.level()
                || !entity.level().dimension().location().equals(cue.dimension()) || cue.player() && !MetaConfig.playerTrails()
                || mc.player.distanceToSqr(entity) > (stage == 4 ? 144 : 81)
                || !entity.isInvisibleTo(mc.player) || !mc.player.hasLineOfSight(entity)) return false;
        return true;
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || GROUND.isEmpty()
                || CutRibbon.shadowPass()) return;
        var mc = Minecraft.getInstance();
        int stage = stage();
        if (stage == 0 || mc.level == null) return;
        Vec3 camera = event.getCamera().getPosition();
        var stack = event.getPoseStack();
        var fillType = RenderType.debugFilledBox();
        var fill = FILLS.getBuffer(fillType);
        var lines = LINES.getBuffer(RenderType.lines());
        for (Trace trace : GROUND) {
            var cue = trace.cue();
            if (!mc.level.dimension().location().equals(cue.dimension()) || cue.player() && !MetaConfig.playerTrails()) continue;
            float opacity = Math.min(1,(trace.ends()-tick-event.getPartialTick())/12f);
            if (opacity <= 0) continue;
            Vec3 at = cue.point().subtract(camera);
            stack.pushPose();
            stack.translate(at.x,at.y,at.z);
            if (cue.kind() == Kind.IMPACT) {
                ring(lines,stack.last(),.32,.90f*opacity);
                line(lines,stack.last(),new Vec3(0,.1,0),new Vec3(0,.48,0),1,.8f,.42f,opacity);
            } else if (stage >= 2) {
                stack.mulPose(Axis.YP.rotationDegrees(-cue.angle()));
                box(fill,lines,stack,-.055,0,-.12,.055,.014,.095,.35f,.86f,1,.65f*opacity);
            }
            stack.popPose();
        }
        FILLS.endBatch(fillType);
        LINES.endBatch(RenderType.lines());
    }

    private static void box(VertexConsumer fill,VertexConsumer lines,PoseStack pose,double x,double y,double z,
                            double X,double Y,double Z,float r,float g,float b,float a) {
        LevelRenderer.addChainedFilledBoxVertices(pose,fill,x,y,z,X,Y,Z,r,g,b,a*.36f);
        LevelRenderer.renderLineBox(pose,lines,x,y,z,X,Y,Z,r,g,b,a);
    }

    private static void ring(VertexConsumer out,PoseStack.Pose pose,double radius,float alpha) {
        for (int i=0;i<16;i++) {
            double a = i*Math.PI/8, b = (i+1)*Math.PI/8;
            line(out,pose,new Vec3(Math.cos(a)*radius,.035,Math.sin(a)*radius),
                    new Vec3(Math.cos(b)*radius,.035,Math.sin(b)*radius),1,.8f,.42f,alpha);
        }
    }

    private static void line(VertexConsumer out,PoseStack.Pose pose,Vec3 from,Vec3 to,float r,float g,float b,float a) {
        var n = to.subtract(from).normalize();
        for (Vec3 point : new Vec3[]{from,to}) out.vertex(pose.pose(),(float)point.x,(float)point.y,(float)point.z)
                .color(r,g,b,a).normal(pose.normal(),(float)n.x,(float)n.y,(float)n.z).endVertex();
    }
}
