package top.iencand.translex.runelab.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.iencand.translex.client.rune.SkyBlockRunes;
import top.iencand.translex.runelab.RuneGameTest;

/** Test mod only. Keep all other event handling, client rendering and packet dispatch real. */
@Mixin(SkyBlockRunes.class)
abstract class RuneLabGateMixin {
    @Inject(method = "onHypixel", at = @At("HEAD"), cancellable = true)
    private static void lobby(Minecraft mc, CallbackInfoReturnable<Boolean> cir) {
        if (RuneGameTest.lobby && mc.hasSingleplayerServer() && mc.level != null && mc.player != null) cir.setReturnValue(true);
    }

    @Inject(method = "inSkyBlock(Lnet/minecraft/client/Minecraft;)Z", at = @At("HEAD"), cancellable = true)
    private static void inTestWorld(Minecraft mc, CallbackInfoReturnable<Boolean> cir) {
        if (RuneGameTest.simulate && mc.hasSingleplayerServer() && mc.level != null && mc.player != null) {
            cir.setReturnValue(true);
        }
    }
}
