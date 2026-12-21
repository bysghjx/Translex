package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.RequestPriority;

import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationResult;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequest;
import top.iencand.translex.client.translate.RequestHandle;
import top.iencand.translex.client.config.LocalSecretStore;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.TranslationSplitter;
import top.iencand.translex.client.translate.cache.TranslationCacheManager;
import top.iencand.translex.client.translate.render.ChatRenderer;
import top.iencand.translex.client.util.I18nHelper;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

/**
 * 聊天翻译管线 facade。
 *
 * <p>独立的 {@link BatchDispatcher}（chat 配置）+ {@link TranslationSplitter} + {@link ChatRenderer}。
 * <b>不走持久缓存</b>（聊天内容多为一次性，缓存意义不大；折叠去重由聊天 handler 自行处理）。
 * 处理 {@code /translex translate <id>} 和 {@code /translex text} 两类来源，结果渲染到聊天栏。
 * 另提供 {@code /translex say}（反向：中译英并自动发送到服务器聊天）。</p>
 */
public class ChatTranslationPipeline {

    private final TranslationSplitter splitter = new TranslationSplitter();
    private final ChatRenderer renderer = new ChatRenderer();
    private final TranslationService translationService;
    private final BatchDispatcher dispatcher;
    private final Map<Object, RequestHandle> pendingSends = new ConcurrentHashMap<>();
    private ClientPacketListener sender;
    private OrderedChatQueue<String> outgoing = new OrderedChatQueue<>();

    public ChatTranslationPipeline(TranslationService sharedService) {
        this.translationService = sharedService;
        PipelineConfig config = new PipelineConfig(
                "TL_CHAT",
                1500,
                cfg -> TranslationPrompts.chatSystemPrompt(cfg.targetLanguage, cfg.properNounMode),
                cfg -> cfg.userChatPrompt,
                "Translex-Dispatcher-Chat", RequestPriority.CHAT
        );
        this.dispatcher = new BatchDispatcher(config, sharedService);
    }

    private static final java.util.regex.Pattern SENDER = java.util.regex.Pattern.compile(
            "^(?:<([A-Za-z0-9_]{1,16})>\\h+|([A-Za-z0-9_]{1,16})[:：]\\h+)");

    static String playerPrefix(String text, java.util.function.Predicate<String> online) {
        var match = SENDER.matcher(text);
        if (!match.find()) return "";
        // Only a known player or the vanilla <name> pattern is a speaker. Keep quest labels in the text.
        return match.group(1) != null || online.test(match.group(2)) ? match.group() : "";
    }

    public void translateChatMessageAsync(String text, String displayId) {
        if (text == null || text.isBlank()) return;
        ClientPacketListener origin = Minecraft.getInstance().getConnection();
        String prefix = playerPrefix(text, name -> origin != null && origin.getPlayerInfo(name) != null);
        String body = text.substring(prefix.length());
        TranslationSplitter.SplitResult split = splitter.split(body,
                TranslationPrompts.usesChineseTerms(ModConfig.get().targetLanguage)
                        ? TranslationCacheManager::applyGlossaryStatic : java.util.function.Function.identity(), false);
        if (!split.needsTranslation()) {
            renderer.renderResult(text, prefix + mergePreTranslated(split), displayId);
            return;
        }
        ModConfig.beginTranslationActivity();
        try {
            var context = dispatcher.captureContext();
            // Each input line keeps its own batch ID, even if the translation introduces line breaks.
            var parts = split.untranslatedLines().stream()
                    .map(line -> dispatcher.submitForChat(line, context).handle(LineReply::new))
                    .toList();
            CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new)).whenComplete((ignored, error) -> {
                try {
                    if (Minecraft.getInstance().getConnection() != origin) return;
                    if (error != null) {
                        renderer.renderError(I18nHelper.translate("translex.error.request_cancelled"), displayId);
                        return;
                    }
                    var replies = parts.stream().map(CompletableFuture::join).toList();
                    if (replies.stream().allMatch(r -> r.text() == null)) {
                        String reason = replies.stream().map(LineReply::error)
                                .filter(BatchFailure.class::isInstance).map(Throwable::getMessage).findFirst()
                                .orElse(I18nHelper.translate("translex.error.request_cancelled"));
                        renderer.renderError(reason, displayId);
                        return;
                    }
                    renderer.renderResult(text, prefix + splitter.mergeIndexed(split,
                            replies.stream().map(LineReply::text).toList()), displayId);
                } finally {
                    ModConfig.endTranslationActivity();
                }
            });
        } catch (RuntimeException e) {
            ModConfig.endTranslationActivity();
            throw e;
        }
    }

    public void translateTextAsync(String text, String displayId) {
        translateChatMessageAsync(text, displayId);
    }

    private record LineReply(String text, Throwable error) {}

    private static String mergePreTranslated(TranslationSplitter.SplitResult split) {
        return String.join("\n", split.preTranslated());
    }

    /**
     * 反向翻译（{@code /translex say <中文>}）：把输入译成英文并自动发送到服务器聊天。
     *
     * <p>与"看别人消息译成中文"完全反向、互不干扰：用固定英文目标的 system prompt，
     * 单条直发（不经批处理 dispatcher、不查缓存、不做词库/数字处理），
     * 译文通过 {@code ClientPlayNetworkHandler.sendChatMessage} 发送。
     * 回调在 MC 主线程执行，发送线程安全。</p>
     */
    public void sayAsync(String chineseText) {
        if (chineseText == null || chineseText.isBlank()) return;
        final ModConfig config = ModConfig.get();
        if (!LocalSecretStore.isConfigured(config.apiKey)) return;
        final String input = chineseText.strip();
        final ClientPacketListener origin = Minecraft.getInstance().getConnection();
        if (origin == null) return;
        if (sender != origin) {
            sender = origin;
            outgoing = new OrderedChatQueue<>();
        }
        var session = outgoing;
        var delivery = session.reserve(input, text -> deliverSay(origin, session, text));
        if (delivery == null) return;
        TranslationRequest request = TranslationRequest.outgoing(config, input);
        Object token = new Object();
        pendingSends.put(token, RequestHandle.NONE);
        ModConfig.beginTranslationActivity();
        try {
            RequestHandle handle = translationService.requestCancellable(request,
                    response -> {
                        String rawResult = response.translatedText();
                        if (response.isRetryNotice()) return;
                try {
                            if (pendingSends.remove(token) == null) return;
                            String result = rawResult == null || response.isError() || response.status() == TranslationResult.Status.PREVIEW ? "" : cleanSayResult(rawResult);
                            delivery.accept(result);
                        } finally {
                            ModConfig.endTranslationActivity();
                        }
                    });
            if (!pendingSends.replace(token, RequestHandle.NONE, handle)) handle.cancel();
        } catch (RuntimeException e) {
            if (pendingSends.remove(token) == null) throw e;
            delivery.accept(null);
            ModConfig.endTranslationActivity();
            throw e;
        }
    }

    public void disconnect() {
        sender = null;
        outgoing.clear();
        outgoing = new OrderedChatQueue<>();
        dispatcher.invalidateSession();
        for (RequestHandle handle : List.copyOf(pendingSends.values())) handle.cancel();
    }

    private void deliverSay(ClientPacketListener origin, OrderedChatQueue<String> session, String text) {
        Minecraft mc = Minecraft.getInstance();
        if (text.isBlank()) {
            if (mc.player != null && session == outgoing) mc.player.sendSystemMessage(
                    Component.literal(I18nHelper.getPrefixed("translex.say.failed")));
            return;
        }
        boolean sameServer = session == outgoing && mc.getConnection() == origin;
        if (sameServer && safeToSend(text)) {
            origin.sendChat(text);
        } else if (mc.player != null) {
            // Do not post the previous server's message contents into a new chat.
            mc.player.sendSystemMessage(Component.translatable(sameServer
                            ? "translex.say.review" : "translex.say.switched")
                    .append(Component.translatable("translex.say.copy").withStyle(s -> s
                            .withColor(net.minecraft.ChatFormatting.AQUA)
                            .withClickEvent(new ClickEvent.CopyToClipboard(text)))));
        }
    }

    /** Keep the full draft intact, including surrogate pairs at the vanilla length boundary. */
    static String cleanSayResult(String raw) {
        String s = raw.replaceAll("§[0-9a-fk-or]", "").strip();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1).strip();
        }
        return s;
    }

    static boolean safeToSend(String text) {
        return !text.isBlank() && text.length() <= 256 && !text.startsWith("/")
                && !text.startsWith("{") && !text.startsWith("[") && !text.startsWith("```")
                && !text.contains("[DEBUG]") && text.indexOf('§') < 0
                && text.codePoints().noneMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)
                && text.codePoints().noneMatch(Character::isISOControl);
    }

    public void shutdown() {
        disconnect();
        dispatcher.shutdown();
    }
}
