package top.iencand.translex.client.rune;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.config.ModConfig.OtherRuneMode;
import top.iencand.translex.client.screen.ConfigScreen;
import top.iencand.translex.client.rune.RuneRecording.Mode;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;

public final class RuneCommands {
    private RuneCommands() {}

    public static LiteralArgumentBuilder<FabricClientCommandSource> tree() {
        var wardrobe = literal("wardrobe").executes(ctx -> wardrobe(ctx.getSource(), null));
        var preview = literal("preview").executes(ctx -> list(ctx.getSource(), null))
                .then(literal("off").executes(ctx -> {
                    SkyBlockRunes.stopPreview();
                    ctx.getSource().sendFeedback(Component.translatable("translex.runes.preview_stopped"));
                    return 1;
                }));
        var local = literal("local").executes(ctx -> status(ctx.getSource()))
                .then(literal("off").executes(ctx -> {
                    var draft = ModConfig.createDraft();
                    draft.config().localRunes.clear();
                    // Do not erase the UUIDs of stored, traded or unequipped items.
                    for (var item : RuneBindings.current().values()) draft.config().itemRunes.remove(item.key());
                    return commit(ctx.getSource(), draft);
                }));
        var defaults = literal("default").executes(ctx -> status(ctx.getSource()));
        var unbind = literal("unbind");
        for (RunePart part : RunePart.values()) {
            wardrobe.then(literal(part.options.key()).executes(ctx -> wardrobe(ctx.getSource(), part)));
            local.then(styles(part, "local"));
            defaults.then(styles(part, "default"));
            unbind.then(literal(part.options.key()).executes(ctx -> unbind(ctx.getSource(), part)));
            preview.then(styles(part, "preview").executes(ctx -> list(ctx.getSource(), part)));
        }
        var stack = literal("stack");
        var remove = literal("remove");
        var save = literal("save").executes(ctx -> captureMenu(ctx.getSource(), true));
        var useFile = literal("import");
        for (RunePart part : RunePart.values()) {
            stack.then(styles(part, "stack"));
            remove.then(styles(part, "remove"));
            save.then(literal(part.options.key()).then(argument("name", StringArgumentType.greedyString())
                    .executes(ctx -> saveRecording(ctx.getSource(), part, StringArgumentType.getString(ctx, "name"),
                            RuneRecording.last(), null))));
            useFile.then(literal(part.options.key()).then(argument("file", StringArgumentType.word())
                    .suggests((ctx, b) -> {
                        for (var file : RuneLibrary.recordings()) if (file.startsWith(b.getRemaining())) b.suggest(file);
                        return b.buildFuture();
                    })
                    .then(argument("name", StringArgumentType.greedyString())
                            .executes(ctx -> saveRecording(ctx.getSource(), part, StringArgumentType.getString(ctx, "name"),
                                    null, StringArgumentType.getString(ctx, "file"))))));
        }
        var capture = literal("capture").executes(ctx -> captureMenu(ctx.getSource(), false));
        var lobbyCapture = literal("lobby");
        var record = literal("record").executes(ctx -> RuneRecording.start(ctx.getSource(), Mode.SELF, false, null, null));
        var lobbyRecord = literal("lobby").executes(ctx -> RuneRecording.start(ctx.getSource(), Mode.SELF, true, null, null));
        for (var mode : Mode.values()) {
            capture.then(capture(mode, false));
            lobbyCapture.then(capture(mode, true));
            record.then(literal(mode.key).executes(ctx -> RuneRecording.start(ctx.getSource(), mode, false, null, null)));
            lobbyRecord.then(literal(mode.key).executes(ctx -> RuneRecording.start(ctx.getSource(), mode, true, null, null)));
        }
        capture.then(lobbyCapture);
        record.then(lobbyRecord);
        return literal("runes").executes(ctx -> wardrobe(ctx.getSource(), null))
                .then(studio())
                .then(literal("config").executes(ctx -> settings(ctx.getSource())))
                .then(literal("status").executes(ctx -> status(ctx.getSource())))
                .then(capture).then(save).then(useFile).then(stack).then(remove).then(defaults).then(unbind).then(wardrobe)
                .then(literal("library").executes(ctx -> library(ctx.getSource())))
                .then(literal("recordings").executes(ctx -> recordings(ctx.getSource())))
                .then(literal("inspect").executes(ctx -> RuneInspection.start(ctx.getSource())))
                .then(record
                        .then(literal("stop").executes(ctx -> RuneRecording.stop(ctx.getSource(), false)))
                        .then(literal("cancel").executes(ctx -> RuneRecording.stop(ctx.getSource(), true))))
                .then(literal("replay").executes(ctx -> RuneRecording.replay(ctx.getSource()))
                        .then(literal("motion").executes(ctx -> RuneRecording.replayMotion(ctx.getSource()))))
                .then(literal("reload").executes(ctx -> {
                    int loaded = RuneRules.reload();
                    if (loaded < 0) {
                        ctx.getSource().sendError(Component.translatable("translex.runes.reload_failed"));
                        return 0;
                    }
                    RuneLibrary.refresh();
                    SkyBlockRunes.reloadSession();
                    ctx.getSource().sendFeedback(Component.translatable("translex.runes.reloaded", loaded));
                    return 1;
                }))
                .then(others()).then(action("hide", true)).then(action("show", false)).then(local).then(preview);
    }

    private static int settings(FabricClientCommandSource source) {
        var client = Minecraft.getInstance();
        source.sendFeedback(Component.translatable("translex.prefix")
                .append(Component.translatable("translex.runes.hold_hint"))
                .append(link(Component.translatable("translex.runes.wardrobe").getString(), "wardrobe"))
                .append(link(Component.translatable("translex.runes.status_link").getString(), "status")));
        // Let the chat screen finish closing before opening the settings page.
        client.schedule(() -> client.gui.setScreen(ConfigScreen.runeSettings(client.gui.screen())));
        return 1;
    }

    private static int wardrobe(FabricClientCommandSource source, RunePart part) {
        var mc = Minecraft.getInstance();
        if (!SkyBlockRunes.inSkyBlock(mc)) return error(source, "need_skyblock");
        mc.schedule(() -> RuneWardrobe.open(mc, part));
        return 1;
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> studio() {
        var studio = literal("studio").executes(ctx -> {
            var mc = Minecraft.getInstance();
            var level = mc.level;
            mc.schedule(() -> {
                if (level != null && mc.level == level && mc.player != null)
                    mc.gui.setScreen(new RuneStudioScreen(mc, RuneDesigns.EXAMPLE));
            });
            return 1;
        });
        for (String action : java.util.List.of("edit", "reload")) {
            studio.then(literal(action).then(argument("id", StringArgumentType.greedyString())
                    .suggests((ctx, b) -> {
                        for (var entry : RuneLibrary.entries())
                            if (entry.design() && entry.id().startsWith(b.getRemaining())) b.suggest(entry.id());
                        return b.buildFuture();
                    })
                    .executes(ctx -> design(ctx.getSource(), action, StringArgumentType.getString(ctx, "id")))));
        }
        return studio;
    }

    private static int design(FabricClientCommandSource source, String action, String id) {
        var mc = Minecraft.getInstance();
        var level = mc.level;
        Thread.startVirtualThread(() -> {
            try {
                if ("edit".equals(action)) {
                    String json = RuneLibrary.designSource(id);
                    mc.schedule(() -> {
                        if (mc.level == level && mc.player != null && mc.gui.screen() == null)
                            mc.gui.setScreen(new RuneStudioScreen(mc, json, id));
                    });
                } else {
                    var replacement = RuneLibrary.reloadDesign(id);
                    mc.execute(() -> {
                        if (mc.level == level) source.sendFeedback(Component.translatable(
                                "translex.runes.design_loaded", replacement.name(), replacement.emitterCount()));
                    });
                }
            } catch (java.io.IOException | RuntimeException failure) {
                mc.execute(() -> {
                    if (mc.level == level) source.sendError(Component.translatable("translex.runes.design_failed",
                            failure instanceof IllegalArgumentException ? failure.getMessage() : id));
                });
            }
        });
        return 1;
    }

    private static int captureMenu(FabricClientCommandSource source, boolean previous) {
        var client = Minecraft.getInstance();
        if (previous && RuneRecording.last() == null) return error(source, "record_missing");
        boolean lobby = !SkyBlockRunes.inSkyBlock(client);
        if (!previous && lobby && !SkyBlockRunes.onHypixel(client)) return error(source, "need_hypixel");
        boolean zh = client.getLanguageManager().getSelected().startsWith("zh");
        source.sendFeedback(Component.translatable("translex.runes.capture_menu").withStyle(ChatFormatting.GOLD));
        for (String who : previous ? java.util.List.of("save") : java.util.List.of("target", "self", "others")) {
            String prefix = previous ? "save " : "capture " + (lobby ? "lobby " : "") + who + " ";
            var row = Component.translatable("translex.runes.capture_" + who);
            for (var part : RunePart.values()) {
                String command = "/translex runes " + prefix + part.options.key() + " ";
                row.append(Component.literal("  [" + (zh ? part.options.zh() : part.options.en()) + "]")
                        .withStyle(style -> style.withColor(ChatFormatting.AQUA)
                                .withClickEvent(new ClickEvent.SuggestCommand(command))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal(command)))));
            }
            source.sendFeedback(row);
        }
        return 1;
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> capture(Mode mode, boolean lobby) {
        var root = literal(mode.key);
        for (var part : RunePart.values()) {
            root.then(literal(part.options.key()).then(argument("name", StringArgumentType.greedyString())
                    .executes(ctx -> RuneRecording.start(ctx.getSource(), mode, lobby, part, StringArgumentType.getString(ctx, "name")))));
        }
        return root;
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> styles(RunePart part, String action) {
        return literal(part.options.key()).then(argument("look", StringArgumentType.greedyString())
                .suggests((ctx, b) -> {
                    var active = RunePart.layers(currentLook(part));
                    for (var choice : part.choices()) {
                        if ("off".equals(choice.value()) && !"local".equals(action) && !"default".equals(action)) continue;
                        if ("remove".equals(action) && !active.contains(choice.value())) continue;
                        if ("stack".equals(action) && active.contains(choice.value())) continue;
                        if (choice.value().startsWith(b.getRemaining())) b.suggest(choice.value());
                    }
                    return b.buildFuture();
                })
                .executes(ctx -> select(ctx.getSource(), part, action, StringArgumentType.getString(ctx, "look"))));
    }

    private static int error(FabricClientCommandSource source, String key) {
        source.sendError(Component.translatable("translex.runes." + key));
        return 0;
    }

    private static String currentLook(RunePart part) {
        var item = RuneBindings.snapshot().get(part.options.key());
        return ModConfig.runeSettings().selected(part, item == null ? "" : item.key());
    }

    private static int unbind(FabricClientCommandSource source, RunePart part) {
        var item = RuneBindings.current(part);
        if (item == null || !item.bindable()) return error(source, "item_missing");
        var draft = ModConfig.createDraft();
        draft.config().itemRunes.remove(item.key());
        int result = commit(source, draft);
        if (result == 1) source.sendFeedback(Component.translatable("translex.runes.item_reset", item.label()));
        return result;
    }

    private static int select(FabricClientCommandSource source, RunePart part, String action, String requested) {
        var item = "preview".equals(action) || "default".equals(action) ? null : RuneBindings.current(part);
        return select(source, part, action, requested, item);
    }

    private static int select(FabricClientCommandSource source, RunePart part, String action, String requested,
                              RuneBindings.Equipped item) {
        boolean defaults = "default".equals(action);
        if (!defaults && !"preview".equals(action) && (item == null || !item.bindable())) return error(source, "item_missing");
        String look = requested;
        if (!part.selectable(look) && RuneLibrary.validName(look)) look = RuneLibrary.id(part, look);
        var draft = ModConfig.createDraft();
        var cfg = draft.config();
        var current = RuneBindings.selected(part, item == null ? "" : item.key(), cfg.localRunes, cfg.itemRunes);
        boolean selected = RunePart.layers(current).contains(look);
        if (!part.selectable(look) && !("remove".equals(action) && selected)) return error(source, "unknown_style");
        if (!defaults && !"local".equals(action) && look.equals("off")) return error(source, "unknown_style");
        if ("preview".equals(action)) {
            if (RuneLibrary.has(part, look)) {
                final String id = look;
                var mc = Minecraft.getInstance();
                var connection = mc.getConnection();
                RuneLibrary.load(look).thenAccept(pattern -> mc.execute(() -> {
                    if (connection != mc.getConnection()) return;
                    if (pattern == null) error(source, "read_failed");
                    else preview(source, part, id);
                }));
                return 1;
            }
            return preview(source, part, look);
        }
        if (defaults) {
            part.set(cfg.localRunes, look);
            return commit(source, draft);
        }
        if (!"local".equals(action)) {
            boolean add = "stack".equals(action);
            if (add == selected) return status(source);
            if (add && RunePart.layers(current).size() >= RunePart.MAX_LAYERS) return error(source, "stack_full");
            look = part.toggle(current, look);
        }
        RuneBindings.set(cfg.itemRunes, item.key(), look);
        int result = commit(source, draft);
        if (result == 1) {
            boolean zh = Minecraft.getInstance().getLanguageManager().getSelected().startsWith("zh");
            source.sendFeedback(Component.translatable("translex.runes.item_set", item.label(), part.title(look, zh)));
            if (item.runed() && !cfg.hideOwnSkyBlockRunes && !cfg.replaceBoundRunes && !"off".equals(look))
                source.sendFeedback(Component.translatable("translex.runes.item_paused")
                        .append(link(Component.translatable("translex.runes.mode.BOUND").getString(), "hide bound")));
        }
        return result;
    }

    static int saveRecording(FabricClientCommandSource source, RunePart part, String name, RuneClip clip, String file) {
        return saveRecording(source, part, name, clip, file, RuneBindings.current(part));
    }

    static int saveRecording(FabricClientCommandSource source, RunePart part, String name, RuneClip clip, String file,
                             RuneBindings.Equipped item) {
        if (!RuneLibrary.validName(name)) return error(source, "name_invalid");
        if (RuneLibrary.has(part, RuneLibrary.id(part, name))) return error(source, "name_taken");
        if (clip == null && file == null) return error(source, "record_missing");
        var mc = Minecraft.getInstance();
        var connection = mc.getConnection();
        source.sendFeedback(Component.translatable("translex.runes.saving", name));
        Thread.startVirtualThread(() -> {
            try {
                var saved = RuneLibrary.save(part, name, clip == null ? RuneLibrary.readRecording(file) : clip);
                mc.execute(() -> {
                    if (connection != mc.getConnection()) return;
                    source.sendFeedback(Component.translatable("translex.runes.saved", name)
                            .append(link(Component.translatable("translex.runes.library_open").getString(), "library")));
                    if (item != null && item.bindable()) select(source, part, "stack", saved.id(), item);
                    else source.sendFeedback(Component.translatable("translex.runes.item_saved_only", part.options.key(), saved.id()));
                });
            } catch (Exception failure) {
                String key = failure instanceof java.nio.file.FileAlreadyExistsException ? "name_taken"
                        : failure instanceof IllegalArgumentException ? "save_empty" : "read_failed";
                mc.execute(() -> { if (connection == mc.getConnection()) error(source, key); });
            }
        });
        return 1;
    }

    private static int library(FabricClientCommandSource source) {
        RuneBindings.current();
        var entries = RuneLibrary.entries();
        source.sendFeedback(Component.translatable("translex.runes.library_title", entries.size())
                .append(link(Component.translatable("translex.runes.studio").getString(), "studio"))
                .append(link(Component.translatable("translex.runes.library_capture").getString(), "capture"))
                .append(link(Component.translatable("translex.runes.library_history").getString(), "recordings")));
        for (var entry : entries) {
            String target = entry.part().options.key() + " " + entry.id();
            boolean on = RunePart.layers(currentLook(entry.part())).contains(entry.id());
            String action = on ? "remove" : "stack";
            var line = Component.literal(entry.part().options.key() + " · " + entry.name())
                    .append(link(Component.translatable("translex.runes.library_preview").getString(), "preview " + target))
                    .append(link(Component.translatable("translex.runes.library_" + action).getString(), action + " " + target));
            if (entry.design()) line.append(link(Component.translatable("translex.runes.design_edit").getString(), "studio edit " + entry.id()))
                    .append(link(Component.translatable("translex.runes.design_reload").getString(), "studio reload " + entry.id()));
            source.sendFeedback(line);
        }
        return 1;
    }

    private static int recordings(FabricClientCommandSource source) {
        source.sendFeedback(Component.translatable("translex.runes.import_tip"));
        for (var file : RuneLibrary.recordings()) {
            source.sendFeedback(Component.literal(file).withStyle(style -> style.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent.CopyToClipboard(file))));
        }
        return 1;
    }

    private static int list(FabricClientCommandSource source, RunePart part) {
        boolean zh = Minecraft.getInstance().getLanguageManager().getSelected().startsWith("zh");
        var message = Component.translatable(part == null ? "translex.runes.preview_parts" : "translex.runes.preview_styles")
                .withStyle(ChatFormatting.GOLD);
        if (part == null) {
            message.append(link(Component.translatable("translex.runes.wardrobe").getString(), "wardrobe"));
            for (RunePart category : RunePart.values()) {
                var options = category.options;
                String title = (zh ? options.zh() : options.en()) + " (" + (category.choices().size() - 1) + ")";
                message.append(link(title, "preview " + options.key()));
            }
        } else {
            for (var choice : part.choices()) {
                String look = choice.value();
                if (!look.equals("off")) message.append(link(part.title(look, zh), "preview " + part.options.key() + " " + look));
            }
        }
        source.sendFeedback(message);
        return 1;
    }

    static Component link(String title, String action) {
        String command = "/translex runes " + action;
        return Component.literal("  [" + title + "]").withStyle(style -> style.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(command))));
    }

    private static int preview(FabricClientCommandSource source, RunePart part, String look) {
        var mc = Minecraft.getInstance();
        if (!SkyBlockRunes.preview(mc, part, look)) {
            source.sendError(Component.translatable("translex.runes.need_skyblock"));
            return 0;
        }
        String title = part.title(look, mc.getLanguageManager().getSelected().startsWith("zh"));
        String hint = part == RunePart.HELMET || part == RunePart.CHEST
                ? "translex.runes.preview_worn" : "translex.runes.preview_ahead";
        source.sendFeedback(Component.translatable(hint, title, LocalRunes.PREVIEW_TICKS / 20)
                .append(link(Component.translatable("translex.runes.preview_back").getString(), "preview " + part.options.key()))
                .append(link(Component.translatable("translex.runes.preview_stop").getString(), "preview off")));
        return 1;
    }

    private enum Change { ONLY, ADD, REMOVE }

    private static LiteralArgumentBuilder<FabricClientCommandSource> others() {
        var root = literal("others").executes(ctx -> {
            var mc = Minecraft.getInstance();
            mc.schedule(() -> mc.gui.setScreen(ConfigScreen.otherRunes(mc.gui.screen())));
            return 1;
        });
        for (var change : Change.values()) {
            root.then(literal(change.name().toLowerCase(java.util.Locale.ROOT))
                    .then(argument("ids", StringArgumentType.greedyString())
                            .suggests((ctx, b) -> {
                                String input = b.getRemainingLowerCase();
                                int last = Math.max(input.lastIndexOf(','), input.lastIndexOf(' ')) + 1;
                                var tail = b.createOffset(b.getStart() + last);
                                for (String id : OtherRuneFilter.catalog().ids()) {
                                    String word = id.toLowerCase(java.util.Locale.ROOT);
                                    if (word.startsWith(tail.getRemainingLowerCase())) tail.suggest(word);
                                }
                                return tail.buildFuture();
                            })
                            .executes(ctx -> selectOthers(ctx.getSource(), change, StringArgumentType.getString(ctx, "ids")))));
        }
        return root.then(literal("all").executes(ctx -> set(ctx.getSource(), true, false, true)))
                .then(literal("show").executes(ctx -> set(ctx.getSource(), false, false, true)))
                .then(literal("selected").executes(ctx -> selectOthers(ctx.getSource(), Change.ADD, null)))
                .then(literal("clear").executes(ctx -> selectOthers(ctx.getSource(), Change.ONLY, null)));
    }

    private static int selectOthers(FabricClientCommandSource source, Change change, String input) {
        var draft = ModConfig.createDraft();
        var cfg = draft.config();
        var known = OtherRuneFilter.catalog().ids();
        var ids = new java.util.LinkedHashSet<String>();
        if (input != null) {
            for (String raw : input.strip().split("\\s*,\\s*|\\s+", -1)) {
                try {
                    String id = OtherRuneFilter.normalize(raw);
                    if (!known.contains(id) && !(change == Change.REMOVE && cfg.hiddenOtherRunes.contains(id)))
                        throw new IllegalArgumentException();
                    ids.add(id);
                } catch (IllegalArgumentException invalid) {
                    source.sendError(Component.translatable("translex.runes.others.unknown", raw));
                    return 0;
                }
            }
        }
        if (change == Change.ONLY) cfg.hiddenOtherRunes.clear();
        if (change == Change.REMOVE) {
            if (cfg.otherRuneMode() == OtherRuneMode.ALL) cfg.hiddenOtherRunes.addAll(known);
            cfg.hiddenOtherRunes.removeAll(ids);
        } else cfg.hiddenOtherRunes.addAll(ids);
        cfg.otherRuneMode(OtherRuneMode.SELECTED);
        return commit(source, draft);
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> action(String name, boolean hide) {
        var command = literal(name)
                .executes(ctx -> set(ctx.getSource(), hide, true, true))
                .then(literal("self").executes(ctx -> set(ctx.getSource(), hide, true, false)))
                .then(literal("others").executes(ctx -> set(ctx.getSource(), hide, false, true)));
        if (hide) command.then(literal("bound").executes(ctx -> {
            var draft = ModConfig.createDraft();
            draft.config().ownRuneMode(ModConfig.OwnRuneMode.BOUND);
            return commit(ctx.getSource(), draft);
        }));
        return command;
    }

    private static int set(FabricClientCommandSource source, boolean hide, boolean self, boolean others) {
        var draft = ModConfig.createDraft();
        if (self) draft.config().ownRuneMode(hide ? ModConfig.OwnRuneMode.ALL : ModConfig.OwnRuneMode.ORIGINAL);
        if (others) draft.config().otherRuneMode(hide ? OtherRuneMode.ALL : OtherRuneMode.SHOW);
        return commit(source, draft);
    }

    private static int commit(FabricClientCommandSource source, ModConfig.Draft draft) {
        var result = ModConfig.commitDraft(draft);
        if (!result.saved()) {
            String key = ModConfig.hasReadError() ? "translex.error.config_recovery" : switch (result.error()) {
                case "write" -> "translex.config.error.save_write";
                case "conflict" -> "translex.config.error.conflict";
                default -> "translex.config.error.save_invalid";
            };
            source.sendError(Component.translatable(key));
            return 0;
        }
        return status(source);
    }

    private static int status(FabricClientCommandSource source) {
        var settings = ModConfig.runeSettings();
        String version = FabricLoader.getInstance().getModContainer("translex")
                .map(mod -> " " + mod.getMetadata().getVersion().getFriendlyString()).orElse("");
        var other = Component.translatable("translex.runes.others." + settings.otherMode().name());
        if (settings.otherMode() == OtherRuneMode.SELECTED) {
            other.append(" (" + settings.hiddenOtherRunes().size() + ")");
            if (!settings.hiddenOtherRunes().isEmpty()) other.withStyle(style -> style.withHoverEvent(
                    new HoverEvent.ShowText(Component.literal(String.join(", ", settings.hiddenOtherRunes())))));
        }
        source.sendFeedback(Component.translatable("translex.prefix.name").append(version)
                .append(Component.translatable("translex.prefix.separator")).append(Component.translatable(
                "translex.runes.status", Component.translatable("translex.runes.mode." + settings.mode().name()), other))
                .append(link(Component.translatable("translex.runes.others.open").getString(), "others"))
                .append(link(Component.translatable("translex.runes.wardrobe").getString(), "wardrobe")));
        if (!settings.local().isEmpty()) {
            var looks = new java.util.StringJoiner(" · ");
            settings.local().forEach((key, value) -> looks.add(key + " = " + value));
            source.sendFeedback(Component.translatable("translex.runes.selected", looks.toString()));
        }
        if (!settings.items().isEmpty()) {
            var items = RuneBindings.current();
            var summary = new java.util.StringJoiner(" · ");
            items.forEach((slot, item) -> {
                String bound = settings.items().get(item.key());
                if (bound != null) summary.add(slot + " #" + item.key().substring(item.key().length() - 8) + " = " + bound);
            });
            source.sendFeedback(Component.translatable("translex.runes.item_status", settings.items().size(), summary.toString()));
        }
        if (settings.enabled()) {
            source.sendFeedback(SkyBlockRunes.active() ? Component.translatable("translex.runes.active",
                    SkyBlockRunes.wearers(), SkyBlockRunes.hiddenPackets(), SkyBlockRunes.hiddenModels())
                    : Component.translatable("translex.runes.waiting"));
            var carpet = SkyBlockRunes.carpetStatus();
            if (carpet != null) source.sendFeedback(carpet);
            var impact = SkyBlockRunes.impactStatus();
            if (impact != null) source.sendFeedback(impact);
        }
        return 1;
    }

}
