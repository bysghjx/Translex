package top.iencand.translex.client.screen;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.cloud.CloudNoticeView;
import top.iencand.translex.client.cloud.CloudPresetSync;
import top.iencand.translex.client.config.ButtonStyleManager;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.rune.RunePart;
import top.iencand.translex.client.rune.RuneBindings;
import top.iencand.translex.client.rune.OtherRuneFilter;
import top.iencand.translex.client.message.ChatCopyText;
import top.iencand.translex.client.screen.floating.ChoiceButton;
import top.iencand.translex.client.screen.floating.FloatingForm;
import top.iencand.translex.client.screen.floating.RoundButton;
import top.iencand.translex.client.screen.floating.RoundEditBox;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.util.I18nHelper;

import top.iencand.translex.client.shaft.ShaftConfig;
import top.iencand.translex.client.shaft.ShaftField;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

import static top.iencand.translex.client.screen.floating.RoundButton.Style.*;
import static top.iencand.translex.client.screen.floating.WindowTheme.*;

/** One configuration draft survives navigation, scrolling, resizing and connection tests. */
public final class ConfigScreen extends FloatingForm {
    private enum Page { CONNECTION, TRANSLATION, SOURCES, CACHE, COPY, RUNES, SHAFT }
    private ShaftConfig.Group shaftGroup = ShaftConfig.Group.NOTICES;

    private final Screen parent;
    private final ConfigScreenController controller = new ConfigScreenController();
    private Page page = Page.CONNECTION;
    private RunePart runePicker;
    private RuneBindings.Equipped runePickerItem;
    private RuneBindings.Held heldRune;
    private RunePart otherRunePicker;
    private boolean runeDefaults;
    private java.util.Map<String, RuneBindings.Equipped> runeEquipment;
    private String status = I18nHelper.translate("translex.config.status.ready");
    private boolean statusError;
    private Button testConnectionButton;
    private int testRevision;
    private boolean showingTest;
    private boolean testing;

    public ConfigScreen(Screen parent) {
        super(Component.translatable("translex.config.title"));
        this.parent = parent;
    }

    public static ConfigScreen shaftSettings(Screen parent) {
        var screen = new ConfigScreen(parent);
        screen.page = Page.SHAFT;
        return screen;
    }

    public static ConfigScreen runeSettings(Screen parent) {
        var screen = new ConfigScreen(parent);
        screen.page = Page.RUNES;
        return screen;
    }

    public static ConfigScreen otherRunes(Screen parent) {
        var screen = runeSettings(parent);
        screen.otherRunePicker = screen.firstOtherGroup();
        return screen;
    }

    @Override protected void populate() {
        if (otherRunePicker != null) {
            otherRunePicker();
            return;
        }
        for (var tab : Page.values()) {
            tab(Component.translatable("translex.config.page." + tab.name().toLowerCase(Locale.ROOT)),
                    tab == page, () -> {
                        if (page == tab) return;
                        page = tab;
                        runePicker = null;
                        runePickerItem = null;
                        rebuildForm(true);
                    });
        }
        testConnectionButton = null;
        switch (page) {
            case CONNECTION -> connection();
            case TRANSLATION -> translation();
            case SOURCES -> sources();
            case CACHE -> cache();
            case COPY -> copy();
            case RUNES -> runes();
            case SHAFT -> shaft();
        }
        footer(button("open_webui", QUIET, this::openWebUi));
        footer(button("reload", SECONDARY, this::reloadConfig));
        footer(button("back", SECONDARY, this::onClose));
        footer(button("save", PRIMARY, this::save));
    }

    private void connection() {
        choice("preset", controller.selectedPresetDisplay(), controller.presetChoices(), ConfigScreen::presetLabel,
                value -> {
                    controller.selectPreset(value);
                    invalidateTest();
                    rebuildForm(false);
                });
        choice("provider", controller.getProvider(), List.of("openai", "anthropic"), ConfigScreen::providerLabel,
                value -> { controller.setProvider(value); invalidateTest(); });
        input("api_url", controller.getApiUrl(), 512, value -> { controller.setApiUrl(value); invalidateTest(); });
        input("model", controller.getModel(), 128, value -> { controller.setModel(value); invalidateTest(); });
        var key = input("api_key", controller.keyDraft(), 512, value -> {
            controller.setApiKeyInput(value);
            invalidateTest();
        });
        key.setHint(Component.literal(controller.apiKeyHint()));
        var clear = button("clear_key", QUIET, () -> {
            controller.clearApiKey();
            invalidateTest();
            key.setValue("");
            key.setHint(Component.literal(controller.apiKeyHint()));
            status = I18nHelper.translate("translex.config.status.api_key_clear_pending");
            statusError = false;
        });
        testConnectionButton = button("test_connection", SECONDARY, this::testConnection);
        testConnectionButton.active = !testing;
        row(clear, testConnectionButton);
    }

    private void translation() {
        choice("target_language", controller.getTargetLanguage(), List.of(TranslationPrompts.DEFAULT_TARGET_LANGUAGE, "English"),
                Function.identity(), controller::setTargetLanguage);
        choice("protocol", controller.getStyleProtocol(), List.of("TSP", "HYBRID"),
                ConfigScreen::protocolLabel, controller::setStyleProtocol);
        choice("output_mode", controller.getOutputMode(), List.of("chat", "temporary", "permanent"),
                ConfigScreen::outputModeLabel, controller::setOutputMode);
        row(help(new ChoiceButton<>(Component.translatable("translex.item.hints"), controller.getItemHintMode(),
                List.of("auto", "always", "off"), value -> I18nHelper.translate("translex.item.hints." + value),
                controller::setItemHintMode), "translex.item.hints.help"));
        toggle("ravengard_mode", controller.isRavengardMode(), controller::setRavengardMode);
        toggle("tsp_checksum", controller.isTspChecksum(), controller::setTspChecksum);
        if (!isGameLanguage(controller.getTargetLanguage())) {
            note(() -> I18nHelper.translate("translex.config.translation.webui_language_active"), WARNING);
        }
    }

    private void sources() {
        toggle("screen_translation", controller.isEnableScreenTranslation(), controller::setEnableScreenTranslation);
        toggle("npc_translation", controller.isEnableNpcTranslation(), controller::setEnableNpcTranslation);
        toggle("entity_translation", controller.isEnableEntityTranslation(), controller::setEnableEntityTranslation);
        toggle("bossbar_translation", controller.isEnableBossBarTranslation(), controller::setEnableBossBarTranslation);
        toggle("cloud_metadata_sync", controller.isEnableCloudMetadataSync(), controller::setEnableCloudMetadataSync);
        toggle("cloud_preset_packages", controller.isEnableCloudPresetPackages(), controller::setEnableCloudPresetPackages);
        toggle("cloud_notices", controller.isEnableCloudNotices(), value -> {
            controller.setEnableCloudNotices(value);
            rebuildForm(false);
        });
        input("cloud_preset_ids", controller.getEnabledCloudPresetIds(), 512, controller::setEnabledCloudPresetIds);
        note(() -> packageNames(true), MUTED);
        note(() -> packageNames(false), ACCENT);
        if (controller.isEnableCloudNotices()) {
            note(() -> cloudNotice("latest"), TEXT);
            note(() -> cloudNotice("state"), MUTED);
            note(() -> cloudNotice("first"), ACCENT);
        }
    }

    private static String packageNames(boolean available) {
        var ids = available ? CloudPresetSync.availablePackageIds() : CloudPresetSync.loadedPackageIds();
        String text = ids.isEmpty() ? I18nHelper.translate(available
                ? "translex.config.cloud_preset_ids_unavailable" : "translex.config.cloud_preset_ids_none_loaded")
                : String.join(", ", ids);
        return I18nHelper.translate(available ? "translex.config.cloud_preset_ids_available"
                : "translex.config.cloud_preset_ids_loaded", text);
    }

    private static String cloudNotice(String field) {
        var view = CloudNoticeView.current();
        String value = switch (field) {
            case "latest" -> view.latestVersion();
            case "state" -> view.state() == null ? "DISABLED" : view.state().name();
            default -> view.announcements().isEmpty() ? null : view.announcements().getFirst().title();
        };
        return I18nHelper.translate("translex.config.cloud_notice_" + field,
                value == null ? I18nHelper.translate("translex.config.cloud_notice_none") : value);
    }

    private void shaft() {
        var cfg = controller.shaft();
        toggle("shaft.enabled", cfg.enabled, value -> cfg.enabled = value);
        choice("shaft.group", shaftGroup, List.of(ShaftConfig.Group.values()),
                group -> I18nHelper.translate("translex.shaft.group." + group.name()),
                group -> { shaftGroup = group; rebuildForm(true); });
        note(() -> I18nHelper.translate("translex.shaft.warning"), 0xFFFF958C);
        for (var feature : ShaftConfig.Feature.values()) {
            if (feature.group == shaftGroup) {
                toggle("shaft." + feature.name(), cfg.features.contains(feature), value -> cfg.select(feature, value));
            }
        }
        var settings = cfg.json();
        for (var field : ShaftField.ALL) {
            if (field.group() != shaftGroup) continue;
            String value = controller.shaftValue(field, settings.get(field.id()).getAsString());
            String label = "shaft." + field.id();
            if (field.choices().isEmpty()) {
                input(label, value, field.numeric() ? 7 : field.max(), edit -> controller.editShaft(field, edit));
            } else {
                choice(label, value, field.choices(), Function.identity(), edit -> controller.editShaft(field, edit));
            }
        }
    }

    private void cache() {
        toggle("cache_persistence", controller.isEnableCachePersistence(), controller::setEnableCachePersistence);
        toggle("periodic_save", controller.isEnablePeriodicSave(), controller::setEnablePeriodicSave);
        input("save_interval", controller.getPeriodicSaveInterval(), 8, controller::setPeriodicSaveInterval);
        input("max_cache_entries", controller.getCacheMaxEntries(), 8, controller::setCacheMaxEntries);
        input("background_budget", controller.getBackgroundBudget(), 10, controller::setBackgroundBudget);
        toggle("config_shortcut", controller.isEnableConfigShortcut(), controller::setEnableConfigShortcut);
    }

    private void runes() {
        boolean zh = minecraft.getLanguageManager().getSelected().startsWith("zh");
        // Pin each editor to the items it actually showed, including through resize and rebuild.
        if (runeEquipment == null) {
            runeEquipment = RuneBindings.current();
            heldRune = RuneBindings.held();
        }
        if (runePicker != null) {
            var part = runePicker;
            var choices = part.choices();
            var item = runePickerItem;
            if (!runeDefaults) {
                note(() -> item.label(), TEXT);
                if (item.runed()) {
                    ownRuneMode();
                    note(() -> controller.originalRuneEffect(part, item, zh), ACCENT);
                }
            }
            note(() -> (zh ? part.options.zh() : part.options.en()) + "   "
                    + RunePart.layers(runeValue(part, item)).size() + "/" + RunePart.MAX_LAYERS
                    + "   ·   " + I18nHelper.translate("translex.runes.stack_hint"), ACCENT);
            var back = new RoundButton(Component.translatable("translex.runes.picker_back"), QUIET, b -> openRunePicker(null, null));
            row(back, runeChoice(part, "off", zh));
            if (!runeDefaults) {
                boolean inherited = !controller.hasItemRune(item.key());
                var reset = new RoundButton(Component.translatable(inherited
                        ? "translex.runes.item_pin" : "translex.runes.item_unbind"), QUIET, b -> {
                    if (inherited) controller.setItemRune(item.key(), controller.localRune(part));
                    else controller.unbindRune(item.key());
                    rebuildForm(false);
                });
                row(reset);
            }
            for (int i = 1; i < choices.size(); i += 2) {
                var first = runeChoice(part, choices.get(i).value(), zh);
                if (i + 1 < choices.size()) row(first, runeChoice(part, choices.get(i + 1).value(), zh));
                else row(first);
            }
            return;
        }
        if (!runeDefaults) heldRuneEntry();
        ownRuneMode();
        otherRuneMode();
        row(help(new RoundButton(Component.translatable("translex.runes.others.edit", controller.hiddenOtherRunes().size()),
                SECONDARY, b -> {
            otherRunePicker = firstOtherGroup();
            rebuildForm(true);
        }), "translex.runes.others.hint"));
        row(runeScope(false), runeScope(true));
        if (runeDefaults) note(() -> I18nHelper.translate("translex.runes.default_hint"), ACCENT);
        for (RunePart part : RunePart.values()) {
            var options = part.options;
            var item = runeEquipment.get(options.key());
            boolean enabled = runeDefaults || (item != null && item.bindable());
            String value = enabled ? runeValue(part, item) : "off";
            String label = (zh ? options.zh() : options.en()) + "  (" + (part.choices().size() - 1) + ")    ";
            if (!enabled) label += I18nHelper.translate(item == null ? "translex.runes.item_empty" : "translex.runes.no_uuid");
            else {
                if (!runeDefaults) label += "#" + item.key().substring(item.key().length() - 8) + "   " + item.name() + "   ·   ";
                label += part.title(value, zh) + "   ›";
            }
            var button = new RoundButton(Component.literal(label), SECONDARY, b -> openRunePicker(part, item))
                    .selected(!value.equals("off"));
            button.active = enabled;
            row(help(button, "translex.runes.local_help"));
        }
        note(() -> I18nHelper.translate("translex.runes.preview_hint"), TEXT);
    }

    private void heldRuneEntry() {
        if (heldRune == null) {
            note(() -> I18nHelper.translate("translex.runes.hold_prompt"), ACCENT);
            return;
        }
        var item = heldRune.item();
        if (!item.bindable()) {
            note(() -> I18nHelper.translate("translex.runes.held_no_uuid"), WARNING);
            return;
        }
        String suffix = item.key().substring(item.key().length() - 8);
        var label = Component.translatable("translex.runes.edit_held", suffix, item.name());
        row(help(new RoundButton(label, SECONDARY, b -> openRunePicker(heldRune.part(), item))
                .selected(true), "translex.runes.edit_held_help"));
    }

    private void ownRuneMode() {
        choice("hide_own_runes", controller.ownRuneMode(), List.of(ModConfig.OwnRuneMode.values()),
                mode -> I18nHelper.translate("translex.runes.mode." + mode.name()), controller::setOwnRuneMode);
    }

    private void otherRuneMode() {
        choice("hide_other_runes", controller.otherRuneMode(), List.of(ModConfig.OtherRuneMode.values()),
                mode -> I18nHelper.translate("translex.runes.others." + mode.name()), controller::setOtherRuneMode);
    }

    private RunePart firstOtherGroup() {
        for (var group : OtherRuneFilter.catalog().groups()) {
            if (group.choices().stream().anyMatch(c -> controller.hiddenOtherRunes().contains(c.value())))
                return RunePart.forKey(group.key());
        }
        return RunePart.HELMET;
    }

    private void otherRunePicker() {
        var catalog = OtherRuneFilter.catalog();
        boolean zh = minecraft.getLanguageManager().getSelected().startsWith("zh");
        var selected = controller.hiddenOtherRunes();
        for (var group : catalog.groups()) {
            var slot = RunePart.forKey(group.key());
            String label = zh ? group.zh() : group.en();
            if (slot == RunePart.WEAPON) label = zh ? "击杀" : "Kills";
            if (slot == RunePart.FARMING && !zh) label = "Farm";
            if (slot == RunePart.CHEST && !zh) label = "Chest";
            long count = group.choices().stream().filter(c -> selected.contains(c.value())).count();
            tab(Component.literal(label + (count > 0 ? " " + count : "")), slot == otherRunePicker, () -> {
                otherRunePicker = slot;
                rebuildForm(true);
            });
        }
        otherRuneMode();
        var group = catalog.groups().get(otherRunePicker.ordinal());
        var ids = group.choices().stream().map(RunePart.Choice::value).toList();
        boolean complete = selected.containsAll(ids);
        var groupAction = new RoundButton(Component.translatable(complete
                ? "translex.runes.others.clear_group" : "translex.runes.others.select_group"), SECONDARY, b -> {
            controller.selectOtherRunes(ids, !complete);
            rebuildForm(false);
        });
        row(groupAction, help(new RoundButton(Component.translatable("translex.runes.others.count",
                selected.size(), catalog.ids().size()), QUIET, b -> {
            controller.setOtherRuneMode(ModConfig.OtherRuneMode.SELECTED);
            rebuildForm(false);
        }), "translex.runes.others.hint"));
        for (int i = 0; i < group.choices().size(); i += 2) {
            var first = otherRuneChoice(group.choices().get(i), zh);
            if (i + 1 < group.choices().size()) row(first, otherRuneChoice(group.choices().get(i + 1), zh));
            else row(first);
        }
        note(() -> I18nHelper.translate("translex.runes.others.hint"), ACCENT);
        footer(new RoundButton(Component.translatable("translex.runes.others.select_all"), SECONDARY, b -> {
            controller.selectOtherRunes(catalog.ids(), true);
            rebuildForm(false);
        }));
        footer(new RoundButton(Component.translatable("translex.runes.others.clear"), SECONDARY, b -> {
            controller.clearOtherRunes();
            rebuildForm(false);
        }));
        footer(button("back", SECONDARY, this::onClose));
        footer(button("save", PRIMARY, this::save));
    }

    private RoundButton otherRuneChoice(RunePart.Choice choice, boolean zh) {
        boolean checked = controller.hiddenOtherRunes().contains(choice.value());
        String name = zh && !choice.zh().equals(choice.en()) ? choice.zh() + " · " + choice.en() : choice.en();
        var button = new RoundButton(Component.literal((checked ? "✓ " : "") + name), SECONDARY, b -> {
            controller.selectOtherRunes(List.of(choice.value()), !checked);
            rebuildForm(false);
        }).selected(checked);
        button.setTooltip(Tooltip.create(Component.literal(name + "\n" + choice.value()).append("\n")
                .append(Component.translatable("translex.runes.others.hint"))));
        return button;
    }

    private RoundButton runeScope(boolean defaults) {
        return new RoundButton(Component.translatable(defaults ? "translex.runes.scope_default" : "translex.runes.scope_item"),
                SECONDARY, b -> {
            runeDefaults = defaults;
            rebuildForm(true);
        }).selected(runeDefaults == defaults);
    }

    private String runeValue(RunePart part, RuneBindings.Equipped item) {
        if (runeDefaults) return controller.localRune(part);
        return controller.itemRune(part, item.key());
    }

    private void openRunePicker(RunePart part, RuneBindings.Equipped item) {
        runePicker = part;
        runePickerItem = item;
        rebuildForm(true);
    }

    private RoundButton runeChoice(RunePart part, String value, boolean zh) {
        var item = runePickerItem;
        String current = runeValue(part, item);
        var selected = RunePart.layers(current);
        boolean active = selected.contains(value) || (selected.isEmpty() && "off".equals(value));
        var button = new RoundButton(Component.literal((active ? "✓ " : "") + part.title(value, zh)), SECONDARY, b -> {
            String next = part.toggle(current, value);
            if (runeDefaults) controller.setLocalRune(part, next);
            else controller.setItemRune(item.key(), next);
            rebuildForm(false);
        }).selected(active);
        button.active = active || "off".equals(value) || selected.size() < RunePart.MAX_LAYERS;
        if (!"off".equals(value)) button.setTooltip(Tooltip.create(Component.literal(
                "/translex runes look preview " + part.options.key() + " " + value)));
        return button;
    }

    private void copy() {
        row(help(new ChoiceButton<>(Component.translatable("translex.copy.trigger"), controller.getChatCopyTrigger(),
                ModConfig.CHAT_COPY_TRIGGERS, value -> I18nHelper.translate("translex.copy.trigger." + value),
                controller::setChatCopyTrigger), "translex.copy.help.trigger"));
        copyToggle("name", controller.isChatCopyKeepName(), controller::setChatCopyKeepName);
        copyToggle("count", controller.isChatCopyKeepCount(), controller::setChatCopyKeepCount);
        copyToggle("button", controller.isChatCopyKeepButton(), controller::setChatCopyKeepButton);
        note(() -> I18nHelper.translate("translex.copy.preview"), ACCENT);
        note(() -> ChatCopyText.preview(new ModConfig.ChatCopySettings(controller.getChatCopyTrigger(),
                controller.isChatCopyKeepName(), controller.isChatCopyKeepCount(), controller.isChatCopyKeepButton()),
                ButtonStyleManager.isCompact(), ButtonStyleManager.isButtonEnabled()), TEXT);
    }

    private void copyToggle(String field, boolean value, Consumer<Boolean> set) {
        row(help(new ChoiceButton<>(Component.translatable("translex.copy.keep." + field), value,
                List.of(true, false), ConfigScreen::onOff, set), "translex.copy.help." + field));
    }

    private void toggle(String field, boolean value, Consumer<Boolean> set) {
        choice(field, value, List.of(true, false), ConfigScreen::onOff, set);
    }

    private <T> void choice(String field, T value, List<T> values, Function<T, String> label, Consumer<T> changed) {
        row(help(new ChoiceButton<>(Component.translatable("translex.config.field." + field),
                value, values, label, changed), "translex.config.help." + field));
    }

    private RoundEditBox input(String field, String initial, int limit, Consumer<String> set) {
        Component label = Component.translatable("translex.config.field." + field);
        var box = new RoundEditBox(font, 0, 0, 200, 18, label);
        box.setMaxLength(limit);
        if (field.equals("api_key")) box.maskInput();
        else box.setHint(Component.translatable("translex.config.hint." + field));
        box.setValue(initial);
        box.moveCursorToStart(false);
        box.setResponder(set);
        row(label.getString(), help(box, "translex.config.help." + field));
        return box;
    }

    private RoundButton button(String name, RoundButton.Style style, Runnable action) {
        return help(new RoundButton(Component.translatable("translex.config.button." + name), style,
                button -> action.run()), "translex.config.help." + name);
    }

    private static <T extends AbstractWidget> T help(T widget, String key) {
        widget.setTooltip(Tooltip.create(Component.translatable(key)));
        return widget;
    }

    @Override protected String statusText() { return status; }
    @Override protected int statusColor() { return statusError ? 0xFFFF958C : testing ? WARNING : ACCENT; }
    @Override protected String extraStatus() {
        return page == Page.CONNECTION ? controller.apiKeyStatus() : "";
    }

    private void save() {
        invalidateTest();
        // Responders update the controller immediately. Widgets from other pages can be stale.
        ConfigScreenController.SaveResult result = controller.save();
        status = result.message();
        statusError = !result.success();
        if (result.success()) {
            rebuildForm(false);
        }
    }

    private void reloadConfig() {
        invalidateTest();
        controller.reload();
        runeEquipment = null;
        runePicker = null;
        runePickerItem = null;
        heldRune = null;
        status = I18nHelper.translate("translex.config.status.reloaded");
        statusError = false;
        rebuildForm(false);
    }

    private void invalidateTest() {
        testRevision++;
        if (showingTest) {
            status = I18nHelper.translate("translex.config.status.retest");
            statusError = false;
        }
        showingTest = false;
        testing = false;
        if (testConnectionButton != null) testConnectionButton.active = true;
    }

    private void testConnection() {
        int revision = ++testRevision;
        showingTest = true;
        testing = true;
        status = I18nHelper.translate("translex.config.status.testing_connection");
        statusError = false;
        if (testConnectionButton != null) {
            testConnectionButton.active = false;
        }
        controller.testConnection(result -> {
            if (revision != testRevision) return;
            testing = false;
            status = result.message();
            statusError = !result.success();
            if (testConnectionButton != null) {
                testConnectionButton.active = true;
            }
        });
    }

    private void openWebUi() {
        invalidateTest();
        ConfigScreenController.openWebUi();
        status = I18nHelper.translate("translex.config.status.webui_opening");
        statusError = false;
    }

    private static String presetLabel(String value) {
        return "Custom".equals(value)
                ? I18nHelper.translate("translex.config.value.custom")
                : value;
    }

    private static String providerLabel(String value) {
        return switch (value) {
            case "openai" -> I18nHelper.translate("translex.config.value.provider.openai");
            case "anthropic" -> I18nHelper.translate("translex.config.value.provider.anthropic");
            default -> value;
        };
    }

    private static String protocolLabel(String value) {
        return switch (value) {
            case "SN", "sN" -> I18nHelper.translate("translex.config.value.protocol.sn");
            case "TSP" -> I18nHelper.translate("translex.config.value.protocol.tsp");
            default -> I18nHelper.translate("translex.config.value.protocol.hybrid");
        };
    }

    private static String onOff(boolean value) {
        return I18nHelper.translate(value
                ? "translex.config.value.on"
                : "translex.config.value.off");
    }

    private static String outputModeLabel(String value) {
        return switch (value) {
            case "temporary" -> I18nHelper.translate("translex.config.value.output.temporary");
            case "permanent" -> I18nHelper.translate("translex.config.value.output.permanent");
            default -> I18nHelper.translate("translex.config.value.output.chat");
        };
    }

    private static boolean isGameLanguage(String targetLanguage) {
        return TranslationPrompts.DEFAULT_TARGET_LANGUAGE.equals(targetLanguage)
                || "English".equals(targetLanguage);
    }

    @Override public void onClose() {
        if (otherRunePicker != null) {
            otherRunePicker = null;
            rebuildForm(true);
            return;
        }
        if (runePicker != null) {
            openRunePicker(null, null);
            return;
        }
        minecraft.gui.setScreen(parent);
    }

    @Override public void removed() {
        invalidateTest();
        controller.shutdown();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
