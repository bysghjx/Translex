package top.iencand.translex.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.joml.Vector2f;
import org.spongepowered.asm.mixin.Mixin;
import top.iencand.translex.client.translate.screen.ScreenTextGate;

/** Sign text is editable input; the surrounding title and buttons remain labels. */
@Mixin(AbstractSignEditScreen.class)
public abstract class SignEditScreenRenderMixin {
    @WrapMethod(method = "extractSignText")
    private void translex$extractInput(GuiGraphicsExtractor graphics, Vector2f cursorPosition,
                                      Operation<Void> original) {
        ScreenTextGate.runEditableTextExtraction(() -> original.call(graphics, cursorPosition));
    }
}
