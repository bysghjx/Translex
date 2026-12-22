package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.TranslationResult;

/** Displayable failure for interactive rows. No provider response or credentials are retained. */
final class BatchFailure extends RuntimeException {
    final TranslationResult.Status status;

    BatchFailure(TranslationResult result) {
        this(result.translatedText(), result.status());
    }

    BatchFailure(String message, TranslationResult.Status status) {
        super(message, null, false, false);
        this.status = status;
    }
}
