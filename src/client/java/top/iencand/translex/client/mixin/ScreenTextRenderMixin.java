package top.iencand.translex.client.mixin;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.iencand.translex.client.listener.ClientStateManager;
import top.iencand.translex.client.translate.screen.ScreenTextGate;
import top.iencand.translex.client.util.ComponentUtil;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import java.util.List;

/**
 * Screen 自绘文本入口适配。
 *
 * <p>第三方 GUI 通常不会把标题/说明文字注册成 Button，而是直接调用
 * {@link GuiGraphicsExtractor} 绘制。拦截这些统一入口后，Mod Menu、YACL、
 * Architectury 等使用 Minecraft 文本绘制 API 的 Screen 可以复用 Screen 管线。</p>
 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class ScreenTextRenderMixin {

    @Inject(method = "tooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;II"
            + "Lnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;"
            + "Lnet/minecraft/resources/Identifier;Z)V", at = @At("HEAD"))
    private void translex$beginTooltipContent(Font font, List<ClientTooltipComponent> components,
            int x, int y, ClientTooltipPositioner positioner, Identifier texture, boolean extraSpacing, CallbackInfo ci) {
        ScreenTextGate.beginItemContentExtraction();
    }

    @Inject(method = "tooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;II"
            + "Lnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;"
            + "Lnet/minecraft/resources/Identifier;Z)V", at = @At("RETURN"))
    private void translex$endTooltipContent(Font font, List<ClientTooltipComponent> components,
            int x, int y, ClientTooltipPositioner positioner, Identifier texture, boolean extraSpacing, CallbackInfo ci) {
        ScreenTextGate.endItemContentExtraction();
    }

    @Inject(method = "itemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;II)V",
            at = @At("HEAD"))
    private void translex$beginItemDecorations(Font font, ItemStack stack, int x, int y, CallbackInfo ci) {
        ScreenTextGate.beginItemContentExtraction();
    }

    @Inject(method = "itemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;II)V",
            at = @At("RETURN"))
    private void translex$endItemDecorations(Font font, ItemStack stack, int x, int y, CallbackInfo ci) {
        ScreenTextGate.endItemContentExtraction();
    }

    @Inject(method = "itemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;IILjava/lang/String;)V",
            at = @At("HEAD"))
    private void translex$beginItemDecorationsWithCount(Font font, ItemStack stack,
            int x, int y, String countText, CallbackInfo ci) {
        ScreenTextGate.beginItemContentExtraction();
    }

    @Inject(method = "itemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;IILjava/lang/String;)V",
            at = @At("RETURN"))
    private void translex$endItemDecorationsWithCount(Font font, ItemStack stack,
            int x, int y, String countText, CallbackInfo ci) {
        ScreenTextGate.endItemContentExtraction();
    }

    @ModifyVariable(
            method = "text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static String translex$plainText(String original) {
        return resolve(Component.literal(original)).getString();
    }

    @ModifyVariable(
            method = "text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;IIIZ)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static String translex$plainTextShadow(String original) {
        return resolve(Component.literal(original)).getString();
    }

    @ModifyVariable(
            method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static FormattedCharSequence translex$orderedText(FormattedCharSequence original) {
        if (ScreenTextGate.isEditableTextExtracting()) return original;
        return resolve(ComponentUtil.fromFormattedCharSequence(original)).getVisualOrderText();
    }

    @ModifyVariable(
            method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static FormattedCharSequence translex$orderedTextShadow(FormattedCharSequence original) {
        if (ScreenTextGate.isEditableTextExtracting()) return original;
        return resolve(ComponentUtil.fromFormattedCharSequence(original)).getVisualOrderText();
    }

    @ModifyVariable(
            method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static Component translex$component(Component original) {
        return resolve(original);
    }

    @ModifyVariable(
            method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static Component translex$componentShadow(Component original) {
        return resolve(original);
    }

    @ModifyVariable(
            method = "centeredText(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static String translex$centeredPlainText(String original) {
        return resolve(Component.literal(original)).getString();
    }

    @ModifyVariable(
            method = "centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static Component translex$centeredComponent(Component original) {
        return resolve(original);
    }

    @ModifyVariable(
            method = "centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static FormattedCharSequence translex$centeredOrderedText(FormattedCharSequence original) {
        if (ScreenTextGate.isEditableTextExtracting()) return original;
        return resolve(ComponentUtil.fromFormattedCharSequence(original)).getVisualOrderText();
    }

    @ModifyVariable(
            method = "textWithWordWrap(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/FormattedText;IIII)I",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static FormattedText translex$wordWrap(FormattedText original) {
        return resolveFormattedText(original);
    }

    @ModifyVariable(
            method = "textWithWordWrap(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/FormattedText;IIIIZ)I",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static FormattedText translex$wordWrapShadow(FormattedText original) {
        return resolveFormattedText(original);
    }

    @ModifyVariable(
            method = "textWithBackdrop(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIII)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static Component translex$backdrop(Component original) {
        return resolve(original);
    }

    private static Component resolve(Component original) {
        return ClientStateManager.resolveScreenText(original);
    }

    private static FormattedText resolveFormattedText(FormattedText original) {
        if (original == null) return FormattedText.of("");
        // FormattedText may carry styles that getString() discards. Only a
        // Component can safely enter the current Screen protocol adapter.
        if (original instanceof Component component) return resolve(component);
        return original;
    }
}
