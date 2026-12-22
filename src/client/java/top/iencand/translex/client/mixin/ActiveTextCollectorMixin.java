package top.iencand.translex.client.mixin;

import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.ActiveTextCollector.Parameters;
import net.minecraft.client.gui.TextAlignment;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import top.iencand.translex.client.listener.ClientStateManager;
import top.iencand.translex.client.translate.screen.ScreenTextGate;
import top.iencand.translex.client.util.ComponentUtil;

/**
 * 兼容使用 {@link ActiveTextCollector} 绘制文本的第三方 Screen。
 *
 * <p>新版本 Minecraft 的部分 GUI 不再直接调用
 * {@code GuiGraphicsExtractor.text}，而是通过 {@code textRenderer()} 返回的
 * {@code ActiveTextCollector} 提交文本。拦截其实际渲染器的参数后，这类文本也能
 * 复用 Screen 管线。</p>
 */
@Mixin(targets = "net.minecraft.client.gui.GuiGraphicsExtractor$RenderingTextCollector")
public abstract class ActiveTextCollectorMixin {

    @ModifyVariable(
            method = "accept(Lnet/minecraft/client/gui/TextAlignment;IILnet/minecraft/client/gui/ActiveTextCollector$Parameters;Lnet/minecraft/util/FormattedCharSequence;)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private FormattedCharSequence translex$formattedText(FormattedCharSequence original) {
        if (ScreenTextGate.isEditableTextExtracting()) return original;
        return resolve(ComponentUtil.fromFormattedCharSequence(original)).getVisualOrderText();
    }

    @ModifyVariable(
            method = "acceptScrolling(Lnet/minecraft/network/chat/Component;IIIIILnet/minecraft/client/gui/ActiveTextCollector$Parameters;)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Component translex$scrollingText(Component original) {
        return resolve(original);
    }

    private static Component resolve(Component original) {
        return ClientStateManager.resolveScreenText(original);
    }
}
