package top.iencand.translex.client.translate.cache;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.util.TooltipKeyUtil;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TranslexTooltipContext;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.model.ItemPresetLibrary;
import top.iencand.translex.client.translate.model.TranslationFormatRegistry;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Tooltip display-session and permanent preset context regressions. */
public final class TooltipDisplayContextTest {
    private static final Gson GSON = new Gson();

    public static void main(String[] args) throws Exception {
        Field instance = ModConfig.class.getDeclaredField("instance");
        instance.setAccessible(true);
        Object previous = instance.get(null);
        try {
            ModConfig config = newConfig();
            instance.set(null, config);
            testContextMatchesRequest(config);
            testContextChangesInvalidate(config);
            testIrrelevantChangesKeepSession(config);
            testClearAndSwitchBackInvalidate(config);
            testPartialDynamicResults(config);
            testManualTooltipIdentity(config);
            testPresetContextsAndReset();
            testPresetFileRoundTrip();
            testDamagedPresetRows();
            System.out.println("TooltipDisplayContextTest passed (context, sessions, presets, persistence)");
        } finally {
            TemporaryTooltipCache.clear();
            instance.set(null, previous);
        }
    }

    private static ModConfig newConfig() throws Exception {
        Constructor<ModConfig> constructor = ModConfig.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        ModConfig config = constructor.newInstance();
        config.outputMode = "temporary";
        config.targetLanguage = "Simplified Chinese (简体中文)";
        config.styleProtocol = "HYBRID";
        config.tspChecksum = true;
        config.userItemPrompt = "item prompt";
        return config;
    }

    private static TooltipTranslationContext context(ModConfig config) {
        return TooltipTranslationContext.fromConfig(config);
    }

    private static TemporaryTooltipCache.Session session(ModConfig config) {
        TemporaryTooltipCache.applyConfig(config);
        return TemporaryTooltipCache.capture(context(config), config.outputMode);
    }

    private static void testContextMatchesRequest(ModConfig config) {
        for (String protocol : List.of("SN", "TSP", "HYBRID")) {
            config.styleProtocol = protocol;
            String canonical = TranslationFormatRegistry.resolveId(protocol);
            String itemPrompt = TranslationFormatRegistry.usesTspSyntax(canonical)
                    ? TranslationPrompts.itemSystemPromptTsp(config.targetLanguage, config.properNounMode)
                    : TranslationPrompts.itemSystemPrompt(config.targetLanguage, config.properNounMode);
            TranslationRequestContext dispatcherSnapshot = TranslationRequestContext.fromConfig(
                    config, itemPrompt, config.userItemPrompt);
            equal(context(config), TooltipTranslationContext.fromRequest(dispatcherSnapshot),
                    "display context matches dispatcher's item prompt for " + protocol);
        }
    }

    private static void testContextChangesInvalidate(ModConfig config) {
        assertInvalidated(config, c -> c.targetLanguage = "Japanese", "target language");
        assertInvalidated(config, c -> c.styleProtocol = "SN", "protocol");
        assertInvalidated(config, c -> c.tspChecksum = !c.tspChecksum, "checksum");
        assertInvalidated(config, c -> c.userItemPrompt = "changed item prompt", "item prompt");
        assertInvalidated(config, c -> c.outputMode = "permanent", "output mode");
    }

    private static void assertInvalidated(ModConfig config, ConfigChange change, String label) {
        resetConfig(config);
        TemporaryTooltipCache.clear();
        TemporaryTooltipCache.Session session = session(config);
        TemporaryTooltipCache.putByKey("before-" + label, List.of("cached"), session, false);
        equal(List.of("cached"), TemporaryTooltipCache.peekByKey("before-" + label, false), "seed " + label);

        change.apply(config);
        TemporaryTooltipCache.applyConfig(config);
        equal(null, TemporaryTooltipCache.peekByKey("before-" + label, false), label + " clears old entries");
        TemporaryTooltipCache.putByKey("late-" + label, List.of("late"), session, false);
        equal(null, TemporaryTooltipCache.peekByKey("late-" + label, false), label + " rejects old session");
    }

    private static void testIrrelevantChangesKeepSession(ModConfig config) {
        resetConfig(config);
        TemporaryTooltipCache.clear();
        TemporaryTooltipCache.Session session = session(config);
        TemporaryTooltipCache.putByKey("kept", List.of("first"), session, false);
        config.periodicSaveInterval++;
        config.debug = !config.debug;
        config.apiKey = "rotated-key";
        TemporaryTooltipCache.applyConfig(config);
        equal(List.of("first"), TemporaryTooltipCache.peekByKey("kept", false),
                "interval, debug, and API key do not clear temporary cache");
        TemporaryTooltipCache.putByKey("still-accepted", List.of("second"), session, false);
        equal(List.of("second"), TemporaryTooltipCache.peekByKey("still-accepted", false),
                "irrelevant changes keep captured session valid");
    }

    private static void testClearAndSwitchBackInvalidate(ModConfig config) {
        resetConfig(config);
        TemporaryTooltipCache.clear();
        TemporaryTooltipCache.Session explicitlyCleared = session(config);
        TemporaryTooltipCache.putByKey("clear-seed", List.of("value"), explicitlyCleared, false);
        TemporaryTooltipCache.clear();
        TemporaryTooltipCache.putByKey("clear-late", List.of("stale"), explicitlyCleared, false);
        equal(null, TemporaryTooltipCache.peekByKey("clear-late", false), "clear rejects an old session");

        TemporaryTooltipCache.Session beforeSwitch = session(config);
        TemporaryTooltipCache.putByKey("switch-seed", List.of("value"), beforeSwitch, false);
        config.targetLanguage = "Japanese";
        TemporaryTooltipCache.applyConfig(config);
        config.targetLanguage = "Simplified Chinese (简体中文)";
        TemporaryTooltipCache.applyConfig(config);
        TemporaryTooltipCache.putByKey("switch-late", List.of("stale"), beforeSwitch, false);
        equal(null, TemporaryTooltipCache.peekByKey("switch-late", false),
                "switching back does not revive a cleared session");
    }

    private static void testPartialDynamicResults(ModConfig config) {
        resetConfig(config);
        TemporaryTooltipCache.clear();
        var session = session(config);
        TemporaryTooltipCache.putByKey("dynamic", List.of("", "completed", ""), session, true);
        TemporaryTooltipCache.putByKey("dynamic", List.of("title", "", ""), session, true);
        equal(List.of("title", "completed", ""), TemporaryTooltipCache.peekByKey("dynamic", true),
                "partial persistence lookup preserves previously completed lines");
        config.targetLanguage = "Japanese";
        TemporaryTooltipCache.putByKey("dynamic", List.of("", "", "late"), session, true);
        equal(null, TemporaryTooltipCache.peekByKey("dynamic", true), "dynamic late callback cannot cross config change");
    }

    private static void testManualTooltipIdentity(ModConfig config) throws Exception {
        resetConfig(config);
        config.outputMode = "temporary";
        String id = "minecraft:paper";
        var session = session(config);
        for (boolean commonLore : List.of(false, true)) {
            var a = new java.util.ArrayList<Component>();
            var b = new java.util.ArrayList<Component>();
            a.add(Component.literal("Accept"));
            b.add(Component.literal("Cancel"));
            if (commonLore) {
                a.add(Component.literal("Click here"));
                b.add(Component.literal("Click here"));
            }
            String accept = TooltipKeyUtil.displayKey(id, a);
            String cancel = TooltipKeyUtil.displayKey(id, b);
            check(!accept.equals(cancel), "different names have different full keys");
            equal(id + "#" + TooltipKeyUtil.loreHash(a), TooltipKeyUtil.legacyKey(accept), "v1 lookup");
            equal(TooltipKeyUtil.legacyKey(accept), TooltipKeyUtil.legacyKey(cancel), "old key collision");
            TemporaryTooltipCache.putByKey(accept, List.of("accepted"), session, false);
            equal(null, TemporaryTooltipCache.completed(cancel), "never reuse a different menu command");
            equal(List.of("accepted"), TemporaryTooltipCache.completed(accept), "manual item restored on return");
            TemporaryTooltipCache.putPartial(accept, List.of("bad refresh"), session);
            equal(null, TemporaryTooltipCache.partial(accept), "partial refresh keeps complete translation");
        }
        TemporaryTooltipCache.putPartial("partial", java.util.Arrays.asList("A", null, "C"), session);
        equal(java.util.Arrays.asList("A", null, "C"), TemporaryTooltipCache.partial("partial"), "show two good lines");
        equal(null, TemporaryTooltipCache.completed("partial"), "partial entry never blocks a retry");
        TemporaryTooltipCache.putByKey("partial", List.of("A","B","C"), session, false);
        equal(null, TemporaryTooltipCache.partial("partial"), "success removes stale partial");
        TemporaryTooltipCache.clear();
        TemporaryTooltipCache.putPartial("partial", List.of("late"), session);
        equal(null, TemporaryTooltipCache.partial("partial"), "old screen cannot repopulate partial cache");

        var dir = Files.createTempDirectory("translex-display-v2");
        var library = new ItemPresetLibrary();
        var singleton = ItemPresetLibrary.class.getDeclaredField("INSTANCE");
        singleton.setAccessible(true);
        Object old = singleton.get(null);
        try {
            singleton.set(null, library);
            setFile(library, dir.resolve("library.json").toFile());
            var source = List.<Component>of(Component.literal("Cancel"), Component.literal("Click here"));
            var key = TooltipKeyUtil.displayKey(id, source);
            var wrongTitle = new TranslationCacheEntry("SN", "<s0>接受</s0>", null).toJson();
            var description = new TranslationCacheEntry("SN", "<s0>点击这里</s0>", null).toJson();
            library.putTooltip(TooltipKeyUtil.legacyKey(key), List.of(wrongTitle, description));
            equal(null, TranslexTooltipContext.exactPreset(key), "no legacy substitution for title");
            List<String> safe = TranslexTooltipContext.legacyDescription(key, 2);
            equal(null, safe.getFirst(), "unverified title excluded");
            equal("Cancel\n点击这里", TranslexTooltipContext.forChat(source, safe, true).getString(),
                    "restore old description only, without raw JSON");
            equal("Cancel\nClick here", TranslexTooltipContext.forChat(source,
                    java.util.Arrays.asList(null, "<s9>错行</s9>"), true).getString(),
                    "unknown legacy tags stay rejected");
            equal("Cancel\nClick here", TranslexTooltipContext.forChat(source, List.of(wrongTitle, description), true).getString(),
                    "v1 compatibility does not apply to exact entries");
            library.putTooltip(key, List.of("new title","new description"), context(config));
            equal("new title", TranslexTooltipContext.exactPreset(key).getFirst(), "exact match wins");
            equal(2, library.removeByItemId(id), "reset removes both versions");
        } finally {
            singleton.set(null, old);
            library.shutdown();
            try (var paths = Files.walk(dir)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void testPresetContextsAndReset() throws Exception {
        Path directory = Files.createTempDirectory("translex-tooltip-presets-");
        ItemPresetLibrary library = new ItemPresetLibrary();
        try {
            setFile(library, directory.resolve("presets.json").toFile());
            TooltipTranslationContext chinese = new TooltipTranslationContext("zh", "HYBRID", true, "item sys", "p1");
            TooltipTranslationContext japanese = new TooltipTranslationContext("ja", "HYBRID", true, "item sys", "p1");
            TooltipTranslationContext changedProtocol = new TooltipTranslationContext("zh", "SN", true, "item sys", "p1");
            TooltipTranslationContext changedChecksum = new TooltipTranslationContext("zh", "HYBRID", false, "item sys", "p1");
            TooltipTranslationContext changedPrompt = new TooltipTranslationContext("zh", "HYBRID", true, "item sys", "p2");

            library.putTooltip("mod:item#lore", List.of("中文"), chinese);
            library.putTooltip("mod:item#lore", List.of("日本語"), japanese);
            library.putTooltip("mod:item#lore", List.of("旧协议"), changedProtocol);
            library.putTooltip("mod:item#lore", List.of("无校验"), changedChecksum);
            library.putTooltip("mod:item#lore", List.of("新提示词"), changedPrompt);
            equal(List.of("中文"), library.getTooltip("mod:item#lore", chinese), "Chinese preset is scoped");
            equal(List.of("日本語"), library.getTooltip("mod:item#lore", japanese), "language variants isolated");
            equal(List.of("旧协议"), library.getTooltip("mod:item#lore", changedProtocol), "protocol variants isolated");
            equal(List.of("无校验"), library.getTooltip("mod:item#lore", changedChecksum), "checksum variants isolated");
            equal(List.of("新提示词"), library.getTooltip("mod:item#lore", changedPrompt), "prompt variants isolated");

            library.putTooltip("mod:item#legacy", List.of("global override"));
            TooltipTranslationContext noScopedValue = new TooltipTranslationContext("fr", "HYBRID", true, "item sys", "p1");
            equal(null, library.getTooltip("mod:item#legacy", noScopedValue),
                    "contextless Chinese preset cannot override another language");
            equal(List.of("global override"), library.getTooltip("mod:item#legacy", chinese),
                    "contextless legacy preset is preserved for Simplified Chinese");

            library.putTooltip("other:item#lore", List.of("other item"), chinese);
            long oldGeneration = library.resetAt("mod:item");
            int removed = library.removeByItemId("mod:item");
            check(!library.publishIfCurrent("mod:item", oldGeneration,
                    () -> library.putTooltip("mod:item#lore", List.of("stale"), chinese)),
                    "pre-reset callback cannot republish a deleted preset");
            check(library.publishIfCurrent("other:item", oldGeneration, () -> { }),
                    "one item reset does not cancel unrelated work");
            check(removed == 6, "reset removes global key and all contextual variants; removed=" + removed);
            equal(null, library.getTooltip("mod:item#lore", chinese), "reset removes contextual entries");
            equal(List.of("other item"), library.getTooltip("other:item#lore", chinese), "reset preserves other items");
        } finally {
            library.shutdown();
            deleteTree(directory);
        }
    }

    private static void testDamagedPresetRows() throws Exception {
        Path directory = Files.createTempDirectory("translex-tooltip-damaged-");
        Path file = directory.resolve("item_cache.json");
        String damaged = """
                {"good":["完好"],"bad":[null],"broken":{},"wrong":[true],"more":["保留"]}
                """;
        try {
            Files.writeString(file, damaged);
            var library = new ItemPresetLibrary();
            try {
                setFile(library, file.toFile());
                library.load();
                equal(List.of("完好"), library.getTooltip("good"), "read valid rows before damaged rows");
                equal(List.of("保留"), library.getTooltip("more"), "read valid rows after damaged rows");
                for (String key : List.of("bad", "broken", "wrong")) {
                    check(library.getTooltip(key) == null, "malformed row is never rendered");
                }
                for (int i = 0; i < 50; i++) library.putTooltip("new", List.of("value " + i));
            } finally { library.shutdown(); }
            try (var files = Files.list(directory)) {
                List<Path> backups = files.filter(path -> path.toString().endsWith(".bak")).toList();
                equal(1, backups.size(), "first replacement preserves exactly one backup");
                equal(damaged, Files.readString(backups.getFirst()), "backup is unmodified");
            }
            String saved = Files.readString(file);
            check(saved.contains("value 49") && saved.contains("完好") && saved.contains("保留"),
                    "latest queued change and readable entries persisted");
        } finally { deleteTree(directory); }
    }

    private static void testPresetFileRoundTrip() throws Exception {
        Path directory = Files.createTempDirectory("translex-tooltip-preset-roundtrip-");
        Path file = directory.resolve("item_cache.json");
        ItemPresetLibrary writer = new ItemPresetLibrary();
        try {
            setFile(writer, file.toFile());
            TooltipTranslationContext context = new TooltipTranslationContext("zh", "HYBRID", true, "sys", "user");
            writer.putTooltip("mod:reset#one", List.of("old"), context);
            writer.clear();
            writer.putTooltip("mod:reset#two", List.of("new"), context);
            equal(1, writer.removeByItemId("mod:reset"), "remove contextual preset");
            writer.putTooltip("mod:item#lore", List.of("第一行", "第二行"), context);
            writer.putTooltip("mod:item#legacy", List.of("legacy"));
        } finally {
            writer.shutdown();
        }

        try {
            check(Files.isRegularFile(file), "preset JSON was written to the temporary file");
            var type = new TypeToken<ConcurrentHashMap<String, List<String>>>() {}.getType();
            Map<String, List<String>> saved = GSON.fromJson(Files.readString(file), type);
            ItemPresetLibrary reader = new ItemPresetLibrary();
            try {
                setFile(reader, file.toFile());
                reader.load();
                check(reader.resetAt("mod:item") > 0L, "global reset survives restart");
                check(reader.resetAt("mod:reset") > reader.resetAt("mod:item"), "item reset survives restart");
                check(reader.getTooltip("mod:reset#two") == null, "reset did not resurrect a saved preset");
                check(saved.containsKey("mod:item#legacy"), "legacy map is still readable");
                TooltipTranslationContext context = new TooltipTranslationContext("zh", "HYBRID", true, "sys", "user");
                equal(List.of("第一行", "第二行"), reader.getTooltip("mod:item#lore", context),
                        "contextual preset round-trips through disk");
                equal(List.of("legacy"), reader.getTooltip("mod:item#legacy", context),
                        "legacy global preset round-trips through disk");
            } finally {
                reader.shutdown();
            }
        } finally {
            deleteTree(directory);
        }
    }

    @SuppressWarnings("unchecked")
    private static ConcurrentHashMap<String, List<String>> items(ItemPresetLibrary library) throws Exception {
        Field field = ItemPresetLibrary.class.getDeclaredField("items");
        field.setAccessible(true);
        return (ConcurrentHashMap<String, List<String>>) field.get(library);
    }

    private static void setFile(ItemPresetLibrary library, File file) throws Exception {
        Field field = ItemPresetLibrary.class.getDeclaredField("file");
        field.setAccessible(true);
        field.set(library, file);
    }

    private static void deleteTree(Path directory) throws Exception {
        if (!Files.exists(directory)) return;
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }

    private static void resetConfig(ModConfig config) {
        config.targetLanguage = "Simplified Chinese (简体中文)";
        config.styleProtocol = "HYBRID";
        config.tspChecksum = true;
        config.userItemPrompt = "item prompt";
        config.outputMode = "temporary";
        config.periodicSaveInterval = 24000;
        config.debug = false;
        config.apiKey = "YOUR_API_KEY_HERE";
    }

    @FunctionalInterface
    private interface ConfigChange {
        void apply(ModConfig config);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
