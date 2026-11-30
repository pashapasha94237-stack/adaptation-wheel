package ru.pasha.adaptationwheel.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import ru.pasha.adaptationwheel.core.WheelSkin;

public final class WheelRenderLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    public WheelRenderLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, AbstractClientPlayer player,
                       float limbSwing, float limbSwingAmount, float partialTick,
                       float ageInTicks, float netHeadYaw, float headPitch) {
        WheelSkinClient.Preview preview = WheelSkinClient.preview;
        if (preview != null && preview.player() == player) {
            // the look menu's preview: the chosen look, its own turn and clock, worn or not
            pose.pushPose();
            translateToHead(pose);
            SkinRenderer.render(preview.skin(), pose, buffers, packedLight, preview.turn(), preview.pulse(), preview.seconds(),
                    preview.classicMotion());
            pose.popPose();
            return;
        }
        ClientWheelState.State state = ClientWheelState.get(player.getId());
        if (state == null || !state.equipped() || player.isInvisible() || player.isSpectator() || !player.isAlive()) {
            return;
        }

        boolean local=player==net.minecraft.client.Minecraft.getInstance().player;
        WheelSkin skin = WheelSkinClient.of(player);
        pose.pushPose();
        translateToHead(pose);
        if (skin == WheelSkin.CLASSIC) {
            var motion = state.classicPose(partialTick);
            if (local) motion = motion.plus(FpsAdaptation.classicPose());
            SkinRenderer.renderClassic(pose, buffers, packedLight, motion);
        } else {
            float clock = ClientWheelState.time(partialTick);
            float turn = state.turn(partialTick);
            if(local) turn+=FpsAdaptation.angle(partialTick);
            float age=local?Math.min(state.completionAge(partialTick),FpsAdaptation.completionAge(partialTick)):state.completionAge(partialTick);
            float pulse = 1.0F + Math.max(0, 1.0F - age / 18.0F) * 0.08F;
            SkinRenderer.render(skin, pose, buffers, packedLight, turn, pulse, clock / 20.0F, ClassicWheelMotion.REST);
            if (skin == WheelSkin.MALEVOLENT_SHRINE)
                ShrineCuts.guardRim(player, pose.last().pose(), buffers, partialTick);
        }
        pose.popPose();
    }

    private void translateToHead(PoseStack pose) {
        // Player model coordinates point downwards; head.y follows crouching and swimming poses.
        pose.translate(getParentModel().head.x / 16.0F, getParentModel().head.y / 16.0F, getParentModel().head.z / 16.0F);
    }
}
