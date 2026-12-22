package top.iencand.translex.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.MultiLineEditBox;
import org.spongepowered.asm.mixin.Mixin;
import top.iencand.translex.client.translate.screen.ScreenTextGate;

/** Multiline input uses its own content extraction instead of EditBox. */
@Mixin(MultiLineEditBox.class)
public abstract class MultiLineEditBoxRenderMixin {
    @WrapMethod(method = "extractContents")
    private void translex$extractInput(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                      float delta, Operation<Void> original) {
        ScreenTextGate.runEditableTextExtraction(() -> original.call(graphics, mouseX, mouseY, delta));
    }
}
