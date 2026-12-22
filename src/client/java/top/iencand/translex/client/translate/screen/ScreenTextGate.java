package top.iencand.translex.client.translate.screen;

import top.iencand.translex.client.translate.cache.BoundedLruMap;
import java.util.Map;
import java.util.Locale;
import java.util.regex.Pattern;
import top.iencand.translex.client.translate.TranslatableTextPolicy;

/**
 * Screen 文本翻译的生命周期与去重门控。
 *
 * <p>该类不依赖 Minecraft 类型，负责把“同一 Screen、同一文本来源、同一原文”
 * 只提交一次，并在 Screen 切换/关闭后拒绝旧异步回调。</p>
 */
public final class ScreenTextGate {

    /** HUD text is not Screen content, even while a Screen happens to be open. */
    private static final ThreadLocal<Integer> HUD_EXTRACTION_DEPTH =
            ThreadLocal.withInitial(() -> 0);
    /** Tooltips and item decorations belong to the item translation channel. */
    private static final ThreadLocal<Integer> ITEM_CONTENT_DEPTH =
            ThreadLocal.withInitial(() -> 0);
    /** User input, including clipped text and cursor fragments, is not a label. */
    private static final ThreadLocal<Integer> EDITABLE_TEXT_DEPTH =
            ThreadLocal.withInitial(() -> 0);
    private static final Pattern TRANSLATION_KEY = Pattern.compile(
            "[a-z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+)+");
    private static final Pattern LEGACY_COLOR_CODE = Pattern.compile("§[0-9a-fk-or]", Pattern.CASE_INSENSITIVE);

    public static void beginHudExtraction() {
        HUD_EXTRACTION_DEPTH.set(HUD_EXTRACTION_DEPTH.get() + 1);
    }

    public static void endHudExtraction() {
        int depth = HUD_EXTRACTION_DEPTH.get();
        if (depth <= 1) HUD_EXTRACTION_DEPTH.remove();
        else HUD_EXTRACTION_DEPTH.set(depth - 1);
    }

    public static boolean isHudExtracting() {
        return HUD_EXTRACTION_DEPTH.get() > 0;
    }

    public static void beginItemContentExtraction() {
        ITEM_CONTENT_DEPTH.set(ITEM_CONTENT_DEPTH.get() + 1);
    }

    public static void endItemContentExtraction() {
        int depth = ITEM_CONTENT_DEPTH.get();
        if (depth <= 1) ITEM_CONTENT_DEPTH.remove();
        else ITEM_CONTENT_DEPTH.set(depth - 1);
    }

    public static boolean isItemContentExtracting() {
        return ITEM_CONTENT_DEPTH.get() > 0;
    }

    public static void runEditableTextExtraction(Runnable extraction) {
        int previousDepth = EDITABLE_TEXT_DEPTH.get();
        EDITABLE_TEXT_DEPTH.set(previousDepth + 1);
        try {
            extraction.run();
        } finally {
            if (previousDepth == 0) EDITABLE_TEXT_DEPTH.remove();
            else EDITABLE_TEXT_DEPTH.set(previousDepth);
        }
    }

    public static boolean isEditableTextExtracting() {
        return EDITABLE_TEXT_DEPTH.get() > 0;
    }

    public enum Claim {
        /** 已领取，本次调用应提交翻译请求。 */
        SUBMIT,
        /** 已有相同请求在处理中。 */
        IN_FLIGHT,
        /** 已处理、无须翻译或当前 Screen 已失效。 */
        SKIP
    }

    private enum State {
        IN_FLIGHT,
        COMPLETE, FAILED
    }

    private record Entry(State state, long retryAt) { }
    private final Map<String, Entry> entries;
    private final java.util.function.LongSupplier clock;
    private long activeEpoch;

    public ScreenTextGate() { this(512); }

    public ScreenTextGate(int capacity) { this(capacity, System::nanoTime); }

    public ScreenTextGate(int capacity, java.util.function.LongSupplier clock) {
        entries = new BoundedLruMap<>(capacity);
        this.clock = clock;
    }

    public synchronized int size() { return entries.size(); }

    /** Avoid querying storage every frame while a request or its cooldown already owns this text. */
    public synchronized boolean waiting(long epoch, String widgetKey, String originalText) {
        if (epoch != activeEpoch) return true;
        Entry current = entries.get(key(widgetKey, originalText));
        return current != null && (current.state() == State.IN_FLIGHT
                || current.state() == State.FAILED && clock.getAsLong() - current.retryAt() < 0);
    }

    public synchronized Object requestToken(String widgetKey, String originalText) {
        return entries.get(key(widgetKey, originalText));
    }

    public synchronized boolean complete(Object token, long epoch, String widgetKey, String originalText) {
        return token != null && entries.get(key(widgetKey, originalText)) == token
                && complete(epoch, widgetKey, originalText);
    }

    public synchronized boolean fail(Object token, long epoch, String widgetKey, String originalText) {
        return token != null && entries.get(key(widgetKey, originalText)) == token
                && fail(epoch, widgetKey, originalText);
    }

    /** Successful render templates live in ScreenRenderCache; failed requests stay suppressed here. */
    public synchronized void releaseCompleted(long epoch, String widgetKey, String originalText) {
        if (epoch != activeEpoch) return;
        String key = key(widgetKey, originalText);
        Entry current = entries.get(key);
        if (current != null && current.state() == State.COMPLETE) entries.remove(key);
    }

    /**
     * 开始一个新的 Screen 会话。旧会话中的回调会自动失效。
     */
    public synchronized long beginScreen() {
        activeEpoch++;
        entries.clear();
        return activeEpoch;
    }

    /**
     * 关闭一个 Screen。只有仍是当前会话时才会影响当前 epoch。
     */
    public synchronized void closeScreen(long epoch) {
        if (epoch == activeEpoch) {
            activeEpoch++;
            entries.clear();
        }
    }

    public synchronized boolean isCurrent(long epoch) {
        return epoch == activeEpoch;
    }

    /**
     * 判断并领取一条 Screen 文本。
     *
     * @param epoch 当前 Screen 会话 epoch
     * @param widgetKey 同一 Screen 内稳定的来源标识
     * @param originalText 当前的原文
     */
    public synchronized Claim claim(long epoch, String widgetKey, String originalText) {
        if (epoch != activeEpoch || widgetKey == null || originalText == null
                || originalText.isBlank() || !containsEnglish(originalText)) {
            return Claim.SKIP;
        }

        String key = key(widgetKey, originalText);
        Entry previous = entries.get(key);
        if (previous == null || (previous.state() == State.FAILED && clock.getAsLong() - previous.retryAt() >= 0)) {
            entries.put(key, new Entry(State.IN_FLIGHT, 0));
            return Claim.SUBMIT;
        }
        return previous.state() == State.IN_FLIGHT ? Claim.IN_FLIGHT : Claim.SKIP;
    }

    /**
     * 标记请求已完成。返回值表示该回调是否仍属于当前 Screen。
     */
    public synchronized boolean complete(long epoch, String widgetKey, String originalText) {
        if (epoch != activeEpoch || widgetKey == null || originalText == null) {
            return false;
        }
        String key = key(widgetKey, originalText);
        Entry current = entries.get(key);
        if (current == null || current.state() != State.IN_FLIGHT) return false;
        entries.put(key, new Entry(State.COMPLETE, 0));
        return true;
    }

    /**
     * 标记请求失败，短暂冷却后允许同一界面重新尝试。
     */
    public synchronized boolean fail(long epoch, String widgetKey, String originalText) {
        if (epoch != activeEpoch || widgetKey == null || originalText == null) return false;
        String key = key(widgetKey, originalText);
        Entry current = entries.get(key);
        if (current == null || current.state() != State.IN_FLIGHT) return false;
        entries.put(key, new Entry(State.FAILED, clock.getAsLong() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10)));
        return true;
    }

    public synchronized void clearFailures() {
        entries.values().removeIf(e -> e.state() == State.FAILED);
    }

    /**
     * Translex screens and input screens whose button labels are submitted as
     * data must never be sent to the Screen translation pipeline.
     */
    public static boolean isExcludedScreenClass(String className) {
        if (className == null || className.isBlank()) return false;
        return className.equals("top.iencand.translex.client.screen.ConfigScreen")
                || className.startsWith("top.iencand.translex.client.screen.")
                || className.equals("net.minecraft.client.gui.screens.ChatScreen")
                || className.equals("net.minecraft.client.gui.screens.InBedChatScreen")
                // Skyblocker submits suggestion/history getMessage() values as
                // AH/BZ search queries. Translating these buttons changes data.
                || className.equals("de.hysky.skyblocker.skyblock.searchoverlay.OverlayScreen");
    }

    /**
     * 用户开关与 Screen 排除规则的统一入口，便于渲染层和生命周期层保持一致。
     */
    public static boolean isEligible(boolean enabled, String className) {
        return enabled && !isExcludedScreenClass(className);
    }

    /** Skip non-label content and labels with no English words to translate. */
    public static boolean containsEnglish(String text) {
        if (text == null || text.isBlank()) return false;
        // Third-party item overlays such as SkyHanni's value panel draw raw
        // §-formatted strings. Treating them as plain GUI labels drops their
        // inline colors when the translated String is returned to the renderer.
        if (LEGACY_COLOR_CODE.matcher(text).find()) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        // URLs, access tokens, commands and our own progress markers are not
        // natural-language labels and must not enter an external AI request.
        if (lower.contains("://") || lower.contains("token=")
                || text.contains("[TL_WAIT_") || text.stripLeading().startsWith("/")) return false;
        if (TRANSLATION_KEY.matcher(text.strip()).matches()) return false;
        return TranslatableTextPolicy.hasTranslatableEnglish(text);
    }

    private static String key(String widgetKey, String originalText) {
        return widgetKey + '\u0000' + originalText;
    }
}
