package top.iencand.translex.client.mixin;

import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import top.iencand.translex.client.ext.BossBarLayout;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import top.iencand.translex.client.listener.ClientStateManager;

/**
 * 将原版 BossHealthOverlay 的标题绘制接入 BossBar 翻译管线。
 */
@Mixin(BossHealthOverlay.class)
public abstract class BossHealthOverlayMixin implements BossBarLayout {
    @Shadow @Final private java.util.Map<java.util.UUID, LerpingBossEvent> events;

    @Override public int translex$barCount() { return events.size(); }

    @Redirect(
            method = "extractRenderState",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/LerpingBossEvent;getName()Lnet/minecraft/network/chat/Component;"))
    private Component translex$resolveBossBarName(LerpingBossEvent event) {
        return ClientStateManager.resolveBossBarText(event.getId(), event.getName());
    }

    @org.spongepowered.asm.mixin.injection.Inject(
            method = "reset",
            at = @At("TAIL"))
    private void translex$clearBossBarTranslations(org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        ClientStateManager.clearBossBarTranslations();
        ClientStateManager.clearEntityTranslations();
    }
}
