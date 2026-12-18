package ru.pasha.adaptationwheel.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;
import ru.pasha.adaptationwheel.LearningConfig;
import ru.pasha.adaptationwheel.analysis.LocalModelInstaller;
import ru.pasha.adaptationwheel.analysis.LocalModelInstaller.Consent;
import ru.pasha.adaptationwheel.analysis.LocalModelInstaller.Phase;
import ru.pasha.adaptationwheel.core.LocalModelProfile;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import static ru.pasha.adaptationwheel.client.WheelUi.*;

/** Local program consent and manual setup. Source pages are plain text, copied only on request. */
final class LocalModelNotice extends Screen implements AdaptationScreen.Child {
    private static final String KEY = "learning.adaptationwheel.experiment.manual.";
    private static final String RELEASE = "https://github.com/ggml-org/llama.cpp/releases/tag/b12855";
    private static final String ARCHIVE = "llama-b12855-bin-win-vulkan-x64.zip";
    private static final int LINE = 11;

    private enum Action { ENABLE, CHECK, GUIDE }
    private record Row(FormattedCharSequence text, int color) {}
    private record Source(String repository, String revision) {
        String page(String file) {
            return "https://huggingface.co/" + repository + "/blob/" + revision + "/" + file;
        }
    }

    private final Screen parent;
    private final ClientPacketListener connection;
    private final LocalModelProfile profile;
    private final Action action;
    private final Runnable accept;
    private final List<Row> rows = new ArrayList<>();
    private Component description;
    private Flat confirm;
    private Runnable resetCopy;
    private int copiedTicks;
    private int left, right, top, bottom, visibleRows, scroll;

    private LocalModelNotice(Screen parent, LocalModelProfile profile, Action action, Runnable accept) {
        super(text(action == Action.ENABLE ? "title" : "guide", profile.label));
        this.parent = parent;
        this.connection = Minecraft.getInstance().getConnection();
        this.profile = profile;
        this.action = action;
        this.accept = accept;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable(KEY + key, args);
    }

    static Component status(Phase phase) {
        return Component.translatable("gui.adaptationwheel.options.local_model.phase." + phase.name().toLowerCase(Locale.ROOT));
    }

    static boolean ownsIntegratedWorld(Minecraft mc) {
        var connection = mc.getConnection();
        var server = mc.getSingleplayerServer();
        return mc.level != null && mc.player != null && server != null && mc.isLocalServer()
                && connection != null && connection.getConnection().isMemoryConnection()
                && server.isSingleplayerOwner(mc.player.getGameProfile());
    }

    static void applyWithConsent(Screen parent, boolean review, boolean neural, boolean installed, LocalModelProfile profile,
                                 Consumer<LocalModelProfile> apply) {
        var mc = Minecraft.getInstance();
        if (mc.screen != parent) return;
        if (!review || !neural || !installed || !ownsIntegratedWorld(mc)
                || LocalModelInstaller.snapshot(profile).consent() == Consent.CONTINUE) {
            apply.accept(null);
            return;
        }
        // Permission is for running an external program, including an already verified installation.
        mc.setScreen(new LocalModelNotice(parent, profile, Action.ENABLE, () -> apply.accept(profile)));
    }

    static void showFiles(Screen parent, LocalModelProfile profile, boolean applied) {
        var mc = Minecraft.getInstance();
        if (!ownsIntegratedWorld(mc) || mc.screen != parent) return;
        boolean check = applied && enabled() && LearningConfig.DEEP_MODEL_PROFILE.get() == profile
                && LocalModelInstaller.snapshot(profile).phase() != Phase.UNSUPPORTED;
        mc.setScreen(new LocalModelNotice(parent, profile, check ? Action.CHECK : Action.GUIDE,
                () -> checkIfEnabled(mc, profile)));
    }

    @Override protected void init() {
        left = Math.max(8, (width - 550) / 2);
        right = width - left;
        top = Math.max(6, (height - 350) / 2);
        bottom = height - top;
        visibleRows = Math.max(1, (bottom - top - 91) / LINE);
        rows.clear();
        description = title;
        resetCopy = null;
        var format = NumberFormat.getNumberInstance(Locale.forLanguageTag(minecraft.getLanguageManager().getSelected().replace('_', '-')));
        format.setMaximumFractionDigits(1);
        String size = format.format(profile.bytes / 1_000_000_000.0);
        Source source = switch (profile) {
            case QWEN3_8B -> new Source("Qwen/Qwen3-8B-GGUF", "7c41481f57cb95916b40956ab2f0b139b296d974");
            case QWEN35_9B -> new Source("unsloth/Qwen3.5-9B-GGUF", "3885219b6810b007914f3a7950a8d1b469d598a5");
        };
        var root = LocalModelInstaller.directory();
        String displayRoot = "%LOCALAPPDATA%\\AdaptationWheel\\local-model\\";
        add(switch (action) {
            case ENABLE -> text("consent");
            case CHECK -> text("check");
            case GUIDE -> LocalModelInstaller.snapshot(profile).phase() == Phase.UNSUPPORTED
                    ? status(Phase.UNSUPPORTED) : text("read_only");
        }, GOLD);
        add(text("local"), TEXT);
        add(text("risk"), WARN);
        add(text("fallback"), MUTED);
        add(text("steps"), GOLD);
        add(text("runtime", ARCHIVE), TEXT);
        if (root != null) add(Component.literal(displayRoot + "runtime"), GOOD);
        add(text("model", source.repository(), size), TEXT);
        if (root != null) add(Component.literal(displayRoot + profile.fileName), GOOD);
        else add(Component.literal(profile.fileName), GOOD);
        add(text("existing"), MUTED);
        scroll = Math.min(scroll, maxScroll());

        int w = (right - left - 32) / 3;
        copyButton(left + 10, w, "folder", root == null ? null : root.toString());
        copyButton(left + 16 + w, w, "engine", RELEASE);
        copyButton(left + 22 + 2 * w, w, "weights", source.page(profile.fileName));
        int half = (right - left - 26) / 2;
        boolean guide = action == Action.GUIDE;
        addRenderableWidget(new Flat(guide ? width / 2 - half / 2 : right - 10 - half, bottom - 28, half, 20,
                action == Action.ENABLE ? text("decline") : Component.translatable("gui.back"), b -> onClose()));
        if (!guide) {
            confirm = addRenderableWidget(new Flat(left + 10, bottom - 28, half, 20,
                    text(action == Action.ENABLE ? "accept" : "recheck"), b -> finish(true)).accent());
            updateCheck();
        }
    }

    private void add(Component paragraph, int color) {
        description = description.copy().append("\n").append(paragraph);
        for (var line : font.split(paragraph, right - left - 30)) rows.add(new Row(line, color));
    }

    private void copyButton(int x, int w, String key, String value) {
        var button = addRenderableWidget(new Flat(x, bottom - 51, w, 17, text(key), b -> {
            if (resetCopy != null) resetCopy.run();
            minecraft.keyboardHandler.setClipboard(value);
            copiedTicks = 30;
            resetCopy = () -> b.setMessage(text(key));
            b.setMessage(text("copied"));
        }));
        button.active = value != null;
        if (value != null) button.setTooltip(Tooltip.create(text("copy", value)));
    }

    private boolean validWorld() {
        return minecraft.getConnection() == connection && ownsIntegratedWorld(minecraft);
    }

    private void updateCheck() {
        if (action == Action.GUIDE) return;
        Consent consent = LocalModelInstaller.snapshot(profile).consent();
        confirm.active = consent == Consent.ASK && (action == Action.ENABLE
                || enabled() && LearningConfig.DEEP_MODEL_PROFILE.get() == profile);
        confirm.setMessage(text(consent == Consent.WAIT ? "checking" : action == Action.ENABLE ? "accept" : "recheck"));
    }

    @Override public void tick() {
        if (!validWorld()) {
            minecraft.setScreen(null);
            return;
        }
        updateCheck();
        if (resetCopy != null && --copiedTicks == 0) {
            resetCopy.run();
            resetCopy = null;
        }
    }

    private void finish(boolean approved) {
        if (minecraft.screen != this) return;
        if (!validWorld()) {
            minecraft.setScreen(null);
            return;
        }
        if (approved) {
            updateCheck();
            if (confirm == null || !confirm.active) return;
        }
        minecraft.setScreen(parent);
        if (approved && minecraft.screen == parent && validWorld()) accept.run();
    }

    @Override public void onClose() { finish(false); }
    @Override public Screen menuParent() { return parent; }
    @Override public Component getNarrationMessage() { return description == null ? title : description; }

    private int maxScroll() { return Math.max(0, rows.size() - visibleRows); }

    @Override public boolean mouseScrolled(double x, double y, double delta) {
        scroll = Mth.clamp(scroll - (int) Math.signum(delta) * 3, 0, maxScroll());
        return true;
    }

    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        switch (key) {
            case GLFW.GLFW_KEY_UP -> scroll--;
            case GLFW.GLFW_KEY_DOWN -> scroll++;
            case GLFW.GLFW_KEY_PAGE_UP -> scroll -= visibleRows;
            case GLFW.GLFW_KEY_PAGE_DOWN -> scroll += visibleRows;
            case GLFW.GLFW_KEY_HOME -> scroll = 0;
            case GLFW.GLFW_KEY_END -> scroll = maxScroll();
            default -> { return super.keyPressed(key, scanCode, modifiers); }
        }
        scroll = Mth.clamp(scroll, 0, maxScroll());
        return true;
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partialTick) {
        renderBackground(g);
        panel(g, left, top, right, bottom);
        g.drawCenteredString(font, fit(font, title.getString(), right - left - 20), width / 2, top + 10, GOLD);
        int y = top + 27;
        for (int i = 0; i < visibleRows && i + scroll < rows.size(); i++) {
            var row = rows.get(scroll + i);
            g.drawString(font, row.text(), left + 12, y + i * LINE, row.color(), false);
        }
        if (maxScroll() > 0) {
            int h = visibleRows * LINE, thumb = Math.max(10, h * visibleRows / rows.size());
            int start = y + (h - thumb) * scroll / maxScroll();
            g.fill(right - 9, y, right - 6, y + h, TRACK);
            g.fill(right - 9, start, right - 6, start + thumb, GOLD);
            if (scroll < maxScroll()) g.drawCenteredString(font, text("scroll"), width / 2, bottom - 63, MUTED);
        }
        super.render(g, mx, my, partialTick);
    }

    static boolean enabled() {
        return LearningConfig.SPEC.isLoaded() && LearningConfig.DEEP_REVIEW.get()
                && LearningConfig.NEURAL_ENABLED.get() && LearningConfig.DEEP_INSTALLED_MODEL.get();
    }

    static void pauseIfDisabled(Minecraft mc) {
        var active = LocalModelInstaller.activeProfile();
        if (active != null && (!ownsIntegratedWorld(mc) || !enabled() || LearningConfig.DEEP_MODEL_PROFILE.get() != active)) {
            LocalModelInstaller.pause();
        }
    }

    static void tick(Minecraft mc) {
        pauseIfDisabled(mc);
    }

    static void logout() {
        LocalModelInstaller.pause();
    }

    static void checkIfEnabled(Minecraft mc, LocalModelProfile approvedProfile) {
        pauseIfDisabled(mc);
        if (approvedProfile != null && ownsIntegratedWorld(mc) && enabled()
                && LearningConfig.DEEP_MODEL_PROFILE.get() == approvedProfile) LocalModelInstaller.install(approvedProfile);
    }
}
