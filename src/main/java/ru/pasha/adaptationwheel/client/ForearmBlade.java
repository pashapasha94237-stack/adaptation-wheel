package ru.pasha.adaptationwheel.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.AnimationUtils;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.player.PlayerModelPart;
import ru.pasha.adaptationwheel.item.BladeGuard;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import ru.pasha.adaptationwheel.item.ExterminationSwordItem;

/**
 * The Sword of Extermination is strapped along the outside of the forearm, as Mahoraga wears it, not gripped.
 * The hand models (extermination_sword_worn.json) place it on the arm; this class keeps the arm visible in
 * first person, where vanilla hides it whenever the hand holds an item, and gives the parry a guard pose.
 */
public final class ForearmBlade {
    /** Forearm raised across the chest. Not UseAnim.BLOCK: vanilla would then treat the blade as a shield. */
    private static final HumanoidModel.ArmPose GUARD = HumanoidModel.ArmPose.create("ADAPTATIONWHEEL_FOREARM_GUARD", false, (model, entity, arm) -> {
        ModelPart part = arm == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
        float side = arm == HumanoidArm.RIGHT ? 1 : -1;
        float frame = Minecraft.getInstance().getFrameTime();
        var guard = BladeGuard.current(entity, frame);
        // Rotate the shoulder pivot as well as the arm when the head turns ahead of the body.
        float turn = model.head.yRot;
        part.x = -side * 5 * Mth.cos(turn);
        part.z = side * 5 * Mth.sin(turn);
        var rotation = guard.relativeToBody(turn);
        part.setRotation(rotation.pitch() - (model.crouching ? .4F : 0), rotation.yaw(), rotation.roll());
        // setupAnim adds idle arm bob after the custom pose. Keep the impact point still.
        AnimationUtils.bobModelPart(part, entity.tickCount + frame, -side);
    });

    public static final IClientItemExtensions EXTENSIONS = new IClientItemExtensions() {
        @Override
        public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
            return entity.isUsingItem() && entity.getUsedItemHand() == hand ? GUARD : null;
        }
    };

    private ForearmBlade() {
    }

    static void renderHand(RenderHandEvent event) {
        ItemStack stack = event.getItemStack();
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (!(stack.getItem() instanceof ExterminationSwordItem) || player == null) return;
        event.setCanceled(true);
        HumanoidArm arm = event.getHand() == InteractionHand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
        boolean right = arm == HumanoidArm.RIGHT;
        float side = right ? 1 : -1;
        float swing = event.getSwingProgress(), root = Mth.sqrt(swing);
        boolean guard = player.isUsingItem() && player.getUsedItemHand() == event.getHand();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource buffers = event.getMultiBufferSource();
        int light = event.getPackedLight();
        pose.pushPose();
        if (guard && ExterminationSwordItem.isParrying(player)) {
            renderGuard(player, arm, pose, buffers, light, stack, event.getPartialTick());
            pose.popPose();
            return;
        }
        // The empty-hand transform of ItemInHandRenderer.renderPlayerArm, so punches and equipping look the same.
        pose.translate(side * (-0.3F * Mth.sin(root * Mth.PI) + 0.64F),
                0.4F * Mth.sin(root * Mth.TWO_PI) - 0.6F - event.getEquipProgress() * 0.6F,
                -0.4F * Mth.sin(swing * Mth.PI) - 0.72F);
        pose.mulPose(Axis.YP.rotationDegrees(side * 45.0F));
        pose.mulPose(Axis.YP.rotationDegrees(side * Mth.sin(root * Mth.PI) * 70.0F));
        pose.mulPose(Axis.ZP.rotationDegrees(side * Mth.sin(swing * swing * Mth.PI) * -20.0F));
        // Parry: lift the arm in view space, then swing the forearm across so the blade stands before the crosshair.
        if (guard) pose.translate(side * -0.1F, 0.25F, 0.0F);
        pose.translate(side * -1.0F, 3.6F, 3.5F);
        pose.mulPose(Axis.ZP.rotationDegrees(side * 120.0F));
        pose.mulPose(Axis.XP.rotationDegrees(200.0F));
        pose.mulPose(Axis.YP.rotationDegrees(side * -135.0F));
        pose.translate(side * 5.6F, 0.0F, 0.0F);
        if (guard) {
            pose.mulPose(Axis.XP.rotationDegrees(-30.0F));
            pose.mulPose(Axis.YP.rotationDegrees(side * -40.0F));
            pose.mulPose(Axis.ZP.rotationDegrees(side * -30.0F));
        }
        PlayerRenderer renderer = (PlayerRenderer) minecraft.getEntityRenderDispatcher().getRenderer(player);
        if (!player.isInvisible()) {
            if (right) renderer.renderRightHand(pose, buffers, light, player);
            else renderer.renderLeftHand(pose, buffers, light, player);
        }
        // From here on, the same path ItemInHandLayer takes for a third-person hand, so both views share one model.
        (right ? renderer.getModel().rightArm : renderer.getModel().leftArm).translateAndRotate(pose);
        renderBlade(player, stack, right, pose, buffers, light);
        pose.popPose();
    }

    private static void renderGuard(LocalPlayer player, HumanoidArm arm, PoseStack pose,
                                    MultiBufferSource buffers, int light, ItemStack stack, float frame) {
        var mc = Minecraft.getInstance();
        boolean right = arm == HumanoidArm.RIGHT;
        var model = ((PlayerRenderer)mc.getEntityRenderDispatcher().getRenderer(player)).getModel();
        var guard = BladeGuard.current(player, frame);
        // Match the arm to the world camera. Minecraft projects held items at a separate field of view.
        float fov = mc.options.fov().get();
        float factor = (float)(Math.tan(Math.toRadians(Math.min(fov, 70) * .5)) / Math.tan(Math.toRadians(fov * .5)));
        pose.scale(factor, factor, 1);
        pose.mulPose(Axis.XP.rotationDegrees(player.getViewXRot(frame)));
        pose.translate(0, -player.getEyeHeight() - (player.isCrouching() ? .125F : 0), 0);
        pose.scale(-.9375F, -.9375F, .9375F);
        pose.translate(0, -1.501F, 0);
        var part = right ? model.rightArm : model.leftArm;
        var sleeve = right ? model.rightSleeve : model.leftSleeve;
        var original = part.storePose();
        var originalSleeve = sleeve.storePose();
        try {
            part.setPos(right ? -5 : 5, player.isCrouching() ? 5.2F : 2, 0);
            part.setRotation(guard.pitch(), guard.yaw(), guard.roll());
            if (!player.isInvisible()) {
                var skin = player.getSkinTextureLocation();
                part.render(pose, buffers.getBuffer(RenderType.entitySolid(skin)), light, OverlayTexture.NO_OVERLAY);
                if (player.isModelPartShown(right ? PlayerModelPart.RIGHT_SLEEVE : PlayerModelPart.LEFT_SLEEVE)) {
                    sleeve.copyFrom(part);
                    sleeve.render(pose, buffers.getBuffer(RenderType.entityTranslucent(skin)), light, OverlayTexture.NO_OVERLAY);
                }
            }
            part.translateAndRotate(pose);
            renderBlade(player, stack, right, pose, buffers, light);
        } finally {
            part.loadPose(original);
            sleeve.loadPose(originalSleeve);
        }
    }

    private static void renderBlade(LocalPlayer player, ItemStack stack, boolean right, PoseStack pose,
                                    MultiBufferSource buffers, int light) {
        float side = right ? 1 : -1;
        pose.mulPose(Axis.XP.rotationDegrees(-90.0F));
        pose.mulPose(Axis.YP.rotationDegrees(180.0F));
        pose.translate(side / 16.0F, 0.125F, -0.625F);
        Minecraft.getInstance().getEntityRenderDispatcher().getItemInHandRenderer().renderItem(player, stack,
                right ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND, !right, pose, buffers, light);
    }
}
