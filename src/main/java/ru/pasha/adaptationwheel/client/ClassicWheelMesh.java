package ru.pasha.adaptationwheel.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.texture.OverlayTexture;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;

/** The approved bevelled mesh, converted by tools/export-classic-wheel.mjs from the animated model. */
final class ClassicWheelMesh {
    private static final int VERTICES = 68 * (6 + 12 + 8) * 4;
    private static final int STRIDE = 8; // position, normal and texture coordinates
    private static final float[] MESH = load();

    private ClassicWheelMesh() {}

    private static float[] load() {
        try (var raw = ClassicWheelMesh.class.getResourceAsStream("/assets/adaptationwheel/models/entity/classic_wheel.mesh")) {
            if (raw == null) throw new IOException("Missing classic wheel mesh");
            try (var input = new DataInputStream(new BufferedInputStream(raw))) {
                var data = new float[VERTICES * STRIDE];
                for (int i = 0; i < data.length; i++) data[i] = input.readFloat();
                if (input.read() != -1) throw new IOException("Unexpected classic wheel mesh size");
                return data;
            }
        } catch (IOException failure) {
            LogUtils.getLogger().error("Could not load the bevelled classic wheel; drawing the original mesh", failure);
            return null;
        }
    }

    static boolean render(PoseStack.Pose pose, VertexConsumer out, int light) {
        if (MESH == null) return false;
        var matrix = pose.pose();
        var normal = pose.normal();
        for (int i = 0; i < MESH.length; i += STRIDE) {
            out.vertex(matrix, MESH[i], MESH[i + 1], MESH[i + 2])
                    .color(255, 255, 255, 255).uv(MESH[i + 6], MESH[i + 7])
                    .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                    .normal(normal, MESH[i + 3], MESH[i + 4], MESH[i + 5]).endVertex();
        }
        return true;
    }
}
