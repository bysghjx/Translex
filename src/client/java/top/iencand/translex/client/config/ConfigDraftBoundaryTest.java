package top.iencand.translex.client.config;

import com.sun.net.httpserver.HttpExchange;
import com.google.gson.JsonObject;
import top.iencand.translex.client.shaft.ShaftConfig;
import top.iencand.translex.client.shaft.ShaftConfig.Feature;
import top.iencand.translex.client.rune.RunePart;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpPrincipal;
import net.minecraft.ChatFormatting;
import top.iencand.translex.client.screen.ConfigScreenController;
import top.iencand.translex.client.web.WebServer;

/** Offline checks for isolated config drafts and the GUI/Web commit boundary. */
public final class ConfigDraftBoundaryTest {
    private ConfigDraftBoundaryTest() { }

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("translex-config-draft-");
        Path file = directory.resolve("config.toml");
        installTestState(file);
        try {
            verifyShaftSettings(file);
            verifyRuneSettings(file);
            ModConfig original = ModConfig.get();
            ModConfig.Preset originalPreset = original.presets.getFirst();
            ModConfig.Draft isolated = ModConfig.createDraft();
            isolated.config().presets.getFirst().name = "changed only in draft";
            isolated.config().enabledCloudPresetIds.add("test-package");
            check(!originalPreset.name.equals("changed only in draft"), "draft preset is deeply copied");
            check(original.enabledCloudPresetIds.isEmpty(), "draft string list is copied");

            String originalToml = Files.readString(file);
            isolated.config().cacheMaxEntries = 0;
            ModConfig.DraftCommit invalid = ModConfig.commitDraft(isolated);
            check(!invalid.saved(), "invalid draft is rejected");
            check(ModConfig.get() == original, "invalid draft preserves the live config object");
            equal(originalToml, Files.readString(file), "invalid draft leaves disk unchanged");

            verifyWriteFailure(file);
            verifySecretHandling();
            verifyProtocolAliases();
            verifyLegacyCompactColor();
            verifyGuiAndWebUseCommitBoundary();
            verifySecretMappingAndWebFailures(file);
            verifyConcurrentEditors(file);
            verifyDeferredReloadAndRepeatedDrafts();
            verifyOutputModeSetterDoesNotMutateReceiver();
            verifyChatCopyPreferences(file);
            verifyFileRecoveryAndPresetCopy(file);
            System.out.println("ConfigDraftBoundaryTest passed");
        } finally {
            resetActivities();
            deleteTree(directory);
        }
    }

    private static void verifyChatCopyPreferences(Path file) throws Exception {
        var defaults = new ModConfig.ChatCopySettings("right", true, true, false);
        equal(defaults, ModConfig.chatCopySettings(), "copy default keeps counters, omits buttons");
        var gui = new ConfigScreenController();
        var web = new WebServer();
        setStatic(WebServer.class, "securityToken", "config-draft-test-token");
        try {
            gui.setChatCopyTrigger("ctrl_right");
            gui.setChatCopyKeepName(false);
            gui.setChatCopyKeepCount(false);
            gui.setChatCopyKeepButton(true);
            check(gui.save().success() && ModConfig.reload(), "GUI copy preferences reload from TOML");
            var changed = new ModConfig.ChatCopySettings("ctrl_right",false,false,true);
            equal(changed,ModConfig.chatCopySettings(),"exact GUI options");
            var snapshot = webConfig(web);
            check(!snapshot.get("chatCopyKeepName").getAsBoolean() && !snapshot.get("chatCopyKeepCount").getAsBoolean()
                    && snapshot.get("chatCopyKeepButton").getAsBoolean(), "Web reads all copy toggles");
            equal("ctrl_right",snapshot.get("chatCopyTrigger").getAsString(),"Web sees Ctrl shortcut");
            String before = Files.readString(file);
            equal(400,webEdit(web, webVersions(web),"chatCopyTrigger","click"),"invalid gesture rejected");
            equal(400,webEdit(web, webVersions(web),"chatCopyKeepCount","false"),"booleans must be typed");
            equal(before,Files.readString(file),"bad preferences preserve file");
            var draft = new JsonObject();
            draft.add("versions",webVersions(web));
            draft.addProperty("chatCopyTrigger","off");
            draft.addProperty("chatCopyKeepName",true);
            draft.addProperty("chatCopyKeepCount",true);
            draft.addProperty("chatCopyKeepButton",false);
            var save = WebServer.class.getDeclaredMethod("handleSaveConfig", HttpExchange.class);
            save.setAccessible(true);
            var ex = new FakeExchange("POST","/api/config/save?token=config-draft-test-token",draft.toString());
            ModConfig.beginTranslationActivity();
            try {
                save.invoke(web,ex);
                equal(200,ex.responseCode,"Web saves copy toggles");
                equal("off",ModConfig.chatCopySettings().trigger(),"trigger off during deferred reload");
            } finally { ModConfig.endTranslationActivity(); }
            check(ModConfig.reload(),"reload after web edit");
            gui.reload();
            check(gui.getChatCopyTrigger().equals("off") && gui.isChatCopyKeepCount()
                    && gui.isChatCopyKeepName() && !gui.isChatCopyKeepButton(),"GUI sees Web changes");
            gui.setChatCopyTrigger("right");
            check(gui.save().success(),"GUI restores shortcut");
            equal(defaults,ModConfig.chatCopySettings(),"defaults round trip");
        } finally { gui.shutdown(); }
    }

    private static void verifyFileRecoveryAndPresetCopy(Path file) throws Exception {
        ModConfig.Draft initial = ModConfig.createDraft();
        initial.config().activePreset = "";
        initial.config().apiKey = "fixture-custom-only";
        initial.config().presets.clear();
        initial.config().userChatPrompt = "first\n''' markdown \"quoted\"\nend";
        initial.config().userItemPrompt = "tab\there\r\nbackslash \\ and %";
        check(ModConfig.commitDraft(initial).saved(), "multiline prompts are representable");
        check(ModConfig.reload(), "reread verified TOML");
        equal(initial.config().userChatPrompt, ModConfig.get().userChatPrompt, "verbatim chat prompt");
        equal(initial.config().userItemPrompt, ModConfig.get().userItemPrompt, "verbatim item prompt");
        equal(0, ModConfig.get().presets.size(), "explicitly empty presets survive reload");

        WebServer web = new WebServer();
        setStatic(WebServer.class, "securityToken", "config-draft-test-token");
        Method save = WebServer.class.getDeclaredMethod("handleSaveConfig", HttpExchange.class);
        save.setAccessible(true);
        JsonObject input = new JsonObject();
        input.add("versions", webVersions(web));
        input.addProperty("activePreset", "copy");
        JsonObject preset = new JsonObject();
        preset.addProperty("name", "copy");
        preset.addProperty("provider", initial.config().provider);
        preset.addProperty("model", initial.config().modelName);
        preset.addProperty("apiUrl", initial.config().apiUrl);
        preset.addProperty("copyKeyFrom", "");
        var list = new com.google.gson.JsonArray();
        list.add(preset);
        input.add("presets", list);
        String path = "/api/config/save?token=config-draft-test-token";
        FakeExchange create = new FakeExchange("POST", path, input.toString());
        save.invoke(web, create);
        check(create.responseCode == 200 && !create.response().contains("fixture-custom-only"), "masked copy");
        check(ModConfig.reload(), "saved copy can be reopened");
        equal("fixture-custom-only", ModConfig.get().apiKey, "active key retained");
        equal(ModConfig.get().apiKey, ModConfig.get().presets.getFirst().apiKey, "key copied on server");
        input.add("versions", webVersions(web));
        preset.addProperty("apiUrl", "https://other.invalid");
        FakeExchange cross = new FakeExchange("POST", path, input.toString());
        save.invoke(web, cross);
        equal(400, cross.responseCode, "copying keys across endpoints rejected");
        equal(400, webEdit(web, webVersions(web), "apiUrl", "https://other.invalid"),
                "changing endpoint without its own key is rejected");
        var controller = new ConfigScreenController();
        try {
            controller.setApiUrl("https://other.invalid");
            check(!controller.save().success(), "GUI also requires the new endpoint's key");
        } finally {
            controller.shutdown();
        }

        String good = Files.readString(file);
        ModConfig live = ModConfig.get();
        for (String bad : java.util.List.of("modelName = \"unfinished\n", "apiKey = \"enc:v1:truncated\"\n",
                "[[presets]]\nname=\"one\"\n[[presets]]\nmaxTokens=\"invalid\"\n[[presets]]\nname=\"last\"\n")) {
            Files.writeString(file, bad);
            check(!ModConfig.reload() && ModConfig.get() == live, "failed reload retains live state");
            check(!ModConfig.commitDraft(ModConfig.createDraft()).saved(), "unreadable file protected");
            equal(bad, Files.readString(file), "failed load does not rewrite source");
        }
        Files.writeString(file, good);
        check(ModConfig.reload() && !ModConfig.hasReadError(), "successful reload unblocks editing");
        equal(good, Files.readString(file), "read does not rewrite stored keys");
    }

    private static void verifyWriteFailure(Path file) throws Exception {
        ModConfig live = ModConfig.get();
        String language = live.targetLanguage;
        ModConfig.Draft draft = ModConfig.createDraft();
        draft.config().targetLanguage = "must not apply";

        Field configFile = field("configFile");
        Path blockedTarget = Files.createTempDirectory(file.getParent(), "config-target-dir-");
        Files.writeString(blockedTarget.resolve("keep.txt"), "keep");
        configFile.set(null, blockedTarget.toFile());
        ModConfig.DraftCommit result;
        try {
            result = ModConfig.commitDraft(draft);
        } finally {
            configFile.set(null, file.toFile());
        }
        check(!result.saved() && "write".equals(result.error()), "failed disk replacement is reported");
        check(ModConfig.get() == live, "write failure preserves live config identity");
        equal(language, ModConfig.get().targetLanguage, "write failure does not apply draft values");
    }

    private static void verifySecretHandling() throws Exception {
        ModConfig live = ModConfig.get();
        live.apiKey = "draft-test-secret";
        ModConfig.Preset preset = live.presets.getFirst();
        preset.apiKey = "draft-preset-secret";
        live.activePreset = preset.name;
        check(ModConfig.saveConfig(), "secret test fixture is persisted");

        ModConfig.Draft preserve = ModConfig.createDraft();
        preserve.config().targetLanguage = "key retained";
        ModConfig.DraftCommit committed = ModConfig.commitDraft(preserve);
        check(committed.saved(), "blank API key leaves current secret unchanged");
        equal("draft-test-secret", ModConfig.get().apiKey, "active key survives an omitted edit");
        equal("draft-preset-secret", ModConfig.get().presets.getFirst().apiKey,
                "nested preset key survives an omitted edit");
        String onDisk = Files.readString(((File) field("configFile").get(null)).toPath());
        check(!onDisk.contains("draft-test-secret") && !onDisk.contains("draft-preset-secret"),
                "TOML stores encrypted API keys");

        ModConfig.Draft clear = ModConfig.createDraft();
        clear.config().apiKey = "";
        clear.config().presets.getFirst().apiKey = "";
        check(ModConfig.commitDraft(clear).saved(), "explicitly empty keys clear active and preset secrets");
        equal("", ModConfig.get().apiKey, "active key can be explicitly cleared");
        equal("", ModConfig.get().presets.getFirst().apiKey, "selected preset key can be explicitly cleared");
    }

    private static void verifyProtocolAliases() {
        ModConfig.Draft full = ModConfig.createDraft();
        full.config().styleProtocol = "TSP-FULL";
        check(ModConfig.commitDraft(full).saved(), "TSP-FULL alias is accepted");
        equal("TSP", ModConfig.get().styleProtocol, "TSP-FULL is normalized to TSP");

        ModConfig.Draft hybrid = ModConfig.createDraft();
        hybrid.config().styleProtocol = "TSP-HYBRID";
        check(ModConfig.commitDraft(hybrid).saved(), "TSP-HYBRID alias is accepted");
        equal("HYBRID", ModConfig.get().styleProtocol, "TSP-HYBRID is normalized to HYBRID");

        ModConfig.Draft sn = ModConfig.createDraft();
        sn.config().styleProtocol = "sN";
        check(ModConfig.commitDraft(sn).saved(), "sN protocol is accepted");
        equal("sN", ModConfig.get().styleProtocol, "SN remains in the Web UI's sN option form");
    }

    private static void verifyLegacyCompactColor() {
        ModConfig.Draft draft = ModConfig.createDraft();
        draft.config().compactColorCode = "Dark-Aqua";
        check(ModConfig.commitDraft(draft).saved(), "legacy color names accept case and punctuation");
        equal("Dark-Aqua", ModConfig.get().compactColorCode, "the persisted color name is preserved");
        equal(ChatFormatting.DARK_AQUA, ModConfig.get().getCompactColor(), "legacy color name resolves");

        ModConfig.Draft invalid = ModConfig.createDraft();
        invalid.config().compactColorCode = "not a color";
        check(!ModConfig.commitDraft(invalid).saved(), "unknown legacy color is rejected");
    }

    private static void verifyGuiAndWebUseCommitBoundary() throws Exception {
        ConfigScreenController controller = new ConfigScreenController();
        try {
            ModConfig live = ModConfig.get();
            String before = live.targetLanguage;
            controller.setTargetLanguage("GUI-Web shared language");
            controller.setPeriodicSaveInterval("0");
            ConfigScreenController.SaveResult guiInvalid = controller.save();
            check(!guiInvalid.success(), "GUI rejects nonpositive save interval");
            equal(before, ModConfig.get().targetLanguage, "GUI invalid input leaves live config unchanged");

            WebServer web = new WebServer();
            setStatic(WebServer.class, "securityToken", "config-draft-test-token");
            Method save = WebServer.class.getDeclaredMethod("handleSaveConfig", HttpExchange.class);
            save.setAccessible(true);
            FakeExchange invalidWeb = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                    "{\"targetLanguage\":\"Web invalid\",\"periodicSaveInterval\":1.5}");
            save.invoke(web, invalidWeb);
            equal(400, invalidWeb.responseCode, "Web rejects fractional integer fields");
            equal(before, ModConfig.get().targetLanguage, "Web invalid input leaves live config unchanged");

            controller.setPeriodicSaveInterval("1200");
            controller.setCacheMaxEntries("4321");
            controller.setBackgroundBudget("-1");
            check(!controller.save().success(), "negative background budget rejected");
            controller.setBackgroundBudget("2345");
            ConfigScreenController.SaveResult guiSaved = controller.save();
            check(guiSaved.success(), "GUI valid draft uses shared commit path");
            ModConfig guiResult = ModConfig.get();
            equal(2345, guiResult.backgroundInputTokensPerMinute, "budget saved and reloaded via GUI");

            String body = "{\"targetLanguage\":\"GUI-Web shared language\","
                    + "\"periodicSaveInterval\":1200,\"cacheMaxEntries\":4321}";
            FakeExchange webSave = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token", body);
            save.invoke(web, webSave);
            equal(200, webSave.responseCode, "Web valid draft uses shared commit path");
            equal(guiResult.targetLanguage, ModConfig.get().targetLanguage,
                    "GUI and Web normalize target language through same draft commit");
            equal(guiResult.cacheMaxEntries, ModConfig.get().cacheMaxEntries,
                    "GUI and Web commit matching numeric values");
            equal(2345, ModConfig.get().backgroundInputTokensPerMinute, "unrelated web edit keeps the budget");
            var budgetSave = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                    "{\"backgroundInputTokensPerMinute\":0}");
            save.invoke(web, budgetSave);
            equal(200, budgetSave.responseCode, "web can disable the limit");
            equal(0, ModConfig.get().backgroundInputTokensPerMinute, "disabled budget persisted");
            check(!webSave.response().contains("apiKey") && !webSave.response().contains("secret"),
                    "Web save response does not disclose key material");
        } finally {
            controller.shutdown();
        }
    }

    private static void verifySecretMappingAndWebFailures(Path file) throws Exception {
        ModConfig live = ModConfig.get();
        ModConfig.Preset first = live.presets.getFirst();
        ModConfig.Preset second = live.presets.get(1);
        first.apiKey = "secret-first-preset";
        second.apiKey = "secret-second-preset";
        live.activePreset = first.name;
        live.apiKey = first.apiKey;
        check(ModConfig.saveConfig(), "secret mapping fixture is saved");

        ConfigScreenController gui = new ConfigScreenController();
        try {
            check(gui.save().success(), "GUI blank key save succeeds");
            equal("secret-first-preset", ModConfig.get().apiKey, "GUI blank API key preserves current key");
            gui.clearApiKey();
            check(gui.save().success(), "GUI explicit clear succeeds");
            equal("", ModConfig.get().apiKey, "GUI explicit clear removes active key");
            equal("", ModConfig.get().presets.getFirst().apiKey, "GUI explicit clear removes preset key");
        } finally {
            gui.shutdown();
        }

        live = ModConfig.get();
        live.presets.getFirst().apiKey = "secret-first-preset";
        live.presets.get(1).apiKey = "secret-second-preset";
        live.activePreset = live.presets.getFirst().name;
        live.apiKey = "secret-first-preset";
        check(ModConfig.saveConfig(), "restore Web secret fixture");

        WebServer web = new WebServer();
        setStatic(WebServer.class, "securityToken", "config-draft-test-token");
        Method save = WebServer.class.getDeclaredMethod("handleSaveConfig", HttpExchange.class);
        save.setAccessible(true);
        Method get = WebServer.class.getDeclaredMethod("handleGetConfig", HttpExchange.class);
        get.setAccessible(true);

        FakeExchange blankKey = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                "{\"targetLanguage\":\"key remains\",\"apiKey\":\"\"}");
        save.invoke(web, blankKey);
        equal(200, blankKey.responseCode, "Web blank key update succeeds");
        equal("secret-first-preset", ModConfig.get().apiKey, "Web blank API key preserves current key");

        FakeExchange switchPreset = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                "{\"activePreset\":\"Anthropic (Claude)\"}");
        save.invoke(web, switchPreset);
        equal(200, switchPreset.responseCode, "Web preset selection succeeds");
        equal("secret-second-preset", ModConfig.get().apiKey, "Web preset selection uses server-side key");

        FakeExchange getConfig = new FakeExchange("GET", "/api/config?token=config-draft-test-token", "");
        get.invoke(web, getConfig);
        check(!getConfig.response().contains("secret-first-preset")
                        && !getConfig.response().contains("secret-second-preset"),
                "Web config read masks all stored keys");

        String beforeInvalidToml = Files.readString(file);
        ModConfig.Preset liveFirst = ModConfig.get().presets.getFirst();
        String livePresetName = liveFirst.name;
        FakeExchange invalidPreset = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                "{\"activePreset\":\"missing preset\"}");
        save.invoke(web, invalidPreset);
        equal(400, invalidPreset.responseCode, "Web rejects a missing active preset");
        equal(livePresetName, ModConfig.get().presets.getFirst().name,
                "invalid preset request leaves nested live presets unchanged");
        equal(beforeInvalidToml, Files.readString(file), "invalid preset request leaves disk unchanged");

        FakeExchange clearKey = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                "{\"clearApiKey\":true}");
        save.invoke(web, clearKey);
        equal(200, clearKey.responseCode, "Web explicit key clear succeeds");
        equal("", ModConfig.get().apiKey, "Web explicit clear removes active key");
        equal("", ModConfig.get().presets.get(1).apiKey, "Web explicit clear removes selected preset key");

        String beforeFailedWrite = Files.readString(file);
        String beforeFailedLanguage = ModConfig.get().targetLanguage;
        Field configFile = field("configFile");
        Path blockedTarget = Files.createTempDirectory(file.getParent(), "web-config-target-dir-");
        Files.writeString(blockedTarget.resolve("keep.txt"), "keep");
        configFile.set(null, blockedTarget.toFile());
        FakeExchange failedWrite = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                "{\"targetLanguage\":\"must not commit\"}");
        try {
            save.invoke(web, failedWrite);
        } finally {
            configFile.set(null, file.toFile());
        }
        equal(500, failedWrite.responseCode, "Web reports configuration write failure");
        equal(beforeFailedLanguage, ModConfig.get().targetLanguage, "Web write failure preserves live config");
        equal(beforeFailedWrite, Files.readString(file), "Web write failure preserves disk config");
    }

    private static void verifyShaftSettings(Path file) throws Exception {
        WebServer web = new WebServer();
        setStatic(WebServer.class, "securityToken", "config-draft-test-token");
        var original = ModConfig.get();
        JsonObject schema = webConfig(web).getAsJsonObject("shaftSchema");
        equal(5, schema.getAsJsonArray("groups").size(), "all ShaftComm sections available");
        for (String language : java.util.List.of("zh", "en")) {
            var bundle = schema.getAsJsonObject(language);
            for (var feature : Feature.values()) {
                check(bundle.has("field." + feature) && bundle.has("help." + feature),
                        "missing " + language + " instructions for " + feature);
            }
            for (var field : top.iencand.translex.client.shaft.ShaftField.ALL) {
                check(bundle.has("field." + field.id()) && bundle.has("help." + field.id()),
                        "missing " + language + " label for " + field.id());
            }
        }
        check(!original.shaft.enabled && original.shaft.features.isEmpty(), "ShaftComm starts fully off");
        check(original.enableNpcTranslation && original.enableEntityTranslation && original.enableBossBarTranslation
                && original.enableCachePersistence && original.enableChatCompact && original.enableTranslateButton
                && "right".equals(original.chatCopyTrigger), "Translex defaults unchanged");
        String config = Files.readString(file);
        Files.writeString(file, config.substring(0, config.indexOf("[shaft]")));
        check(ModConfig.reload(), "pre-module TOML loads");
        check(!ModConfig.get().shaft.enabled && ModConfig.get().shaft.features.isEmpty(), "upgrade is opt-in");
        ConfigScreenController gui = new ConfigScreenController();
        try {
            gui.shaft().enabled = true;
            gui.shaft().select(Feature.GUILD, true);
            gui.shaft().select(Feature.NOTIFY, true);
            gui.shaft().trusted = "Anna,Ben";
            gui.shaft().announcement = "发现 \"{mineshaft_type}\" #{id}";
            check(!ModConfig.get().shaft.enabled && ModConfig.get().shaft.features.isEmpty(), "GUI has its own draft");
            check(gui.save().success(), "GUI saves ShaftComm");
            check(ModConfig.reload(), "reopen ShaftComm TOML");
            equal(gui.shaft().json(), webConfig(web).getAsJsonObject("shaft"), "GUI TOML Web round trip");
            check(ModConfig.get().shaft.on(Feature.GUILD) && !ModConfig.get().shaft.on(Feature.REQUEST),
                    "only explicit options enabled");
        } finally {
            gui.shutdown();
        }
        String saved = Files.readString(file);
        for (String invalid : new String[]{"{\"enabled\":\"true\"}", "{\"features\":[\"MISSING\"]}",
                "{\"trusted\":\"abc /p disband\"}", "{\"cooldownMs\":-1}", "{\"opacity\":1.5}"}) {
            equal(400, webShaft(web, invalid), "invalid settings rejected");
            equal(saved, Files.readString(file), "malformed input never overwrites valid settings");
        }
        ModConfig.beginTranslationActivity();
        try {
            equal(200, webShaft(web, "{\"enabled\":false}"), "WebUI disables feature");
            check(ModConfig.get().shaft.enabled && !ModConfig.shaftSettings().enabled, "immediate opt-out during reload");
            check(ModConfig.shaftSettings().features.contains(Feature.NOTIFY), "master toggle keeps explicit choices");
        } finally {
            ModConfig.endTranslationActivity();
        }
        var stale = ModConfig.createDraft();
        stale.config().shaft.enabled = true;
        equal(200, webShaft(web, "{\"maxNotices\":5}"), "another editor changed ShaftComm");
        check(!ModConfig.commitDraft(stale).saved(), "stale GUI cannot re-enable with outdated preferences");
        check(!ModConfig.shaftSettings().enabled && ModConfig.shaftSettings().maxNotices == 5, "Web settings preserved");
        var reset = ModConfig.createDraft();
        reset.config().shaft = new ShaftConfig();
        check(ModConfig.commitDraft(reset).saved(), "restore defaults");
    }

    private static void verifyRuneSettings(Path file) throws Exception {
        WebServer web = new WebServer();
        setStatic(WebServer.class, "securityToken", "config-draft-test-token");
        ConfigScreenController gui = new ConfigScreenController();
        try {
            check(!gui.isHideOwnSkyBlockRunes() && !gui.isHideOtherSkyBlockRunes(), "runes default to visible");
            gui.setHideOwnSkyBlockRunes(true);
            check(!ModConfig.runeSettings().own(), "changing a draft has no live effect");
            check(gui.save().success() && ModConfig.reload(), "save and reload own rune setting");
            JsonObject values = webConfig(web);
            check(values.get("hideOwnSkyBlockRunes").getAsBoolean()
                    && !values.get("hideOtherSkyBlockRunes").getAsBoolean(), "GUI to TOML to Web");
            String saved = Files.readString(file);
            equal(400, webEdit(web, webVersions(web), "hideOtherSkyBlockRunes", "true"), "reject string toggle");
            equal(400, webEdit(web, webVersions(web), "replaceBoundRunes", "false"), "validate selective mode boolean");
            equal(saved, Files.readString(file), "rejected edit leaves TOML unchanged");
            ModConfig.beginTranslationActivity();
            try {
                JsonObject edit = new JsonObject();
                edit.add("versions", webVersions(web));
                edit.addProperty("hideOtherSkyBlockRunes", true);
                Method save = WebServer.class.getDeclaredMethod("handleSaveConfig", HttpExchange.class);
                save.setAccessible(true);
                var exchange = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token", edit.toString());
                save.invoke(web, exchange);
                equal(200, exchange.responseCode, "save other players independently");
                equal(new ModConfig.RuneSettings(true, true, Map.of()), ModConfig.runeSettings(), "apply during pending reload");
                gui.setHideOwnSkyBlockRunes(false);
                check(gui.save().success(), "a stale GUI preserves an independent Web change");
                equal(new ModConfig.RuneSettings(false, true, Map.of()), ModConfig.runeSettings(), "keep only others hidden");
            } finally {
                ModConfig.endTranslationActivity();
            }
            gui.reload();
            check(!gui.isHideOwnSkyBlockRunes() && gui.isHideOtherSkyBlockRunes(), "Web to TOML to GUI");
            verifyOtherRuneFilters(web, gui, file);
            gui.setHideOtherSkyBlockRunes(false);
            gui.setLocalRune(RunePart.CHEST, "snowrider");
            check(gui.save().success() && ModConfig.reload(), "save appearance");
            var snapshot = webConfig(web);
            equal("snowrider", snapshot.getAsJsonObject("localRunes").get("chest").getAsString(),
                    "GUI appearance to Web");
            equal(RunePart.values().length, snapshot.getAsJsonArray("runeOptions").size(), "all slots exposed");
            for (String invalid : new String[]{"{\"chest\":\"crowned\"}", "{\"head\":\"crowned\"}",
                    "{\"boots\":123}", "[]", "null"}) {
                equal(400, webRunes(web, invalid), "reject unknown slot, invalid appearance or wrong JSON type");
                equal("snowrider", ModConfig.runeSettings().local().get("chest"), "reject without changing state");
            }
            for (String invalid : new String[]{"off+snowrider", "snowrider+snowrider", "snowrider+crowned",
                    "saved.chest.unknown", "snowrider+grand_searing+blooming+harmony+enchant"}) {
                equal(400, webRunes(web, "{\"chest\":\"" + invalid + "\"}"), "reject invalid stack " + invalid);
            }
            equal(200, webRunes(web, "{\"chest\":\"snowrider+lobby_ice_wings+blooming\"}"), "valid built-in and lobby layers");
            gui.reload();
            equal("snowrider+lobby_ice_wings+blooming", gui.localRune(RunePart.CHEST), "ordered stack across surfaces");
            equal(200, webRunes(web, "{\"helmet\":\"crowned\",\"boots\":\"rainbow\"}"), "valid local appearances");
            gui.reload();
            equal("off", gui.localRune(RunePart.CHEST), "missing slots default to off");
            equal("crowned", gui.localRune(RunePart.HELMET), "round-trip helmet");
            equal("rainbow", gui.localRune(RunePart.BOOTS), "round-trip boots");
            gui.setLocalRune(RunePart.HELMET, "off");
            gui.setLocalRune(RunePart.BOOTS, "off");
            String first = "chest_bc1515c5-c830-4f88-824a-114455667788";
            String other = "chest_fce8bd0f-0353-40c3-bdea-77bb99aabbcc";
            gui.setLocalRune(RunePart.CHEST, "harmony");
            gui.setItemRune(first, "snowrider+lobby_ice_wings");
            gui.setItemRune(other, "off");
            check(ModConfig.runeSettings().items().isEmpty(), "a draft cannot leak item bindings");
            check(gui.save().success() && ModConfig.reload(), "UUID keys survive TOML save and reload");
            gui.reload();
            equal("snowrider+lobby_ice_wings", gui.itemRune(RunePart.CHEST, first), "persistent item stack");
            equal("off", gui.itemRune(RunePart.CHEST, other), "persistent per-item off");
            check(gui.hasItemRune(other), "off does not mean inherit");
            check(!webConfig(web).toString().contains(first), "no unequipped item UUIDs in WebUI snapshot");
            equal(200, webRunes(web, "{\"chest\":\"blooming\"}"), "edit slot defaults on another surface");
            equal("snowrider+lobby_ice_wings", ModConfig.runeSettings().items().get(first), "defaults keep UUID entries");
            gui.reload();
            gui.unbindRune(first);
            equal("blooming", gui.itemRune(RunePart.CHEST, first), "restore the latest default");
            gui.unbindRune(other);
            gui.setLocalRune(RunePart.CHEST, "off");
            gui.setOwnRuneMode(ModConfig.OwnRuneMode.ORIGINAL);
            check(gui.save().success() && ModConfig.reload(), "store the original-rune mode");
            check(!webConfig(web).get("replaceBoundRunes").getAsBoolean(), "original mode reaches the WebUI");
            gui.reload();
            gui.setOwnRuneMode(ModConfig.OwnRuneMode.BOUND);
            check(gui.save().success(), "restore default rune settings");
        } finally {
            gui.shutdown();
        }
    }

    private static void verifyOtherRuneFilters(WebServer web, ConfigScreenController gui, Path file) throws Exception {
        var snapshot = webConfig(web);
        int count = 0;
        for (var group : snapshot.getAsJsonArray("otherRuneOptions"))
            count += group.getAsJsonObject().getAsJsonArray("choices").size();
        equal(70, count, "all 70 server-only filters exposed to WebUI");
        equal(ModConfig.OtherRuneMode.ALL, gui.otherRuneMode(), "old Boolean alone means hide all");
        var before = Files.readString(file);
        var versions = webVersions(web);
        for (String invalid : new String[]{"null", "false", "{}", "\"HOT\"", "[123]", "[null]", "[\"HOT\",\"hot\"]",
                "[\"BLOOD\",\"BLOOD_2\"]", "[\"SNOWRIDER\",\"FUTURE_UNKNOWN\"]", "[\"lobby_notes\"]", "[\"saved.chest.my_look\"]"}) {
            equal(400, webOtherRunes(web, versions, invalid), "reject invalid selection " + invalid);
        }
        equal(400, webEdit(web, versions, "filterOtherRunesById", "true"), "strict boolean mode");
        equal(before, Files.readString(file), "invalid lists are atomic");
        equal(200, webOtherRunes(web, versions, "[\"snow_rider\",\"hearts\",\"magic\",\"hot\",\"crowned\"]"), "Web list across slots");
        check(ModConfig.reload(), "reload other player settings");
        var active = ModConfig.runeSettings();
        check(active.otherMode() == ModConfig.OtherRuneMode.SELECTED && active.hidesOther("SNOWRIDER")
                && active.hidesOther("HEARTS") && !active.hidesOther("SNOW"), "persist by rune, not particle");
        equal(409, webOtherRunes(web, versions, "[\"CROWNED\"]"), "stale list rejected");
        gui.setHideOtherSkyBlockRunes(false);
        check(!gui.save().success(), "one editor cannot erase another editor's list by toggling an old mode");
        gui.reload();
        equal(active.hiddenOtherRunes(), gui.hiddenOtherRunes(), "Web to GUI selected IDs");
        gui.selectOtherRunes(java.util.List.of("HEARTS"), false);
        check(ModConfig.runeSettings().hidesOther("HEARTS"), "editing list is isolated");
        gui.selectOtherRunes(java.util.List.of("SNOW"), true);
        gui.setOtherRuneMode(ModConfig.OtherRuneMode.SHOW);
        check(gui.save().success() && ModConfig.reload(), "pause filter");
        check(!ModConfig.runeSettings().hidesOther("SNOW") && ModConfig.runeSettings().hiddenOtherRunes().contains("SNOW"),
                "pause keeps edited list");
        gui.reload();
        gui.setOtherRuneMode(ModConfig.OtherRuneMode.SELECTED);
        check(gui.save().success() && ModConfig.runeSettings().hidesOther("SNOW") && !ModConfig.runeSettings().hidesOther("HEARTS"),
                "resume after reload");
        gui.clearOtherRunes();
        check(gui.save().success() && ModConfig.reload() && !ModConfig.runeSettings().enabled(), "empty selection does nothing");
        gui.reload();
    }

    private static int webOtherRunes(WebServer web, JsonObject versions, String selection) throws Exception {
        var input = new JsonObject();
        input.add("versions", versions);
        input.addProperty("hideOtherSkyBlockRunes", true);
        input.addProperty("filterOtherRunesById", true);
        input.add("hiddenOtherRunes", JsonParser.parseString(selection));
        var save = WebServer.class.getDeclaredMethod("handleSaveConfig", HttpExchange.class);
        save.setAccessible(true);
        var exchange = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token", input.toString());
        save.invoke(web, exchange);
        return exchange.responseCode;
    }

    private static int webRunes(WebServer web, String options) throws Exception {
        Method save = WebServer.class.getDeclaredMethod("handleSaveConfig", HttpExchange.class);
        save.setAccessible(true);
        JsonObject input = new JsonObject();
        input.add("versions", webVersions(web));
        input.add("localRunes", JsonParser.parseString(options));
        FakeExchange exchange = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                input.toString());
        save.invoke(web, exchange);
        return exchange.responseCode;
    }

    private static int webShaft(WebServer web, String options) throws Exception {
        Method save = WebServer.class.getDeclaredMethod("handleSaveConfig", HttpExchange.class);
        save.setAccessible(true);
        JsonObject input = new JsonObject();
        input.add("versions", webVersions(web));
        input.add("shaft", JsonParser.parseString(options));
        FakeExchange exchange = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                input.toString());
        save.invoke(web, exchange);
        return exchange.responseCode;
    }

    private static void verifyConcurrentEditors(Path file) throws Exception {
        WebServer web = new WebServer();
        setStatic(WebServer.class, "securityToken", "config-draft-test-token");
        ConfigScreenController gui = new ConfigScreenController();
        try {
            JsonObject initial = webVersions(web);
            boolean shortcut = gui.isEnableConfigShortcut();
            ModConfig.beginTranslationActivity();
            try {
                equal(200, webEdit(web, initial, "targetLanguage", "English"), "Web changes language");
                gui.setEnableConfigShortcut(!shortcut);
                check(gui.save().success(), "unrelated GUI changes merge with pending Web edits");
                equal("English", ModConfig.getForConfigurationEditor().targetLanguage, "preserve Web language");
                equal(200, webEdit(web, initial, "userItemPrompt", "translate items"),
                        "old Web tab can change a different field");
                equal(!shortcut, ModConfig.getForConfigurationEditor().enableConfigShortcut,
                        "Web preserves pending GUI changes");
            } finally {
                ModConfig.endTranslationActivity();
            }
            equal("English", ModConfig.get().targetLanguage, "merged changes apply after translation");
            equal(200, webEdit(web, webVersions(web), "itemHintMode", "always"), "Web sets item hints");
            equal("always", ModConfig.get().itemHintMode, "hint setting reloaded from disk");
            equal(400, webEdit(web, webVersions(web), "itemHintMode", "bad"), "invalid hint mode rejected");
            gui.reload();
            equal("always", gui.getItemHintMode(), "GUI sees Web hint preference");
            gui.setItemHintMode("off");
            check(gui.save().success(), "GUI disables hints");
            equal("off", ModConfig.get().itemHintMode, "GUI preference persists");
            check(gui.isEnableNpcTranslation(), "tagged dialogue default");
            gui.setEnableNpcTranslation(false);
            check(gui.save().success() && !ModConfig.get().enableNpcTranslation, "NPC toggle persists");
            var npcEdit = new JsonObject();
            npcEdit.add("versions", webVersions(web));
            npcEdit.addProperty("enableNpcTranslation", true);
            var npcSave = WebServer.class.getDeclaredMethod("handleSaveConfig", HttpExchange.class);
            npcSave.setAccessible(true);
            var npcExchange = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                    npcEdit.toString());
            npcSave.invoke(web, npcExchange);
            gui.reload();
            check(npcExchange.responseCode == 200 && gui.isEnableNpcTranslation(), "Web enables NPC translation");
            JsonObject versions = webVersions(web);
            gui.setTargetLanguage("Italiano");
            check(gui.save().success(), "GUI changes language");
            String saved = Files.readString(file);
            equal(409, webEdit(web, versions, "targetLanguage", "Deutsch"), "stale Web change conflicts");
            equal(saved, Files.readString(file), "Web conflict does not write");
            equal(200, webEdit(web, versions, "targetLanguage", "Italiano"), "identical edits are safe");
            equal(200, webEdit(web, webVersions(web), "targetLanguage", "Deutsch"), "new Web edit");
            gui.setTargetLanguage("English");
            check(!gui.save().success(), "old GUI change conflicts");
            equal("Deutsch", ModConfig.get().targetLanguage, "GUI conflict preserves Web value");
            equal("English", gui.getTargetLanguage(), "GUI conflict keeps unsaved input");
            gui.reload();
            versions = webVersions(web);
            gui.setApiKeyInput("replacement-test-only");
            check(gui.save().success(), "replace key");
            equal(409, webEdit(web, versions, "apiUrl", "https://example.invalid"),
                    "do not combine stale endpoint with newer key");
            Method test = WebServer.class.getDeclaredMethod("handleTestConnection", HttpExchange.class);
            test.setAccessible(true);
            FakeExchange clear = new FakeExchange("POST", "/api/test?token=config-draft-test-token",
                    "{\"clearApiKey\":true,\"apiKey\":\"\"}");
            test.invoke(web, clear);
            check(clear.response().contains("pending removal"), "clear prevents saved-key fallback");
            FakeExchange stale = new FakeExchange("POST", "/api/test?token=config-draft-test-token",
                    "{\"connectionVersion\":" + versions.get("connection") + "}");
            test.invoke(web, stale);
            equal(409, stale.responseCode, "stale connection cannot test with newer key");
            check(!stale.response().contains("replacement-test-only"), "conflict does not expose credentials");
        } finally {
            gui.shutdown();
        }
    }

    private static JsonObject webVersions(WebServer web) throws Exception {
        return webConfig(web).getAsJsonObject("versions");
    }

    private static JsonObject webConfig(WebServer web) throws Exception {
        Method get = WebServer.class.getDeclaredMethod("handleGetConfig", HttpExchange.class);
        get.setAccessible(true);
        FakeExchange exchange = new FakeExchange("GET", "/api/config?token=config-draft-test-token", "");
        get.invoke(web, exchange);
        return JsonParser.parseString(exchange.response()).getAsJsonObject();
    }

    private static int webEdit(WebServer web, JsonObject versions, String field, String value) throws Exception {
        Method save = WebServer.class.getDeclaredMethod("handleSaveConfig", HttpExchange.class);
        save.setAccessible(true);
        JsonObject input = new JsonObject();
        input.add("versions", versions);
        input.addProperty(field, value);
        FakeExchange exchange = new FakeExchange("POST", "/api/config/save?token=config-draft-test-token",
                input.toString());
        save.invoke(web, exchange);
        return exchange.responseCode;
    }

    private static void verifyDeferredReloadAndRepeatedDrafts() {
        ModConfig live = ModConfig.get();
        String before = live.targetLanguage;
        ModConfig.beginTranslationActivity();
        try {
            ModConfig.Draft first = ModConfig.createDraft();
            first.config().targetLanguage = "deferred language";
            check(ModConfig.commitDraft(first).saved(), "first draft saves while activity is active");
            equal(before, ModConfig.get().targetLanguage, "active runtime config remains stable");
            equal("deferred language", ModConfig.getForConfigurationEditor().targetLanguage,
                    "editor sees saved pending draft");

            ModConfig.Draft second = ModConfig.createDraft();
            second.config().userChatPrompt = "second deferred field";
            check(ModConfig.commitDraft(second).saved(), "second draft saves while reload is pending");
            equal("deferred language", ModConfig.getForConfigurationEditor().targetLanguage,
                    "later partial save preserves earlier pending changes");
        } finally {
            ModConfig.endTranslationActivity();
        }
        equal("deferred language", ModConfig.get().targetLanguage, "pending config applies after activity ends");
        equal("second deferred field", ModConfig.get().userChatPrompt,
                "latest deferred save is applied with prior fields intact");
        equal("deferred language", ModConfig.getForConfigurationEditor().targetLanguage,
                "editor no longer displays stale runtime values after deferred reload");
    }

    private static void verifyOutputModeSetterDoesNotMutateReceiver() {
        ModConfig receiver = ModConfig.createDraft().config();
        String original = receiver.outputMode;
        receiver.setOutputMode("temporary");
        equal(original, receiver.outputMode, "legacy setter does not mutate its receiver before commit");
        equal("temporary", ModConfig.get().outputMode, "legacy setter delegates to shared config commit");

        String runtimeMode = ModConfig.get().outputMode;
        ModConfig.beginTranslationActivity();
        try {
            ModConfig.get().setOutputMode("permanent");
            equal(runtimeMode, ModConfig.get().outputMode, "setter does not apply pending mode to runtime");
            equal("permanent", ModConfig.getForConfigurationEditor().outputMode,
                    "setter updates pending editor draft");
        } finally {
            ModConfig.endTranslationActivity();
        }
        equal("permanent", ModConfig.get().outputMode, "pending setter update applies after active translation");
    }

    private static void installTestState(Path configPath) throws Exception {
        setStatic(ModConfig.class, "configFile", configPath.toFile());
        setStatic(ModConfig.class, "secretStore", new LocalSecretStore(configPath.getParent()));
        setStatic(ModConfig.class, "instance", null);
        setStatic(ModConfig.class, "reloadPending", false);
        setStatic(ModConfig.class, "pendingConfigDraft", null);
        setStatic(ModConfig.class, "activeTranslationActivities", 0);
        ModConfig.get();
    }

    private static void resetActivities() throws Exception {
        setStatic(ModConfig.class, "reloadPending", false);
        setStatic(ModConfig.class, "pendingConfigDraft", null);
        setStatic(ModConfig.class, "activeTranslationActivities", 0);
    }

    private static void setStatic(Class<?> owner, String name, Object value) throws Exception {
        Field field = field(owner, name);
        field.set(null, value);
    }

    private static Field field(String name) throws Exception { return field(ModConfig.class, name); }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class FakeExchange extends HttpExchange {
        private final Headers requestHeaders = new Headers();
        private final Headers responseHeaders = new Headers();
        private final URI uri;
        private final String method;
        private final InputStream requestBody;
        private final ByteArrayOutputStream responseBody = new ByteArrayOutputStream();
        private final Map<String, Object> attributes = new HashMap<>();
        private int responseCode = -1;

        FakeExchange(String method, String uri, String body) {
            this.method = method;
            this.uri = URI.create(uri);
            this.requestBody = new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
        }

        String response() { return responseBody.toString(StandardCharsets.UTF_8); }
        @Override public Headers getRequestHeaders() { return requestHeaders; }
        @Override public Headers getResponseHeaders() { return responseHeaders; }
        @Override public URI getRequestURI() { return uri; }
        @Override public String getRequestMethod() { return method; }
        @Override public HttpContext getHttpContext() { return null; }
        @Override public void close() { }
        @Override public InputStream getRequestBody() { return requestBody; }
        @Override public OutputStream getResponseBody() { return responseBody; }
        @Override public void sendResponseHeaders(int code, long length) { responseCode = code; }
        @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        @Override public int getResponseCode() { return responseCode; }
        @Override public InetSocketAddress getLocalAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        @Override public String getProtocol() { return "HTTP/1.1"; }
        @Override public Object getAttribute(String name) { return attributes.get(name); }
        @Override public void setAttribute(String name, Object value) { attributes.put(name, value); }
        @Override public void setStreams(InputStream input, OutputStream output) { }
        @Override public HttpPrincipal getPrincipal() { return null; }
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
}
