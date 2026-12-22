package top.iencand.translex.client.translate.cache;

import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.model.TranslationFormat;
import top.iencand.translex.client.translate.ravengard.RavengardTooltipKey;

import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

/** Read-only adapter for known pre-v1 namespaces; never guesses ambiguous unprefixed item keys. */
public final class LegacyTranslationCacheKeys {
    private LegacyTranslationCacheKeys() { }

    public static List<String> forRequest(TranslationCacheKey key, TranslationFormat format,
                                          TranslationRequestContext context, UnaryOperator<String> normalize) {
        String prefix = switch (key.source()) {
            case ENTITY_NAME -> "entity:";
            case BOSSBAR_TITLE -> "bossbar:";
            case SCREEN_TEXT -> "screen:";
            case BOOK_PAGE -> "book:";
            case RAVENGARD_DIALOGUE -> "ravengard-dialogue:";
            default -> null;
        };
        if (prefix == null) return List.of();
        int oldContext = Objects.hash(context.systemPrompt(), context.optionalUserPrompt(),
                key.source() == TranslationSource.BOOK_PAGE ? context.protocolId() : format.id(), context.tspChecksum());
        prefix += Integer.toHexString(oldContext) + ":";
        if (key.source() == TranslationSource.BOOK_PAGE || key.source() == TranslationSource.RAVENGARD_DIALOGUE) {
            return List.of(prefix + normalize.apply(format.stripFormatTags(key.originalTemplate())));
        }
        String styled = prefix + normalize.apply(key.originalTemplate());
        if (key.source() != TranslationSource.ENTITY_NAME) return List.of(styled);
        String stripped = format.stripFormatTags(key.originalTemplate());
        if (stripped.equals(key.originalTemplate())) return List.of(styled);
        String textOnly = prefix + normalize.apply(stripped);
        return styled.equals(textOnly) ? List.of(styled) : List.of(styled, textOnly);
    }

    public static String ravengardTooltip(TranslationCacheKey key, TranslationRequestContext context,
                                          String itemId, int lineIndex, String originalText) {
        return RavengardTooltipKey.persistentLineKey(itemId, RavengardTooltipKey.contextFingerprint(
                context.systemPrompt(), context.optionalUserPrompt(), key.protocol(), context.tspChecksum()),
                lineIndex, originalText);
    }
}
