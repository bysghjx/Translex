package top.iencand.translex.client.translate;

import java.util.Objects;

/** Transport outcome. Formatting belongs to the UI, not to the request lifecycle. */
public record TranslationResult(
        String cacheKey, String translatedText, String displayIdentifier, String rawResponseBody,
        Status status, long retryAfterMillis) {
    public enum Status {
        SUCCESS, PREVIEW, RETRYING, CANCELLED, RATE_LIMITED, UNAVAILABLE,
        CONNECTION_FAILED, TIMEOUT, INVALID_KEY, MISSING_KEY, BUSY, BUDGET_PAUSED, FAILED
    }

    public TranslationResult {
        Objects.requireNonNull(status);
    }

    /** Adapter for callers of the pre-2.2 four-argument callback only. */
    public TranslationResult(String key, String text, String display, String raw) {
        this(key, text, display, raw, legacyStatus(text, raw), -1);
    }

    static Status legacyStatus(String text, String raw) {
        if (text != null && text.startsWith("§e") && raw == null && !text.startsWith("§e[DEBUG]")) {
            return Status.RETRYING;
        }
        return text != null && text.startsWith("§c") ? Status.FAILED : Status.SUCCESS;
    }

    public boolean isError() {
        return status != Status.SUCCESS && status != Status.PREVIEW && status != Status.RETRYING;
    }

    public boolean isRetryNotice() { return status == Status.RETRYING; }

    TranslationResult forSubscriber(String key, String display) {
        return new TranslationResult(key, translatedText, display, rawResponseBody, status, retryAfterMillis);
    }
}
