package top.iencand.translex.client.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.iencand.translex.client.rune.SkyBlockRunes;

/** A shortbow can fire on a left click aimed at air, with no attacked entity or use callback. */
@Mixin(Minecraft.class)
abstract class RuneShortbowMixin {
    @Inject(method = "startAttack", at = @At("HEAD"))
    private void translex$shortbowClick(CallbackInfoReturnable<Boolean> cir) {
        SkyBlockRunes.shortbowAttack((Minecraft)(Object)this);
    }
}
