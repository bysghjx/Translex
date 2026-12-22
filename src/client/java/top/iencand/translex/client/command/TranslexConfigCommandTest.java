package top.iencand.translex.client.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.config.LocalSecretStore;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.rune.RuneCommands;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline command-path checks for config commits and deferred reload behavior. */
public final class TranslexConfigCommandTest {
    private TranslexConfigCommandTest() { }

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("translex-command-config-");
        Path configPath = directory.resolve("config.toml");
        installConfig(configPath);
        try {
            TranslexCommand command = new TranslexCommand(null, null);
            AtomicInteger reloads = new AtomicInteger();
            ModConfig.addListener(config -> reloads.incrementAndGet());
            verifyDeferredCommands(command);
            verifyProtocolAliasAndImmediateReload(command, reloads);
            verifyRuneCommands();
            verifyInvalidAndWriteFailures(command, configPath);
            AtomicInteger clears = new AtomicInteger();
            TranslexCommand.finishReset(false, clears::incrementAndGet);
            equal(0, clears.get(), "cancel leaves local data intact");
            TranslexCommand.finishReset(true, clears::incrementAndGet);
            equal(1, clears.get(), "confirmation clears once");
            System.out.println("TranslexConfigCommandTest passed");
        } finally {
            resetActivityState();
            deleteTree(directory);
        }
    }

    private static void verifyDeferredCommands(TranslexCommand command) throws Exception {
        ModConfig runtimeBefore = ModConfig.get();
        String runtimeMode = runtimeBefore.outputMode;
        String runtimeProtocol = runtimeBefore.styleProtocol;
        boolean runtimeDebug = runtimeBefore.debug;
        ModConfig.beginTranslationActivity();
        try {
            Feedback mode = invoke(command, "executeMode", "temporary");
            equal(1, mode.result, "valid mode command succeeds while reload is deferred");
            check(mode.errors.isEmpty(), "valid mode command has no error feedback");
            check(!mode.messages.isEmpty(), "mode command confirms saved state");

            Feedback protocol = invoke(command, "executeProtocol", "TSP-FULL");
            equal(1, protocol.result, "protocol alias command succeeds while reload is deferred");
            check(protocol.errors.isEmpty(), "valid protocol alias has no error feedback");

            Feedback debugOn = invoke(command, "executeDebug", null);
            equal(1, debugOn.result, "first debug toggle succeeds");
            Feedback debugOff = invoke(command, "executeDebug", null);
            equal(1, debugOff.result, "second debug toggle succeeds");
            check(debugOn.errors.isEmpty() && debugOff.errors.isEmpty(), "debug toggles report no errors");

            equal(runtimeMode, ModConfig.get().outputMode, "mode remains unchanged in active runtime");
            equal(runtimeProtocol, ModConfig.get().styleProtocol, "protocol remains unchanged in active runtime");
            equal(runtimeDebug, ModConfig.get().debug, "debug remains unchanged in active runtime");
            ModConfig pending = ModConfig.getForConfigurationEditor();
            equal("temporary", pending.outputMode, "pending editor state retains mode command");
            equal("TSP", pending.styleProtocol, "pending editor state canonicalizes TSP alias");
            equal(runtimeDebug, pending.debug, "two debug toggles preserve the original debug state");
        } finally {
            ModConfig.endTranslationActivity();
        }
        equal("temporary", ModConfig.get().outputMode, "deferred mode applies at activity completion");
        equal("TSP", ModConfig.get().styleProtocol, "deferred protocol applies at activity completion");
        equal(runtimeDebug, ModConfig.get().debug, "two deferred debug toggles cancel each other");
    }

    private static void verifyProtocolAliasAndImmediateReload(TranslexCommand command,
                                                               AtomicInteger reloads) throws Exception {
        int before = reloads.get();
        Feedback protocol = invoke(command, "executeProtocol", "sN");
        equal(1, protocol.result, "sN protocol command succeeds");
        equal("sN", ModConfig.get().styleProtocol, "sN alias round trips in persisted config");
        equal(before + 1, reloads.get(), "immediate protocol commit notifies reload listeners once");

        before = reloads.get();
        Feedback mode = invoke(command, "executeMode", "permanent");
        equal(1, mode.result, "immediate mode command succeeds");
        equal("permanent", ModConfig.get().outputMode, "immediate mode command applies runtime config");
        equal(before + 1, reloads.get(), "immediate mode commit notifies reload listeners once");
    }

    private static void verifyInvalidAndWriteFailures(TranslexCommand command, Path configPath) throws Exception {
        String originalToml = Files.readString(configPath);
        ModConfig runtime = ModConfig.get();
        String originalProtocol = runtime.styleProtocol;

        Feedback invalidProtocol = invoke(command, "executeProtocol", "not-a-protocol");
        equal(0, invalidProtocol.result, "invalid protocol command fails");
        check(!invalidProtocol.errors.isEmpty(), "invalid protocol emits error feedback");
        check(invalidProtocol.messages.isEmpty(), "invalid protocol emits no success feedback");
        equal(originalProtocol, ModConfig.get().styleProtocol, "invalid protocol leaves runtime config unchanged");
        equal(originalToml, Files.readString(configPath), "invalid protocol leaves disk config unchanged");

        Path blockedTarget = Files.createTempDirectory(configPath.getParent(), "blocked-config-target-");
        Files.writeString(blockedTarget.resolve("keep.txt"), "keep");
        Field configFile = field(ModConfig.class, "configFile");
        configFile.set(null, blockedTarget.toFile());
        Feedback failedSave;
        try {
            failedSave = invoke(command, "executeMode", "chat");
        } finally {
            configFile.set(null, configPath.toFile());
        }
        equal(0, failedSave.result, "config write failure returns command failure");
        check(!failedSave.errors.isEmpty(), "config write failure emits error feedback");
        check(failedSave.messages.isEmpty(), "config write failure emits no success feedback");
        equal("permanent", ModConfig.get().outputMode, "config write failure does not change runtime mode");
        equal(originalToml, Files.readString(configPath), "config write failure leaves disk config unchanged");
    }

    private static void verifyRuneCommands() throws Exception {
        var commands = new CommandDispatcher<FabricClientCommandSource>();
        commands.register(RuneCommands.tree());
        var feedback = new Feedback();
        var source = source(feedback);
        equal(1, commands.execute("runes debug status", source), "explicit status without a world");
        check(!feedback.messages.isEmpty() && feedback.errors.isEmpty(), "status remains a chat-only command");
        var runesNode = commands.getRoot().getChild("runes");
        check(runesNode.getCommand() != null
                && runesNode.getChild("filter").getChild("config").getCommand() != null,
                "wardrobe shortcut and grouped settings command both registered");
        equal(java.util.Set.of("help", "record", "filter", "look", "debug"),
                runesNode.getChildren().stream().map(c -> c.getName()).collect(java.util.stream.Collectors.toSet()),
                "runes root exposes exactly five clean groups");
        equal(1, commands.execute("runes help", source), "grouped rune help executes");
        equal(1, commands.execute("runes filter others all", source), "hide other players");
        check(!ModConfig.runeSettings().own() && ModConfig.runeSettings().others(), "others only");
        equal(1, commands.execute("runes filter others only crowned, hot,magical HEARTS fading_blue fiery_burst", source),
                "select multiple categories, with aliases and mixed case");
        check(ModConfig.reload(), "reopen other player filter TOML");
        var selected = ModConfig.runeSettings();
        equal(ModConfig.OtherRuneMode.SELECTED, selected.otherMode(), "other filter mode");
        equal(java.util.Set.of("CROWNED", "HOT", "MAGIC", "HEARTS", "AXE_FADING_BLUE", "FIERY_BURST"),
                selected.hiddenOtherRunes(), "six selections without affecting local layers");
        check(!selected.hidesOther("SNOWRIDER") && selected.hidesOther("HEARTS"), "no special case for snow");
        equal(0, commands.execute("runes filter others only snowrider,invalid_rune", source), "reject unknown name atomically");
        equal(0, commands.execute("runes filter others add SNOW,", source), "reject empty token");
        equal(selected, ModConfig.runeSettings(), "bad lists do not change filters");
        feedback.errors.clear();
        commands.execute("runes filter others add snow_rider,snowrider", source);
        commands.execute("runes filter others remove hot", source);
        check(ModConfig.runeSettings().hidesOther("SNOWRIDER") && !ModConfig.runeSettings().hidesOther("HOT")
                && ModConfig.runeSettings().hiddenOtherRunes().size() == 6, "normalize, deduplicate and remove");
        var suggestions = commands.getCompletionSuggestions(commands.parse("runes filter others add crowned,snow", source)).get();
        check(suggestions.getList().stream().anyMatch(s -> s.apply("runes filter others add crowned,snow")
                .equals("runes filter others add crowned,snowrider")), "complete a later ID without losing previous selections");
        commands.execute("runes filter others show", source);
        check(!ModConfig.runeSettings().hidesOther("MAGIC") && ModConfig.runeSettings().hiddenOtherRunes().size() == 6,
                "temporarily show everything without forgetting the list");
        commands.execute("runes filter others all", source);
        check(ModConfig.runeSettings().hidesOther("HOT"), "filter others all hides every rune");
        commands.execute("runes filter others selected", source);
        check(!ModConfig.runeSettings().hidesOther("HOT") && ModConfig.runeSettings().hidesOther("MAGIC"), "restore the list");
        commands.execute("runes filter others clear", source);
        check(!ModConfig.runeSettings().filtering() && ModConfig.runeSettings().hiddenOtherRunes().isEmpty(),
                "empty never means all");
        commands.execute("runes filter others all", source);
        commands.execute("runes filter self bound", source);
        check(ModConfig.reload() && ModConfig.runeSettings().mode() == ModConfig.OwnRuneMode.BOUND
                && ModConfig.runeSettings().others(), "selective mode survives reload and preserves other filter");
        commands.execute("runes filter self all", source);
        commands.execute("runes filter others show", source);
        check(ModConfig.runeSettings().own() && !ModConfig.runeSettings().others(), "self only");
        equal(0, commands.execute("runes look set chest snowrider", source), "no silent slot edit without a UUID");
        check(!feedback.errors.isEmpty() && ModConfig.runeSettings().local().isEmpty(), "missing item feedback");
        feedback.errors.clear();
        commands.execute("runes look default chest snowrider", source);
        commands.execute("runes look default helmet crowned", source);
        check(ModConfig.reload(), "reopen local rune TOML");
        equal(java.util.Map.of("chest", "snowrider", "helmet", "crowned"), ModConfig.runeSettings().local(),
                "independent local looks survive commands and reload");
        commands.execute("runes look default chest off", source);
        equal(java.util.Map.of("helmet", "crowned"), ModConfig.runeSettings().local(), "disable only one slot");
        commands.execute("runes filter hide", source);
        check(ModConfig.runeSettings().own() && ModConfig.runeSettings().others(), "hide both");
        commands.execute("runes filter show", source);
        check(ModConfig.runeSettings().mode() == ModConfig.OwnRuneMode.ORIGINAL, "show restores own originals");
        check(ModConfig.runeSettings().enabled(), "server effects and local cosmetics are independent");
        commands.execute("runes look off", source);
        check(!ModConfig.runeSettings().enabled() && feedback.errors.isEmpty(), "return to all off");
    }

    private static FabricClientCommandSource source(Feedback feedback) {
        return (FabricClientCommandSource) Proxy.newProxyInstance(
                FabricClientCommandSource.class.getClassLoader(),
                new Class<?>[]{FabricClientCommandSource.class},
                (proxy, method, args) -> {
                    if ("sendFeedback".equals(method.getName())) {
                        feedback.messages.add(firstMessage(args));
                        return null;
                    }
                    if ("sendError".equals(method.getName())) {
                        feedback.errors.add(firstMessage(args));
                        return null;
                    }
                    if (method.getReturnType() == boolean.class) return false;
                    if (method.getReturnType() == int.class) return 0;
                    if (method.getReturnType() == long.class) return 0L;
                    if (method.getReturnType() == double.class) return 0.0;
                    return null;
                });

    }

    private static Feedback invoke(TranslexCommand command, String handlerName, String value) throws Exception {
        Feedback feedback = new Feedback();
        var source = source(feedback);
        Method handler = TranslexCommand.class.getDeclaredMethod(handlerName, CommandContext.class);
        handler.setAccessible(true);
        CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
        LiteralArgumentBuilder<FabricClientCommandSource> root = LiteralArgumentBuilder.literal("test");
        RequiredArgumentBuilder<FabricClientCommandSource, String> argument =
                RequiredArgumentBuilder.argument("mode", StringArgumentType.word());
        argument.executes(context -> invokeHandler(handler, command, context));
        root.then(argument);
        dispatcher.register(root);
        String input = value == null ? "test" : "test " + value;
        if (value == null) {
            CommandContext<FabricClientCommandSource> context = new CommandContext<>(
                    source, input, java.util.Map.of(), null, dispatcher.getRoot(), List.of(),
                    com.mojang.brigadier.context.StringRange.at(0), null, null, false);
            feedback.result = invokeHandler(handler, command, context);
        } else {
            feedback.result = dispatcher.execute(input, source);
        }
        return feedback;
    }

    private static int invokeHandler(Method handler, TranslexCommand command,
                                     CommandContext<FabricClientCommandSource> context) {
        try {
            return (int) handler.invoke(command, context);
        } catch (java.lang.reflect.InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error fatal) throw fatal;
            throw new IllegalStateException("Command handler failed", cause);
        } catch (IllegalAccessException error) {
            throw new IllegalStateException("Command handler is inaccessible", error);
        }
    }

    private static String firstMessage(Object[] arguments) {
        if (arguments != null && arguments.length > 0 && arguments[0] instanceof Component component) {
            return component.getString();
        }
        return "";
    }

    private static void installConfig(Path configPath) throws Exception {
        setStatic(ModConfig.class, "configFile", configPath.toFile());
        setStatic(ModConfig.class, "secretStore", new LocalSecretStore(configPath.getParent()));
        setStatic(ModConfig.class, "instance", null);
        setStatic(ModConfig.class, "reloadPending", false);
        setStatic(ModConfig.class, "pendingConfigDraft", null);
        setStatic(ModConfig.class, "activeTranslationActivities", 0);
        ModConfig.get();
    }

    private static void resetActivityState() throws Exception {
        setStatic(ModConfig.class, "reloadPending", false);
        setStatic(ModConfig.class, "pendingConfigDraft", null);
        setStatic(ModConfig.class, "activeTranslationActivities", 0);
    }

    private static void setStatic(Class<?> owner, String name, Object value) throws Exception {
        field(owner, name).set(null, value);
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void deleteTree(Path root) throws IOException {
        if (Files.notExists(root)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }

    private static final class Feedback {
        private int result;
        private final List<String> messages = new ArrayList<>();
        private final List<String> errors = new ArrayList<>();
    }
}
