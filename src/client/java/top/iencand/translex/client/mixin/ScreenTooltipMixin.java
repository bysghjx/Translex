package top.iencand.translex.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.model.TranslexTooltipContext;
import top.iencand.translex.client.translate.ravengard.RavengardMode;
import top.iencand.translex.client.web.WebDebugMode;

import java.util.ArrayList;
import java.util.List;

/**
 * 主工具提示替换 Mixin。注入到 {@link Screen#getTooltipFromItem} 的 RETURN 点，
 * 直接接收 {@link ItemStack}，并用缓存的翻译结果替换物品说明行，
 * 同时保留每行的原始 {@link net.minecraft.network.chat.Style}。
 *
 * <p>工作流程：
 * <ol>
 *   <li>检查输出模式（chat 模式跳过）</li>
 *   <li>从 TranslexTooltipContext 查找缓存翻译</li>
 *   <li>替换物品名称和后续说明行，同时保留每行原始样式</li>
 *   <li>标记屏幕已处理，避免 DrawContextTooltipMixin 重复替换</li>
 * </ol>
 */
@Mixin(Screen.class)
public abstract class ScreenTooltipMixin {

    /**
     * 防止递归构建的保护标志（避免 getTooltipFromItem 被重复调用时的死循环）
     */
    @Unique
    private static final ThreadLocal<Boolean> BUILDING = ThreadLocal.withInitial(() -> false);
    @Unique private static volatile long lastDumpMs = 0L;
    @Unique private static final long DUMP_THROTTLE_MS = 2000L;

    // 采集模式标志见 HarvestFlag（Mixin 不允许 public static 方法，故放独立工具类）

    @Inject(
            method = "getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
            at = @At("RETURN"),
            cancellable = true
    )
    private static void translex$replaceItemTooltip(
            Minecraft client,
            ItemStack stack,
            CallbackInfoReturnable<List<Component>> cir
    ) {
        if (BUILDING.get()) return;
        if (top.iencand.translex.client.util.HarvestFlag.isHarvesting()) return;  // 采集模式：保留原文 tooltip
        if (stack == null || stack.isEmpty()) return;

        String mode = ModConfig.get().outputMode;
        if ("chat".equals(mode) && !RavengardMode.isEnabled()) return;
        List<Component> rawOriginal = cir.getReturnValue();
        if (rawOriginal == null || rawOriginal.isEmpty()) return;
        List<Component> original = new ArrayList<>(rawOriginal.size());
        for (Component line : rawOriginal) {
            // 第三方 Tooltip 提供者可能返回 null 行；原版 Font.split 不接受 null。
            original.add(line == null ? Component.empty() : line);
        }
        boolean ravengardTooltip = RavengardMode.isEnabled()
                && RavengardMode.matchesTooltip(original);
        // Ravengard Tooltip 始终走自己的永久模板；普通 Tooltip 仍遵守 chat 模式。
        if ("chat".equals(mode) && !ravengardTooltip) return;

        List<String> replacement = TranslexTooltipContext.lookupReplacement(stack, mode, original);
        if (replacement == null || replacement.isEmpty()) return;

        // 诊断：输出原 tooltip 每行内容 + 对应 replacement（节流 2 秒）
        long now = System.currentTimeMillis();
        boolean doDump = WebDebugMode.isEnabled() && now - lastDumpMs >= DUMP_THROTTLE_MS;
        if (doDump) lastDumpMs = now;
        if (doDump) {
        System.err.println("[Translex] === Tooltip dump (original -> replacement) ===");
        for (int d = 0; d < original.size(); d++) {
            String origLine = original.get(d).getString();
            String replLine = d < replacement.size() ? replacement.get(d) : "<none>";
            String replPreview = replLine != null && replLine.length() > 80
                    ? replLine.substring(0, 80) + "..." : replLine;
            System.err.println("[Translex] line " + d + " | orig='" + origLine + "' | repl='" + replPreview + "'");
        }
        }

        BUILDING.set(true);
        try {
            // 物品名称和说明行都允许替换；空标记行属于段落剩余行
            if (!TranslexTooltipContext.applyToLines(
                    client.font, original, replacement, ravengardTooltip, ModConfig.get().tspChecksum)) return;
            if (doDump) {
                for (int d = 0; d < original.size(); d++) {
                    System.err.println("[Translex] result line " + d + " = '" + original.get(d).getString() + "'");
                }
            }
            cir.setReturnValue(original);
            TranslexTooltipContext.rememberSource(original, rawOriginal);
            TranslexTooltipContext.markScreenHandled();
        } finally {
            BUILDING.set(false);
        }
    }
}
