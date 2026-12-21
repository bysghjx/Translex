package top.iencand.translex.client.mixin;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.keybinding.ModKeybindings;
import top.iencand.translex.client.listener.ItemTooltipFeedback;
import top.iencand.translex.client.translate.model.TranslexTooltipContext;
import top.iencand.translex.client.util.TooltipKeyUtil;

import java.util.ArrayList;
import java.util.List;

/** Decorate only the final inventory draw call, never the source tooltip or item cache. */
@Mixin(AbstractContainerScreen.class)
public abstract class ContainerTooltipFeedbackMixin {
    @Shadow protected Slot hoveredSlot;
    @Shadow protected int leftPos;
    @Shadow protected int topPos;
    @Unique private ItemTooltipFeedback.Status translex$badge;

    @ModifyArg(method = "extractTooltip", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;setTooltipForNextFrame("
                    + "Lnet/minecraft/client/gui/Font;Ljava/util/List;Ljava/util/Optional;II"
                    + "Lnet/minecraft/resources/Identifier;Z)V"), index = 1)
    private List<Component> translex$appendFeedback(List<Component> display) {
        if (hoveredSlot == null || !hoveredSlot.hasItem() || display.isEmpty()) return display;
        List<Component> source = TranslexTooltipContext.takeSource(display);
        String hintMode = ModConfig.get().itemHintMode;
        if (!ItemTooltipFeedback.INSTANCE.needsFeedback(source != display, hintMode)) {
            ItemTooltipFeedback.INSTANCE.leave();
            return display;
        }
        String key = TooltipKeyUtil.buildKey(hoveredSlot.getItem(), source);
        if (key == null) return display;
        var status = ItemTooltipFeedback.INSTANCE.status(hoveredSlot.index, key, source != display,
                ModKeybindings.showingOriginal(), hintMode);
        if (status == ItemTooltipFeedback.Status.NONE) return display;
        var client = Minecraft.getInstance();
        if (!ItemTooltipFeedback.fits(display.size(), client.font.lineHeight, client.getWindow().getGuiScaledHeight())
                || hoveredSlot.getItem().getTooltipImage().isPresent()) {
            if (status != ItemTooltipFeedback.Status.HINT) translex$badge = status;
            return display;
        }
        var binding = ModKeybindings.TRANSLATE_LORE_KEY;
        Component line = switch (status) {
            case HINT -> {
                if (binding.isUnbound()) yield null;
                yield Component.translatable("chat".equals(ModConfig.get().outputMode)
                                ? "translex.item.hint_chat" : "translex.item.hint", binding.getTranslatedKeyMessage())
                        .withStyle(ChatFormatting.DARK_GRAY);
            }
            case BUSY -> Component.translatable("translex.item.busy").withStyle(ChatFormatting.YELLOW);
            case TIMEOUT, PARTIAL, FAILED -> {
                String reason = switch (status) {
                    case TIMEOUT -> "translex.item.timeout";
                    case PARTIAL -> "translex.item.partial";
                    default -> "translex.item.failed";
                };
                var error = Component.translatable(reason);
                if (!binding.isUnbound()) {
                    Component shortcut = binding.getTranslatedKeyMessage();
                    if (status != ItemTooltipFeedback.Status.PARTIAL && ItemTooltipFeedback.INSTANCE.forced(key)) {
                        shortcut = Component.literal("Ctrl+").append(shortcut);
                    }
                    error.append(Component.translatable("translex.item.retry", shortcut));
                }
                yield error.withStyle(ChatFormatting.RED);
            }
            case QUEUE_FULL -> Component.translatable("translex.error.queue_full").withStyle(ChatFormatting.GOLD);
            case RATE_LIMITED -> Component.translatable("translex.item.limit").withStyle(ChatFormatting.GOLD);
            case INVALID_KEY -> Component.translatable("translex.item.key_invalid").withStyle(ChatFormatting.RED);
            case MISSING_KEY -> Component.translatable("translex.item.missing_key").withStyle(ChatFormatting.RED);
            case NONE -> null;
        };
        if (line == null) return display;
        List<Component> decorated = new ArrayList<>(display);
        decorated.add(line);
        TranslexTooltipContext.markScreenHandled();
        return decorated;
    }

    @Inject(method = "extractTooltip", at = @At("RETURN"))
    private void translex$drawBadge(GuiGraphicsExtractor graphics, int x, int y, CallbackInfo ci) {
        var status = translex$badge;
        translex$badge = null;
        if (status == null || hoveredSlot == null) return;
        boolean busy = status == ItemTooltipFeedback.Status.BUSY;
        var font = Minecraft.getInstance().font;
        String text = busy ? "…" : "!";
        int right = leftPos + hoveredSlot.x + 16;
        int top = topPos + hoveredSlot.y;
        int width = font.width(text);
        graphics.fill(right - width - 2, top - 1, right + 1, top + font.lineHeight, 0xCC141420);
        graphics.text(font, text, right - width - 1, top, busy ? 0xFFFFFF55 : 0xFFFF6666, true);
    }
}
