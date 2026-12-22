package top.iencand.translex.client.translate;

/** A compact, localizable result for a manual inventory request. */
public enum ItemTranslationOutcome {
    SUCCESS, FAILED, PARTIAL, TIMEOUT, INVALID_KEY, RATE_LIMITED, MISSING_KEY, QUEUE_FULL;

    public static ItemTranslationOutcome fromStatus(TranslationResult.Status status) {
        return switch (status) {
            case INVALID_KEY -> INVALID_KEY;
            case TIMEOUT -> TIMEOUT;
            case MISSING_KEY -> MISSING_KEY;
            case RATE_LIMITED -> RATE_LIMITED;
            case BUSY -> QUEUE_FULL;
            default -> FAILED;
        };
    }
}
