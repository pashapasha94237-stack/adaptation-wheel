package ru.pasha.adaptationwheel.client;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.analysis.LocalModelInstaller;
import ru.pasha.adaptationwheel.core.LocalModelProfile;

import java.text.NumberFormat;
import java.util.Locale;
import java.util.function.Consumer;

/** An explicit per-download choice shared by the learning tab and the settings editor. */
final class LocalModelNotice {
    private static final String KEY = "learning.adaptationwheel.experiment.download.";

    private LocalModelNotice() {}

    static boolean ownsIntegratedWorld(Minecraft mc) {
        var connection = mc.getConnection();
        var server = mc.getSingleplayerServer();
        return mc.level != null && mc.player != null && server != null && mc.isLocalServer()
                && connection != null && connection.getConnection().isMemoryConnection()
                && server.isSingleplayerOwner(mc.player.getGameProfile());
    }

    static boolean shouldDownload(Minecraft mc, boolean review, boolean neural, boolean installed, LocalModelProfile profile) {
        if (!review || !neural || !installed || !ownsIntegratedWorld(mc)) return false;
        var status = LocalModelInstaller.snapshot(profile);
        return !status.running() && status.phase() != LocalModelInstaller.Phase.READY
                && status.phase() != LocalModelInstaller.Phase.UNSUPPORTED;
    }

    static void askDownload(Screen parent, LocalModelProfile profile, Consumer<Boolean> answer) {
        var mc = Minecraft.getInstance();
        var format = NumberFormat.getNumberInstance(Locale.forLanguageTag(mc.getLanguageManager().getSelected().replace('_', '-')));
        format.setMaximumFractionDigits(1);
        String gigabytes = format.format((profile.bytes + 40_000_000L) / 1_000_000_000.0);
        mc.setScreen(new DownloadConfirmation(parent, approved -> {
            mc.setScreen(parent);
            answer.accept(approved);
        }, Component.translatable(KEY + "body", profile.label, gigabytes)));
    }

    private static final class DownloadConfirmation extends ConfirmScreen implements AdaptationScreen.Child {
        private final Screen parent;

        private DownloadConfirmation(Screen parent, BooleanConsumer answer, Component message) {
            super(answer, Component.translatable(KEY + "title"), message,
                    Component.translatable(KEY + "accept"), Component.translatable("gui.cancel"));
            this.parent = parent;
        }

        @Override public Screen menuParent() { return parent; }
    }

    static void installIfEnabled(Minecraft mc, LocalModelProfile approvedProfile) {
        if (!ownsIntegratedWorld(mc) || !LearningConfig.SPEC.isLoaded()) return;
        if (!LearningConfig.DEEP_REVIEW.get() || !LearningConfig.NEURAL_ENABLED.get() || !LearningConfig.DEEP_INSTALLED_MODEL.get()) {
            LocalModelInstaller.pause();
        } else if (approvedProfile != null && LearningConfig.DEEP_MODEL_PROFILE.get() == approvedProfile) {
            LocalModelInstaller.install(approvedProfile);
        }
    }
}
