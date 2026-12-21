package top.iencand.translex.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Mixin;
import top.iencand.translex.client.translate.screen.ScreenTextGate;

/** Protect the entire input render, including text split around the cursor. */
@Mixin(EditBox.class)
public abstract class EditBoxRenderMixin {
    @WrapMethod(method = "extractWidgetRenderState")
    private void translex$extractInput(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                      float delta, Operation<Void> original) {
        ScreenTextGate.runEditableTextExtraction(() -> original.call(graphics, mouseX, mouseY, delta));
    }
}
