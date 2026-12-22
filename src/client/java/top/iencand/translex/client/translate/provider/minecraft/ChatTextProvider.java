package top.iencand.translex.client.translate.provider.minecraft;

import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.model.StyledTextDocument;
import top.iencand.translex.client.translate.provider.TextProvider;

/**
 * Text source adapter for one Minecraft chat component.
 */
public final class ChatTextProvider implements TextProvider<Component> {

    @Override
    public boolean supports(Component source) {
        return source != null;
    }

    @Override
    public StyledTextDocument extract(Component source) {
        return MinecraftTextAdapter.fromComponent(source);
    }

    @Override
    public Component apply(Component source, StyledTextDocument translated) {
        return MinecraftTextAdapter.toComponent(translated);
    }
}
