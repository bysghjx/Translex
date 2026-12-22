package top.iencand.translex.client.mixin;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.iencand.translex.client.listener.ClientStateManager;
import top.iencand.translex.client.translate.entity.EntityNameTranslationPolicy;

/**
 * 将原版 EntityRenderer 生成的名称标签接入实体翻译管线。
 *
 * <p>在基类提取完成后替换 {@link EntityRenderState#nameTag}，因此只处理
 * 实际满足原版显示条件的名称，不会为屏幕外或不显示名称的实体发请求。</p>
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin {

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void translex$resolveEntityName(
            Entity entity,
            EntityRenderState state,
            float partialTicks,
            CallbackInfo ci) {
        boolean playerEntity = entity instanceof Player;
        if (state.nameTag != null
                && EntityNameTranslationPolicy.shouldTranslate(playerEntity)) {
            Component original = state.nameTag;
            state.nameTag = ClientStateManager.resolveEntityText(
                    entity.getUUID(), original);
        }
    }
}
