package ru.pasha.adaptationwheel.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.net.SwordAbilityNetwork;
import ru.pasha.adaptationwheel.net.ParryNetwork;
import ru.pasha.adaptationwheel.item.ExterminationSwordItem;

@Mod.EventBusSubscriber(modid = AdaptationWheel.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SwordAbilityKeys {
    public static final KeyMapping ACTIVATE = new KeyMapping("key.adaptationwheel.sword_ability", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, "key.categories.adaptationwheel");
    public static final KeyMapping REDIRECT = new KeyMapping("key.adaptationwheel.redirect", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_ALT, "key.categories.adaptationwheel");

    private SwordAbilityKeys() {}

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(ACTIVATE);
        event.register(REDIRECT);
    }

    static boolean request(SwordAbilityNetwork.Request request) {
        var connection = Minecraft.getInstance().getConnection();
        return connection != null && SwordAbilityNetwork.request(connection.getConnection(), request);
    }

    @Mod.EventBusSubscriber(modid = AdaptationWheel.MOD_ID, value = Dist.CLIENT)
    public static final class SwordAbilityInputEvents {
        private static boolean directing;
        private SwordAbilityInputEvents() {}

        @SubscribeEvent
        public static void activateOnTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            boolean pressed = ACTIVATE.consumeClick();
            while (ACTIVATE.consumeClick()) pressed = true;
            Minecraft minecraft = Minecraft.getInstance();
            boolean manual = minecraft.player != null && minecraft.screen == null && !minecraft.isPaused()
                    && REDIRECT.isDown() && ExterminationSwordItem.isParrying(minecraft.player);
            if (minecraft.getConnection() != null && (manual != directing || manual && minecraft.player.tickCount % 5 == 0))
                ParryNetwork.aim(minecraft.getConnection().getConnection(), manual);
            directing = manual;
            if (pressed && minecraft.screen == null && !minecraft.isPaused() && minecraft.player != null
                    && minecraft.player.getMainHandItem().is(AdaptationWheel.EXTERMINATION_SWORD.get())) {
                request(SwordAbilityNetwork.Request.ACTIVATE);
            }
        }
    }
}
