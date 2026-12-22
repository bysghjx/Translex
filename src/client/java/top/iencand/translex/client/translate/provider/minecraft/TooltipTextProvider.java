package top.iencand.translex.client.translate.provider.minecraft;

import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.model.StyledTextDocument;
import top.iencand.translex.client.translate.provider.TextProvider;

import java.util.List;

/**
 * Text source adapter for a complete Minecraft tooltip.
 *
 * <p>Lines are represented by newline segments in the neutral document.
 * Applying a translated document returns a new list and never mutates the
 * list received from Minecraft.</p>
 */
public final class TooltipTextProvider implements TextProvider<List<Component>> {

    @Override
    public boolean supports(List<Component> source) {
        return source != null;
    }

    @Override
    public StyledTextDocument extract(List<Component> source) {
        return MinecraftTextAdapter.fromComponents(source);
    }

    @Override
    public List<Component> apply(List<Component> source, StyledTextDocument translated) {
        return MinecraftTextAdapter.toComponents(translated);
    }
}
