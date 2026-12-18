package ru.pasha.adaptationwheel.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import org.lwjgl.glfw.GLFW;
import ru.pasha.adaptationwheel.net.SwordAbilityNetwork;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.core.SlashPlane;
import ru.pasha.adaptationwheel.item.ExterminationSwordItem;
import ru.pasha.adaptationwheel.server.WorldSlash;

@Mod.EventBusSubscriber(modid=AdaptationWheel.MOD_ID,value=Dist.CLIENT)
public final class WorldSlashPreview {
    private static LocalPlayer pressedFor;
    private static int aimingSlot=-1;

    private WorldSlashPreview() {}

    /** Give the sword's mode controls priority over opening a block or interacting with an entity. */
    @SubscribeEvent(priority=EventPriority.LOW)
    public static void onUseKey(InputEvent.InteractionKeyMappingTriggered event) {
        if(!event.isUseItem()||event.getHand()!=InteractionHand.MAIN_HAND)return;
        var mc=Minecraft.getInstance();
        var player=mc.player;
        if(player==null||mc.gameMode==null||player.isSpectator())return;
        var sword=player.getMainHandItem();
        boolean repeat=pressedFor==player;
        if(!repeat&&(!(sword.getItem() instanceof ExterminationSwordItem)
                ||!player.isShiftKeyDown()&&!WorldSlash.selected(sword)))return;
        event.setSwingHand(false);
        event.setCanceled(true);
        // Consume automatic repetitions until key-up, even if the server canceled the aim or the slot changed.
        if(repeat)return;
        pressedFor=player;
        aimingSlot=!player.isShiftKeyDown()&&WorldSlash.selected(sword)?player.getInventory().selected:-1;
        mc.gameMode.useItem(player,InteractionHand.MAIN_HAND);
        if(!mc.options.keyUse.isDown())finishPress(mc);
    }

    @SubscribeEvent
    public static void beforeInput(TickEvent.ClientTickEvent event) {
        if(event.phase!=TickEvent.Phase.START||pressedFor==null)return;
        var mc=Minecraft.getInstance();
        if(mc.player!=pressedFor||!mc.options.keyUse.isDown())finishPress(mc);
    }

    @SubscribeEvent
    public static void mouseReleased(InputEvent.MouseButton.Post event) {
        var mc=Minecraft.getInstance();
        if(event.getAction()==GLFW.GLFW_RELEASE&&mc.options.keyUse.matchesMouse(event.getButton()))finishPress(mc);
    }

    @SubscribeEvent
    public static void keyReleased(InputEvent.Key event) {
        var mc=Minecraft.getInstance();
        if(event.getAction()==GLFW.GLFW_RELEASE&&mc.options.keyUse.matches(event.getKey(),event.getScanCode()))finishPress(mc);
    }

    private static void finishPress(Minecraft mc) {
        var player=pressedFor;
        int slot=aimingSlot;
        pressedFor=null;
        aimingSlot=-1;
        // A quick key-up is authoritative even while the server's use-item acknowledgement is in flight.
        if(player!=null&&player==mc.player&&slot==player.getInventory().selected
                &&player.getMainHandItem().getItem() instanceof ExterminationSwordItem&&WorldSlash.selected(player.getMainHandItem()))
            SwordAbilityNetwork.releaseSlash(slot,player.getYRot(),player.getXRot());
    }

    private static boolean usingSlash(LocalPlayer player) {
        var sword=player.getMainHandItem();
        return player.isAlive()&&player.isUsingItem()&&player.getUsedItemHand()==InteractionHand.MAIN_HAND
                &&player.getUseItem()==sword&&sword.getItem() instanceof ExterminationSwordItem&&WorldSlash.selected(sword);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES||CutRibbon.shadowPass())return;
        var mc=Minecraft.getInstance();
        var player=mc.player;
        if(player==null||mc.screen!=null||!mc.options.keyUse.isDown()||!usingSlash(player)
                ||!player.getItemBySlot(EquipmentSlot.HEAD).is(AdaptationWheel.WHEEL.get())
                ||player.getCooldowns().isOnCooldown(player.getMainHandItem().getItem()))return;
        var wheel=ClientWheelState.get(player.getId());
        if(wheel!=null&&(!wheel.enabled()||!wheel.equipped()||wheel.entries().stream().noneMatch(entry->
                entry.boss()&&entry.key().startsWith("mob:")&&entry.enabled()&&entry.existenceEnabled()&&entry.stage()>=5)))return;

        SlashPlane plane=WorldSlash.plane(player.getEyePosition(event.getPartialTick()),player.getYRot(),player.getXRot());
        Vec3 camera=event.getCamera().getPosition();
        Vec3[] corners={point(plane,0,-plane.span,camera),point(plane,plane.length,-plane.span,camera),
                point(plane,plane.length,plane.span,camera),point(plane,0,plane.span,camera)};
        double halfHeight=plane.thickness/2;
        var type=RenderType.lines();
        var buffers=mc.renderBuffers().bufferSource();
        VertexConsumer out=buffers.getBuffer(type);
        PoseStack.Pose pose=event.getPoseStack().last();
        for(int i=0;i<corners.length;i++) {
            Vec3 from=corners[i],to=corners[(i+1)%corners.length];
            // The bright plane is where the tear travels. Fainter edges show the hit volume.
            line(out,pose,from,to,215);
            line(out,pose,from.add(0,halfHeight,0),to.add(0,halfHeight,0),85);
            line(out,pose,from.add(0,-halfHeight,0),to.add(0,-halfHeight,0),85);
            line(out,pose,from.add(0,-halfHeight,0),from.add(0,halfHeight,0),85);
        }
        buffers.endBatch(type);
    }

    private static Vec3 point(SlashPlane plane,double forward,double side,Vec3 camera) {
        double[] p=plane.point(forward,side);
        return new Vec3(p[0]-camera.x,p[1]-camera.y,p[2]-camera.z);
    }

    private static void line(VertexConsumer out,PoseStack.Pose pose,Vec3 from,Vec3 to,int alpha) {
        Vec3 direction=to.subtract(from).normalize();
        for(Vec3 end:new Vec3[]{from,to}) {
            out.vertex(pose.pose(),(float)end.x,(float)end.y,(float)end.z).color(255,214,105,alpha)
                    .normal(pose.normal(),(float)direction.x,(float)direction.y,(float)direction.z).endVertex();
        }
    }
}
