package top.iencand.translex.client.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.iencand.translex.client.translate.screen.ScreenTextGate;

/** Keeps the Screen text translator out of HUD extraction, including chat history. */
@Mixin(Hud.class)
public abstract class GuiHudRenderMixin {
    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;"
                    + "Lnet/minecraft/client/DeltaTracker;)V", at = @At("HEAD"))
    private void translex$beginHudExtraction(
            GuiGraphicsExtractor extractor, DeltaTracker deltaTracker, CallbackInfo ci) {
        ScreenTextGate.beginHudExtraction();
    }

    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;"
                    + "Lnet/minecraft/client/DeltaTracker;)V", at = @At("RETURN"))
    private void translex$endHudExtraction(
            GuiGraphicsExtractor extractor, DeltaTracker deltaTracker, CallbackInfo ci) {
        ScreenTextGate.endHudExtraction();
    }
}
