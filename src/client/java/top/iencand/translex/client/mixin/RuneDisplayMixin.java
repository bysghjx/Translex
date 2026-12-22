package top.iencand.translex.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import top.iencand.translex.client.rune.SkyBlockRunes;

@Mixin(EntityRenderDispatcher.class)
abstract class RuneDisplayMixin {
    @ModifyReturnValue(method = "shouldRender", at = @At("RETURN"))
    private boolean translex$hideRuneModel(boolean visible, Entity entity) {
        return visible && !SkyBlockRunes.hideEntity(entity);
    }
}
