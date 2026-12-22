package top.iencand.translex.client.translate.provider;

import top.iencand.translex.client.translate.model.StyledTextDocument;

/**
 * Adapter between a Minecraft text source and the platform-neutral text
 * document used by future shared translation services.
 *
 * @param <S> source type owned by the platform
 */
public interface TextProvider<S> {

    boolean supports(S source);

    StyledTextDocument extract(S source);

    /**
     * Applies a translated document and returns the platform value to render.
     * Immutable Minecraft values are therefore handled without hidden
     * mutation, while mutable collections may still be copied by the adapter.
     */
    S apply(S source, StyledTextDocument translated);
}
