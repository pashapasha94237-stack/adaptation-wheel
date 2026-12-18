package ru.pasha.adaptationwheel.client;

import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.Connection;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterItemDecorationsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.pasha.adaptationwheel.AdaptationWheel;
import ru.pasha.adaptationwheel.server.WorldSlash;

@Mod.EventBusSubscriber(modid = AdaptationWheel.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class WorldSlashCooldownOverlay {
    private static WeakReference<LocalPlayer> owner = new WeakReference<>(null);
    private static long readyAt;

    private WorldSlashCooldownOverlay() {}

    @SubscribeEvent
    public static void register(RegisterItemDecorationsEvent event) {
        event.register(AdaptationWheel.EXTERMINATION_SWORD.get(), WorldSlashCooldownOverlay::render);
    }

    public static void receive(Connection connection, long deadline) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || player.connection.getConnection() != connection) return;
        owner = new WeakReference<>(player);
        readyAt = deadline;
    }

    private static boolean render(GuiGraphics graphics, Font font, ItemStack stack, int x, int y) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || player != owner.get() || mc.level != player.clientLevel || !WorldSlash.selected(stack)) return false;
        long remaining = readyAt - player.clientLevel.getGameTime();
        if (remaining <= 0) return false;

        int height = Mth.ceil(16F * Math.min(remaining, WorldSlash.COOLDOWN) / WorldSlash.COOLDOWN);
        graphics.fill(RenderType.guiOverlay(), x, y + 16 - height, x + 16, y + 16, 0x7FFFFFFF);
        return true;
    }
}
