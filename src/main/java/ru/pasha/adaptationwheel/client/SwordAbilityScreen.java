package ru.pasha.adaptationwheel.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.pasha.adaptationwheel.net.SwordAbilityNetwork.Request;
import ru.pasha.adaptationwheel.server.SwordAbilities.Ability;
import ru.pasha.adaptationwheel.server.SwordAbilities.Status;

/** The active sword ability is a player choice, displayed using the server's reply. */
public final class SwordAbilityScreen extends Screen implements AdaptationScreen.Child {
    public static final String TITLE_KEY = "gui.adaptationwheel.sword_abilities";
    private static final int PANEL_HEIGHT = 105;
    private final Screen parent;
    private int panelWidth, top, refresh;
    private Button echo, clear;
    private Status status;
    private boolean unavailable;

    public SwordAbilityScreen(Screen parent) {
        super(Component.translatableWithFallback(TITLE_KEY, "Sword abilities"));
        this.parent = parent;
    }

    public static void receive(Status status) {
        if (Minecraft.getInstance().screen instanceof SwordAbilityScreen screen) {
            screen.status = status;
            screen.updateButtons();
        }
    }

    @Override protected void init() {
        panelWidth = Math.min(290, width - 12);
        top = Math.max(4, (height - PANEL_HEIGHT) / 2);
        int left = (width - panelWidth) / 2 + 12;
        echo = addRenderableWidget(Button.builder(text("echo", "Echo"), button -> request(Request.ECHO))
                .bounds(left, top + 39, panelWidth - 24, 20).build());
        int clearWidth = (panelWidth - 28) / 2;
        clear = addRenderableWidget(Button.builder(text("clear", "Clear selection"), button -> request(Request.CLEAR))
                .bounds(left, top + 73, clearWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> onClose())
                .bounds(left + clearWidth + 4, top + 73, panelWidth - 28 - clearWidth, 20).build());
        request(Request.STATUS);
    }

    private void updateButtons() {
        boolean unlocked = status != null && status.echoUnlocked();
        boolean selected = status != null && status.selected() == Ability.ECHO;
        Component name = text("echo", "Warden Echo");
        echo.setMessage(selected ? text("selected", "%s (selected)", name) : name);
        echo.active = unlocked && !selected && !unavailable;
        echo.setTooltip(Tooltip.create(unlocked
                ? text("echo_hint", "The next charged hit echoes to two enemies within 6 blocks of the target for half and quarter damage.")
                : text("echo_unlock", "Reach stage V against the Warden and defeat a Warden with the sword.")));
        clear.active = selected && !unavailable;
    }

    private void request(Request request) {
        unavailable = !SwordAbilityKeys.request(request);
        refresh = 20;
        updateButtons();
    }

    @Override public void tick() {
        if (!unavailable && --refresh <= 0) request(Request.STATUS);
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        int left = (width - panelWidth) / 2;
        WheelUi.panel(graphics, left, top, left + panelWidth, top + PANEL_HEIGHT);
        graphics.drawCenteredString(font, title, width / 2, top + 9, WheelUi.GOLD);
        Component line = unavailable ? text("unavailable", "Sword abilities are unavailable")
                : status == null ? text("loading", "Waiting for the server…")
                : text("key", "Activate with %s", SwordAbilityKeys.ACTIVATE.getTranslatedKeyMessage());
        graphics.drawCenteredString(font, WheelUi.fit(font, line.getString(), panelWidth - 16), width / 2,
                top + 23, WheelUi.MUTED);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override public Screen menuParent() { return parent; }
    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }

    private static Component text(String key, String fallback, Object... args) {
        return Component.translatableWithFallback(TITLE_KEY + "." + key, fallback, args);
    }
}
