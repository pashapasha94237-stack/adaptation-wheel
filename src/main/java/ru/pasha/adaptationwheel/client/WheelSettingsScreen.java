package ru.pasha.adaptationwheel.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.fml.ModList;
import ru.pasha.adaptationwheel.AdaptationConfig;
import ru.pasha.adaptationwheel.FpsAdaptationConfig;
import ru.pasha.adaptationwheel.NeuralConfig;
import ru.pasha.adaptationwheel.WheelSettings;
import ru.pasha.adaptationwheel.WheelSettings.Change;
import ru.pasha.adaptationwheel.WheelSettings.Field;
import ru.pasha.adaptationwheel.WheelSettings.Result;
import ru.pasha.adaptationwheel.WheelSettings.Scope;
import ru.pasha.adaptationwheel.WheelSkinConfig;
import ru.pasha.adaptationwheel.core.LearningMode;
import ru.pasha.adaptationwheel.core.LocalModelProfile;
import ru.pasha.adaptationwheel.core.SwordSettings;
import ru.pasha.adaptationwheel.net.WheelNetwork;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static ru.pasha.adaptationwheel.client.WheelUi.*;

/** Built-in Forge settings entry point and editor. Each section has its own draft. */
public final class WheelSettingsScreen extends Screen {
    private static final String KEY = "gui.adaptationwheel.options.";
    private static final int ROW = 24, FIRST = 57, HOME_HEIGHT = 188;
    private static int nextSave;
    private final Screen parent;
    private final Scope scope;
    private final Map<String, String> original = new LinkedHashMap<>(), draft = new LinkedHashMap<>();
    private final List<AbstractWidget> rows = new ArrayList<>();
    private final List<Label> labels = new ArrayList<>();
    private String folder = "", searchText = "";
    private int left, right, top, bottom, page, capacity, pageCount, requestId, remainingTicks;
    private Flat previous, next, apply;
    private EditBox search;
    private Result status;

    public WheelSettingsScreen(Screen parent) {
        this(parent, null);
    }

    private WheelSettingsScreen(Screen parent, Scope scope) {
        super(scope == null ? text("title") : section(scope));
        this.parent = parent;
        this.scope = scope;
        if (scope != null && scope.spec.isLoaded()) read();
    }

    private static Component text(String key, Object... arguments) { return Component.translatable(KEY + key, arguments); }
    private static Component section(Scope scope) { return text("section." + scope.name().toLowerCase(Locale.ROOT)); }

    @Override protected void init() {
        left = Math.max(8, (width - (scope == null ? 520 : 610)) / 2);
        right = width - left;
        top = scope == null ? Math.max(8, (height - HOME_HEIGHT) / 2) : 8;
        bottom = scope == null ? Math.min(height - 7, top + HOME_HEIGHT) : height - 7;
        if (scope == null) {
            home();
            addRenderableWidget(new Flat(right - 100, bottom - 32, 84, 20, Component.translatable("gui.back"), b -> onClose()));
            return;
        }
        capacity = Math.max(1, (height - 118) / ROW);
        search = addRenderableWidget(new EditBox(font, left + 16, 30, right - left - 32, 18, text("search")));
        search.setMaxLength(120);
        search.setHint(text("search"));
        search.setValue(searchText);
        search.setResponder(value -> { searchText = value; page = 0; refresh(); });
        previous = addRenderableWidget(new Flat(left + 16, height - 54, 28, 16, Component.literal("‹"), b -> move(-1)));
        next = addRenderableWidget(new Flat(right - 44, height - 54, 28, 16, Component.literal("›"), b -> move(1)));
        addRenderableWidget(new Flat(right - 100, height - 30, 84, 20, Component.translatable("gui.back"), b -> onClose()));
        apply = addRenderableWidget(new Flat(right - 190, height - 30, 84, 20, text("apply"), b -> save()).accent());
        rows.clear();
        refresh();
    }

    private boolean remote() { return minecraft.getConnection() != null && !minecraft.hasSingleplayerServer(); }

    private void home() {
        var sections = new ArrayList<>(List.of(Scope.APPEARANCE, Scope.FPS, Scope.MEMORY, Scope.RULES, Scope.UTILITY, Scope.LEARNING));
        if (NeuralConfig.ONLINE) sections.add(Scope.ONLINE);
        int w = (right - left - 44) / 2;
        for (int i = 0; i < sections.size(); i++) {
            Scope group = sections.get(i);
            Flat button = addRenderableWidget(new Flat(left + 16 + (i % 2) * (w + 12), top + 39 + (i / 2) * 26, w, 22,
                    section(group), b -> {
                if (group.world && remote()) WheelNetwork.refreshWorldSettings();
                minecraft.setScreen(new WheelSettingsScreen(this, group));
            }));
            button.active = group.spec.isLoaded() && (!group.world || minecraft.level != null) && (group != Scope.ONLINE || !remote());
            button.setTooltip(Tooltip.create(text("about." + group.name().toLowerCase(Locale.ROOT))));
        }
        ModList.get().getModContainerById("pashaboost").flatMap(mod -> ConfigScreenHandler.getScreenFactoryFor(mod.getModInfo()))
                .ifPresent(factory -> addRenderableWidget(new Flat(left + 16 + (sections.size() % 2) * (w + 12),
                        top + 39 + (sections.size() / 2) * 26, w, 22, Component.literal("Adapt Boost"),
                        b -> minecraft.setScreen(factory.apply(minecraft, this)))));
    }

    private boolean editable() {
        return scope.spec.isLoaded() && (scope.world
                ? minecraft.player != null && (minecraft.player.hasPermissions(2)
                    || minecraft.hasSingleplayerServer() && minecraft.isLocalServer())
                : scope != Scope.ONLINE || !remote());
    }

    private void read() {
        original.clear();
        for (Field field : scope.fields().values()) original.put(field.id(), field.current());
        draft.clear();
        draft.putAll(original);
    }

    private void move(int amount) {
        int newPage = Math.max(0, Math.min(pageCount - 1, page + amount));
        if (page != newPage && remainingTicks == 0) {
            page = newPage;
            refresh();
        }
    }

    private void openFolder(String path) {
        folder = path;
        page = 0;
        if (searchText.isEmpty()) refresh();
        else search.setValue("");
    }

    private void refresh() {
        for (var widget : rows) {
            if (getFocused() == widget) setFocused(null);
            removeWidget(widget);
        }
        rows.clear();
        labels.clear();
        String prefix = folder.isEmpty() ? "" : folder + ".";
        String query = searchText.strip().toLowerCase(Locale.ROOT);
        var entries = new LinkedHashSet<String>();
        var fields = scope.fields();
        for (Field field : fields.values()) {
            String id = field.id();
            if (!id.startsWith(prefix) || field.value() == AdaptationConfig.SWORD_MOB_MULTIPLIERS) continue;
            String relative = id.substring(prefix.length());
            int dot = relative.indexOf('.');
            if (query.isEmpty() && dot >= 0) entries.add(prefix + relative.substring(0, dot));
            else if (id.toLowerCase(Locale.ROOT).contains(query) || label(field).getString().toLowerCase(Locale.ROOT).contains(query))
                entries.add(id);
        }
        List<String> pages = List.copyOf(entries);
        pageCount = Math.max(1, (pages.size() + capacity - 1) / capacity);
        page = Math.max(0, Math.min(page, pageCount - 1));
        int y = FIRST;
        for (int i = page * capacity; i < Math.min(pages.size(), (page + 1) * capacity); i++, y += ROW) {
            String id = pages.get(i);
            Field field = fields.get(id);
            if (field == null) {
                rows.add(addRenderableWidget(new Flat(left + 16, y, right - left - 32, 20, folderName(id), b -> openFolder(id))));
            } else {
                setting(field, y);
            }
        }
        updateButtons();
    }

    private Component folderName(String id) {
        String key = scope.spec.getLevelTranslationKey(List.of(id.split("\\.")));
        String leaf = id.substring(id.lastIndexOf('.') + 1);
        return key != null ? Component.translatable(key) : text("folder." + leaf);
    }

    private static Component label(Field field) {
        if (field.value() == FpsAdaptationConfig.ENABLED) return text("fps_enabled");
        String key = field.spec().getTranslationKey();
        return key == null ? Component.literal(field.id()) : Component.translatable(key);
    }

    private String value(Field field) { return draft.getOrDefault(field.id(), field.fallback()); }

    private Component contextualLabel(Field field) {
        int dot = field.id().lastIndexOf('.');
        if (dot >= 0 && !searchText.isBlank())
            return Component.empty().append(folderName(field.id().substring(0, dot))).append(" · ").append(label(field));
        return label(field);
    }

    private void setting(Field field, int y) {
        int w = Math.min(230, (right - left - 38) / 2), x = right - 16 - w;
        Component label = label(field);
        labels.add(new Label(contextualLabel(field), y));
        Object initial = field.value().getDefault();
        AbstractWidget widget;
        if (field.value() == WheelSkinConfig.SKIN) {
            widget = new Flat(x, y, w, 20, Component.translatable(WheelSkinClient.chosen().translationKey()),
                    b -> minecraft.setScreen(new WheelSkinScreen(this, null)));
        } else if (field.value() == AdaptationConfig.SWORD_SPECIAL_MOBS) {
            widget = new Flat(x, y, w, 20, text("pick_mobs", value(field).lines().count()), b -> openMobs(field));
        } else if (initial instanceof List<?>) {
            widget = new Flat(x, y, w, 20, text("edit_rules", value(field).lines().count()), b -> minecraft.setScreen(new RulesScreen(field)));
        } else if (initial instanceof Boolean || initial instanceof LearningMode || initial instanceof LocalModelProfile) {
            widget = new Flat(x, y, w, 20, choice(field), b -> {
                change(field, nextChoice(field, initial));
                b.setMessage(choice(field));
            });
        } else {
            var input = new EditBox(font, x, y, w, 20, label);
            input.setMaxLength(Math.max(1024, value(field).length()));
            input.setValue(value(field));
            input.setTextColor(field.parse(value(field)) == null ? WARN : TEXT);
            input.setResponder(value -> {
                change(field, value);
                input.setTextColor(field.parse(value) == null ? WARN : TEXT);
            });
            widget = input;
        }
        widget.active = editable() && remainingTicks == 0;
        widget.setTooltip(Tooltip.create(settingTooltip(field)));
        rows.add(addRenderableWidget(widget));
    }

    private String nextChoice(Field field, Object initial) {
        if (initial instanceof LearningMode) return LearningMode.valueOf(value(field)).next().name();
        if (initial instanceof LocalModelProfile) {
            var choices = LocalModelProfile.values();
            int current = LocalModelProfile.valueOf(value(field)).ordinal();
            return choices[(current + 1) % choices.length].name();
        }
        return Boolean.toString(!Boolean.parseBoolean(value(field)));
    }

    private Component choice(Field field) {
        if (field.value().getDefault() instanceof LearningMode) return Component.translatable(LearningMode.valueOf(value(field)).translationKey());
        if (field.value().getDefault() instanceof LocalModelProfile) return Component.literal(LocalModelProfile.valueOf(value(field)).label);
        return Component.translatable(Boolean.parseBoolean(value(field)) ? "options.on" : "options.off");
    }

    private Component settingTooltip(Field field) {
        var tooltip = Component.empty().append(contextualLabel(field));
        String key = field.spec().getTranslationKey();
        if (key != null && I18n.exists(key + ".tooltip")) tooltip.append("\n").append(Component.translatable(key + ".tooltip"));
        var range = field.spec().getRange();
        if (range != null) tooltip.append("\n").append(text("range", range.getMin(), range.getMax()));
        return tooltip;
    }

    private void openMobs(Field field) {
        Field overrides = scope.field(AdaptationConfig.SWORD_MOB_MULTIPLIERS), defaultRate = scope.field(AdaptationConfig.SWORD_CURSED_MULTIPLIER);
        Object rate = defaultRate.parse(value(defaultRate));
        double multiplier = rate instanceof Double valid ? valid : (double)defaultRate.value().get();
        minecraft.setScreen(new MobSelectionScreen(this, value(field).lines().toList(),
                SwordSettings.parseMultipliers(value(overrides).lines().toList()), multiplier, (selected, perMob) -> {
            change(field, String.join("\n", selected));
            change(overrides, String.join("\n", SwordSettings.multiplierRules(perMob)));
        }));
    }

    private void change(Field field, String value) {
        draft.put(field.id(), value);
        status = null;
        updateButtons();
    }

    private Map<String, Change> changes() {
        Map<String, Change> changes = new LinkedHashMap<>();
        draft.forEach((id, value) -> {
            if (!value.equals(original.get(id))) changes.put(id, new Change(original.get(id), value));
        });
        return changes;
    }

    private void updateButtons() {
        var changes = changes();
        boolean valid = changes.entrySet().stream().allMatch(e -> scope.fields().get(e.getKey()).parse(e.getValue().after()) != null);
        apply.active = remainingTicks == 0 && !changes.isEmpty() && valid && editable();
        previous.active = remainingTicks == 0 && page > 0;
        next.active = remainingTicks == 0 && page+1 < pageCount;
        search.active = remainingTicks == 0;
    }

    private void save() {
        if (!editable()) return;
        var changes = changes();
        if (scope.world) {
            requestId = ++nextSave;
            if (!WheelNetwork.saveWorldSettings(requestId, scope, changes)) {
                saved(Result.TOO_LARGE);
                return;
            }
            remainingTicks = 160;
            refresh();
        } else if (scope == Scope.ONLINE && minecraft.hasSingleplayerServer()) {
            remainingTicks = 160;
            refresh();
            minecraft.getSingleplayerServer().submit(() -> WheelSettings.apply(scope, changes))
                    .whenCompleteAsync((result, failure) -> saved(failure == null ? result : Result.FAILED), minecraft);
        } else {
            Result result = WheelSettings.apply(scope, changes);
            if (result == Result.SAVED && scope == Scope.FPS) FpsAdaptation.enabledChanged();
            saved(result);
        }
    }

    public static void worldSaved(int id, Result result) {
        var screen = net.minecraft.client.Minecraft.getInstance().screen;
        if (screen instanceof WheelSettingsScreen settings && settings.requestId == id && settings.remainingTicks != 0)
            settings.saved(result);
    }

    public static void worldUpdated(Scope scope) {
        var screen = net.minecraft.client.Minecraft.getInstance().screen;
        if (screen instanceof WheelSettingsScreen settings && settings.scope == scope
                && settings.remainingTicks == 0 && settings.draft.equals(settings.original)) {
            settings.read();
            settings.refresh();
        }
    }

    private void saved(Result result) {
        status = result;
        remainingTicks = 0;
        if (result == Result.SAVED) read();
        refresh();
    }

    @Override public void tick() {
        if (search != null) search.tick();
        for (var widget : rows) if (widget instanceof EditBox input) input.tick();
        if (remainingTicks > 0 && --remainingTicks == 0) saved(Result.FAILED);
    }

    @Override public boolean mouseScrolled(double x, double y, double delta) {
        if (scope != null && x >= left && x < right && y >= FIRST && y < height - 54 && delta != 0) {
            move(delta < 0 ? 1 : -1);
            return true;
        }
        return super.mouseScrolled(x, y, delta);
    }

    @Override public void onClose() {
        if (remainingTicks != 0) return;
        if (!folder.isEmpty()) openFolder(folder.contains(".") ? folder.substring(0, folder.lastIndexOf('.')) : "");
        else minecraft.setScreen(parent);
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void render(GuiGraphics g, int mx, int my, float partialTick) {
        renderBackground(g);
        panel(g, left, top, right, bottom);
        Component heading = folder.isEmpty() ? title : folderName(folder);
        g.drawCenteredString(font, fit(font, heading.getString(), right - left - 30), width / 2, top + 8, GOLD);
        if (scope == null) {
            g.drawCenteredString(font, fit(font, text(minecraft.level == null ? "enter_world" : "home_hint").getString(),
                    right - left - 30), width / 2, top + 23, MUTED);
        } else {
            int room = (right - left - 42) / 2;
            for (Label row : labels)
                g.drawString(font, fit(font, row.title().getString(), room), left + 16, row.y() + 6, TEXT, false);
            g.drawCenteredString(font, text("page", page + 1, pageCount), width / 2, height - 49, MUTED);
            Component note = remainingTicks != 0 ? text("saving")
                    : status != null ? text("result." + status.name().toLowerCase(Locale.ROOT))
                    : !editable() ? text("read_only") : text(draft.equals(original) ? "current" : apply.active ? "draft" : "invalid_input");
            g.drawString(font, fit(font, note.getString(), right - left - 207), left + 16, height - 24,
                    status == Result.SAVED ? GOOD : status != null ? WARN : MUTED, false);
        }
        super.render(g, mx, my, partialTick);
    }

    private record Label(Component title, int y) {}

    private final class RulesScreen extends Screen {
        private final Field field;
        private MultiLineEditBox input;
        private String lines;

        private RulesScreen(Field field) {
            super(label(field));
            this.field = field;
            lines = value(field);
        }

        @Override protected void init() {
            int x = Math.max(16, (width-660)/2);
            input = addRenderableWidget(new MultiLineEditBox(font, x, 54, width - 2*x, height - 102, text("rules_format"), title));
            input.setCharacterLimit(Math.max(WheelSettings.MAX_TEXT, lines.length()));
            input.setValue(lines);
            Flat done = addRenderableWidget(new Flat(width/2-106, height-34, 100, 20, Component.translatable("gui.done"), b -> {
                change(field, lines);
                onClose();
            }).accent());
            done.active = field.parse(lines) != null;
            input.setValueListener(value -> {
                lines = value;
                done.active = field.parse(value) != null;
            });
            addRenderableWidget(new Flat(width/2+6, height-34, 100, 20, Component.translatable("gui.cancel"), b -> onClose()));
        }

        @Override public void onClose() { minecraft.setScreen(WheelSettingsScreen.this); }
        @Override public void tick() { input.tick(); }
        @Override public boolean isPauseScreen() { return false; }

        @Override public void render(GuiGraphics g, int mx, int my, float partialTick) {
            renderBackground(g);
            int x = Math.max(8, (width-676)/2);
            panel(g, x, 8, width-x, height-7);
            g.drawCenteredString(font, text("rules"), width/2, 16, GOLD);
            g.drawCenteredString(font, text("rules_format"), width/2, 29, MUTED);
            g.drawCenteredString(font, Component.literal("mob:minecraft:zombie=10,20,30,40,0"), width/2, 41, TEXT);
            super.render(g, mx, my, partialTick);
        }
    }
}
