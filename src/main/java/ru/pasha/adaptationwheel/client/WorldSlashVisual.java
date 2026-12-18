package ru.pasha.adaptationwheel.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.SlashPlane;

@Mod.EventBusSubscriber(modid = AdaptationWheel.MOD_ID, value = Dist.CLIENT)
public final class WorldSlashVisual {
    private static final int SEGMENTS = 12;
    private static final int DARK = 0x171719, LIGHT = 0xF1F1E9;
    private static final int MAX_CASTS = 12, MAX_FACES = 256;
    private static final double SPEED_SECONDS = .18, EDGE_END = .249, MARK_SECONDS = .64;
    private static final ArrayDeque<Cast> CASTS = new ArrayDeque<>();
    private static ClientLevel scene;

    private record Mark(Vec3 start, Vec3 end, double delay, boolean target) {}
    private record Cast(SlashPlane plane, List<Mark> marks, long start) {}

    private WorldSlashVisual() {}

    public static void receive(Connection connection, SlashPlane plane, List<Integer> targets) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.getConnection() == null || mc.getConnection().getConnection() != connection) return;
        if (scene != mc.level) {
            CASTS.clear();
            scene = mc.level;
        }
        List<Mark> marks = new ArrayList<>();
        Vec3 across = new Vec3(plane.b[0], 0, plane.b[2]);
        Vec3 toward = new Vec3(plane.f[0], 0, plane.f[2]);
        for (int target : targets) {
            var entity = scene.getEntity(target);
            if (entity == null) continue;
            AABB box = entity.getBoundingBox();
            double y = Mth.clamp(plane.oy, box.minY + .05, Math.max(box.minY + .05, box.maxY - .05));
            Vec3 center = new Vec3((box.minX + box.maxX) * .5, y, (box.minZ + box.maxZ) * .5);
            center = center.subtract(toward.scale(Math.max(box.getXsize(), box.getZsize()) * .52));
            Vec3 width = across.scale(Math.max(.22, Math.min(3, (box.getXsize() + box.getZsize()) * .275)));
            mark(marks, plane, center.subtract(width), center.add(width), true);
        }
        collectFaces(scene, plane, marks);
        if (CASTS.size() >= MAX_CASTS) CASTS.removeFirst();
        CASTS.addLast(new Cast(plane, marks, System.nanoTime()));
    }

    private static void collectFaces(ClientLevel level, SlashPlane plane, List<Mark> marks) {
        var visited = new HashSet<Long>();
        var pos = new BlockPos.MutableBlockPos();
        double y = plane.oy;
        for (double d = 2; d <= plane.length && marks.size() < MAX_FACES; d += .72) {
            for (double s = -plane.span; s <= plane.span && marks.size() < MAX_FACES; s += .72) {
                pos.set(plane.ox + plane.f[0] * d + plane.b[0] * s, y,
                        plane.oz + plane.f[2] * d + plane.b[2] * s);
                if (!visited.add(pos.asLong()) || !level.hasChunkAt(pos)) continue;
                var state = level.getBlockState(pos);
                if (state.isAir()) continue;
                for (AABB local : state.getCollisionShape(level, pos).toAabbs()) {
                    if (marks.size() >= MAX_FACES) break;
                    AABB b = local.move(pos);
                    if (y <= b.minY + .015 || y >= b.maxY - .015) continue;
                    double gap = .013;
                    mark(marks, plane, new Vec3(b.minX, y, b.minZ - gap), new Vec3(b.maxX, y, b.minZ - gap), false);
                    mark(marks, plane, new Vec3(b.minX, y, b.maxZ + gap), new Vec3(b.maxX, y, b.maxZ + gap), false);
                    mark(marks, plane, new Vec3(b.minX - gap, y, b.minZ), new Vec3(b.minX - gap, y, b.maxZ), false);
                    mark(marks, plane, new Vec3(b.maxX + gap, y, b.minZ), new Vec3(b.maxX + gap, y, b.maxZ), false);
                }
            }
        }
    }

    private static double projection(Vec3 p, SlashPlane plane, double[] axis) {
        return (p.x - plane.ox) * axis[0] + (p.z - plane.oz) * axis[2];
    }

    private static void mark(List<Mark> marks, SlashPlane plane, Vec3 a, Vec3 b, boolean target) {
        if (marks.size() >= MAX_FACES) return;
        double fa = projection(a, plane, plane.f), fb = projection(b, plane, plane.f);
        double sa = projection(a, plane, plane.b), sb = projection(b, plane, plane.b);
        double[] interval = {0, 1};
        if (!clip(interval, fa, fb, 2, plane.length) || !clip(interval, sa, sb, -plane.span, plane.span)) return;
        Vec3 start = a.lerp(b, interval[0]), end = a.lerp(b, interval[1]);
        if (start.distanceToSqr(end) <= .0025) return;
        double d = projection(start.lerp(end, .5), plane, plane.f);
        marks.add(new Mark(start, end, d / plane.length * SPEED_SECONDS, target));
    }

    private static boolean clip(double[] interval, double a, double b, double lo, double hi) {
        if (Math.abs(b - a) < 1E-7) return a >= lo && a <= hi;
        double x = (lo - a) / (b - a), y = (hi - a) / (b - a);
        interval[0] = Math.max(interval[0], Math.min(x, y));
        interval[1] = Math.min(interval[1], Math.max(x, y));
        return interval[1] > interval[0];
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        CASTS.clear();
        scene = null;
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || CASTS.isEmpty() || CutRibbon.shadowPass()) return;
        var mc = Minecraft.getInstance();
        if (mc.level != scene) {
            CASTS.clear();
            scene = null;
            return;
        }
        long now = System.nanoTime();
        CASTS.removeIf(cast -> elapsed(now, cast) >= SPEED_SECONDS + MARK_SECONDS);
        if (CASTS.isEmpty()) return;
        var type = CutRibbon.type();
        var buffers = mc.renderBuffers().bufferSource();
        var out = buffers.getBuffer(type);
        var pose = event.getPoseStack().last().pose();
        Vec3 eye = event.getCamera().getPosition();
        for (Cast cast : CASTS) {
            double age = elapsed(now, cast);
            if (age < EDGE_END) drawEdge(out, pose, eye, cast.plane(), age);
            for (Mark mark : cast.marks()) drawMark(out, pose, eye, mark, age - mark.delay());
        }
        buffers.endBatch(type);
    }

    private static double elapsed(long now, Cast cast) {
        return (now - cast.start()) * 1E-9;
    }

    private static void drawEdge(VertexConsumer out, Matrix4f pose, Vec3 eye, SlashPlane plane, double age) {
        double advance = Mth.clamp(age / SPEED_SECONDS, 0, 1);
        double front = Mth.lerp(advance, 3.2, plane.length);
        float opacity = (float) (1 - Mth.clamp((age - SPEED_SECONDS) / (EDGE_END - SPEED_SECONDS), 0, 1));
        double perspective = Mth.clamp((front - 3.2) / 15, 0, 1);
        double half = Mth.lerp(perspective, .031, .185);
        double depth = Mth.lerp(perspective, .08, .68);

        // A single tapered cut with a dark opening and two lips. Near the player
        // the depth and thickness start small so the blade never covers the view.
        edgeBand(plane, eye, front, 0, half * 1.38, depth * 1.2);
        CutRibbon.solid(out, pose, 0xD4D5CE, opacity * .24F);
        edgeBand(plane, eye, front, 0, half, depth);
        CutRibbon.solid(out, pose, DARK, opacity * .98F);
        edgeBand(plane, eye, front + .05, half * .68, half * .29, depth * .21);
        CutRibbon.solid(out, pose, LIGHT, opacity);
        edgeBand(plane, eye, front - .10, -half * .71, half * .18, depth * .26);
        CutRibbon.solid(out, pose, 0xADB1B0, opacity * .84F);

        // These short tapered geometry strokes rise from the same advancing edge.
        // They are gone as soon as the edge reaches the end of the cut.
        double flare = Mth.clamp((front - 5) / 9, 0, 1) * (1 - Mth.clamp((advance - .71) / .29, 0, 1));
        if (flare > 0) streaks(out, pose, eye, plane, front, flare, opacity);
    }

    private static void edgeBand(SlashPlane plane, Vec3 eye, double front, double offset, double half, double depth) {
        CutRibbon.begin(SEGMENTS + 1);
        for (int i = 0; i <= SEGMENTS; i++) {
            double across = 2.0 * i / SEGMENTS - 1;
            double taper = Math.max(0, 1 - across * across);
            double[] p = plane.point(front - .67 * across * across, plane.span * across);
            CutRibbon.point(i, p[0] - eye.x, p[1] - eye.y + offset * taper, p[2] - eye.z,
                    plane.f[0] * depth * taper, half * taper, plane.f[2] * depth * taper);
        }
    }

    private static void streaks(VertexConsumer out, Matrix4f pose, Vec3 eye, SlashPlane plane, double front,
                                double flare, float opacity) {
        for (int i = 0; i < 10; i++) {
            double lane = (i + .5) / 10;
            double side = Mth.lerp(lane, -plane.span, plane.span);
            double sign = i % 2 == 0 ? 1 : -1;
            double[] tip = plane.point(front - .19 - lane * .21, side);
            double length = 1.15 + (i * 13 % 7) * .32;
            double[] back = plane.point(front - length, side + (lane - .5) * 1.5);
            double spread = (.12 + (i * 5 % 7) * .057) * flare;
            CutRibbon.begin(2);
            CutRibbon.point(0, tip[0] - eye.x, tip[1] - eye.y + sign * .07, tip[2] - eye.z, 0, .026 * flare, 0);
            CutRibbon.point(1, back[0] - eye.x, back[1] - eye.y + sign * spread, back[2] - eye.z, 0, 0, 0);
            CutRibbon.solid(out, pose, LIGHT, opacity * (float) flare * .65F);
        }
    }

    private static void drawMark(VertexConsumer out, Matrix4f pose, Vec3 eye, Mark mark, double age) {
        double duration = mark.target() ? .34 : MARK_SECONDS;
        if (age < 0 || age > duration) return;
        Vec3 a = mark.start().subtract(eye), b = mark.end().subtract(eye);
        float fade = (float) (1 - Mth.clamp((age - .12) / (duration - .12), 0, 1));
        double open = Mth.clamp(age / .047, 0, 1) * (1 - Mth.clamp((age - .11) / (duration - .11), 0, 1));
        double gap = .015 + open * (mark.target() ? .14 : .101);
        seam(a, b, 0, gap);
        CutRibbon.solid(out, pose, DARK, fade * .96F);
        float glint = (float) (1 - Mth.clamp((age - .072) / .19, 0, 1));
        if (glint > 0) {
            seam(a, b, gap * .88, .011 + open * .021);
            CutRibbon.solid(out, pose, LIGHT, glint);
            seam(a, b, -gap * .87, .007 + open * .012);
            CutRibbon.solid(out, pose, 0xB7BAB6, glint * .77F);
        }
    }

    private static void seam(Vec3 a, Vec3 b, double lip, double half) {
        CutRibbon.begin(2);
        CutRibbon.point(0, a.x, a.y + lip, a.z, 0, half, 0);
        CutRibbon.point(1, b.x, b.y + lip, b.z, 0, half, 0);
    }
}
