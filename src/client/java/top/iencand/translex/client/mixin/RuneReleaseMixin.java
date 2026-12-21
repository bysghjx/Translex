package top.iencand.translex.client.mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.iencand.translex.client.rune.SkyBlockRunes;

/** Observe local actions after vanilla's inventory prediction and before weapon release. */
@Mixin(MultiPlayerGameMode.class)
abstract class RuneReleaseMixin {
    @Inject(method = "handleContainerInput", at = @At("TAIL"))
    private void translex$inventoryClick(int menu, int slot, int button, net.minecraft.world.inventory.ContainerInput action,
                                         Player player, CallbackInfo ci) {
        SkyBlockRunes.inventoryClick(player);
    }

    @Inject(method = "releaseUsingItem", at = @At("HEAD"))
    private void translex$released(Player player, CallbackInfo ci) {
        if (player.isUsingItem()) SkyBlockRunes.weaponReleased(player);
    }
}
