package top.iencand.translex.client.mixin;

import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.iencand.translex.client.rune.SkyBlockRunes;

/** Read vanilla's last movement sample before the next correction or end-of-tick camera turn. */
@Mixin(LocalPlayer.class)
abstract class RuneFootstepMixin {
    @Shadow private double xLast;
    @Shadow private double yLast;
    @Shadow private double zLast;
    @Shadow private float yRotLast;

    @Inject(method = "sendPosition", at = @At("TAIL"))
    private void translex$rememberPose(CallbackInfo ci) {
        if (!SkyBlockRunes.active()) return;
        var player = (LocalPlayer)(Object)this;
        if (player.position().distanceToSqr(xLast, yLast, zLast) < 1e-6)
            SkyBlockRunes.bootPose(player, player.position(), yRotLast);
    }
}
