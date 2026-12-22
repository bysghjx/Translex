package top.iencand.translex.client.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.iencand.translex.client.rune.SkyBlockRunes;

@Mixin(ClientPacketListener.class)
abstract class RunePacketMixin {
    @Shadow private ClientLevel level;

    // Only inspect world state after vanilla has dispatched the packet to the client thread.
    @Unique private static final String ON_CLIENT = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread("
            + "Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;"
            + "Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleParticleEvent", at = @At(value = "INVOKE", target = ON_CLIENT, shift = At.Shift.AFTER),
            cancellable = true)
    private void translex$filterRuneParticles(ClientboundLevelParticlesPacket packet, CallbackInfo ci) {
        if (SkyBlockRunes.hideParticle(level, packet)) ci.cancel();
    }

    // Read the inventory mapping; never interpret a similarly numbered GUI button as armor.
    @Unique private void translex$armorWrites(int containerId, int first, int end, SkyBlockRunes.BootUpdate update) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        if (player == null || first < 0) return;
        var menu = containerId == 0 ? player.inventoryMenu : player.containerMenu;
        if (menu.containerId != containerId) return;
        SkyBlockRunes.inventoryChanged(level);
        for (int i = first; i < Math.min(end, menu.slots.size()); ++i) {
            var slot = menu.getSlot(i);
            if (slot.container != player.getInventory()) continue;
            int index = slot.getContainerSlot();
            if (index < net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE) continue;
            SkyBlockRunes.armorInventorySlot(level, index, update);
        }
    }

    @Inject(method = "handleContainerSetSlot", at = @At("TAIL"))
    private void translex$armorSlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
        translex$armorWrites(packet.getContainerId(), packet.getSlot(), packet.getSlot() + 1, SkyBlockRunes.BootUpdate.SLOT);
    }

    @Inject(method = "handleContainerContent", at = @At("TAIL"))
    private void translex$armorContents(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
        translex$armorWrites(packet.containerId(), 0, packet.items().size(), SkyBlockRunes.BootUpdate.CONTENTS);
    }

    @Inject(method = "handleSetPlayerInventory", at = @At("TAIL"))
    private void translex$bootsInventory(ClientboundSetPlayerInventoryPacket packet, CallbackInfo ci) {
        SkyBlockRunes.inventoryItem(level, packet.slot());
    }

    @Inject(method = "handleSetCursorItem", at = @At("TAIL"))
    private void translex$bootsCursor(ClientboundSetCursorItemPacket packet, CallbackInfo ci) {
        SkyBlockRunes.inventoryChanged(level);
    }

    @Unique private net.minecraft.world.phys.Vec3 translex$beforeCorrection;

    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = ON_CLIENT, shift = At.Shift.AFTER))
    private void translex$beforeMove(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        translex$beforeCorrection = player == null ? null : player.position();
        if (player != null) SkyBlockRunes.bootPose(player, player.position(), player.getYRot());
    }

    @Inject(method = "handleMovePlayer", at = @At("TAIL"))
    private void translex$correctPath(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        if (player != null && translex$beforeCorrection != null && !player.position().equals(translex$beforeCorrection))
            SkyBlockRunes.positionCorrection(level);
        else if (player != null) SkyBlockRunes.bootPose(player, player.position(), player.getYRot());
        translex$beforeCorrection = null;
    }

    @Inject(method = "handleRotatePlayer", at = @At("TAIL"))
    private void translex$correctYaw(ClientboundPlayerRotationPacket packet, CallbackInfo ci) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        if (player != null) SkyBlockRunes.bootPose(player, player.position(), player.getYRot());
    }

    @Inject(method = "handleSetEquipment", at = @At("TAIL"))
    private void translex$bootsDisplay(ClientboundSetEquipmentPacket packet, CallbackInfo ci) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        if (player == null || player.getId() != packet.getEntity()) return;
        SkyBlockRunes.inventoryChanged(level);
        for (var entry : packet.getSlots()) {
            var slot = entry.getFirst();
            if (slot == EquipmentSlot.HEAD || slot == EquipmentSlot.CHEST || slot == EquipmentSlot.FEET)
                SkyBlockRunes.armorUpdate(level, slot, SkyBlockRunes.BootUpdate.EQUIPMENT);
        }
    }

    // Called only from the client-thread particle handler, after vanilla chooses a position and speed.
    @Inject(method = "tryAddParticle", at = @At("HEAD"))
    private void translex$sampleRunePoint(ClientboundLevelParticlesPacket packet, double x, double y, double z,
                                         double vx, double vy, double vz, CallbackInfoReturnable<Boolean> cir) {
        SkyBlockRunes.observeParticlePoint(packet, x, y, z, vx, vy, vz);
    }

    @Inject(method = "handleSoundEvent", at = @At(value = "INVOKE", target = ON_CLIENT, shift = At.Shift.AFTER),
            cancellable = true)
    private void translex$filterRuneSound(ClientboundSoundPacket packet, CallbackInfo ci) {
        if (SkyBlockRunes.hideSound(level, packet)) ci.cancel();
    }

    @Inject(method = "handleLevelEvent", at = @At(value = "INVOKE", target = ON_CLIENT, shift = At.Shift.AFTER),
            cancellable = true)
    private void translex$filterRuneBlocks(ClientboundLevelEventPacket packet, CallbackInfo ci) {
        if (SkyBlockRunes.hideBlockEffect(level, packet)) ci.cancel();
    }

    @Inject(method = "handleEntityEvent", at = @At("TAIL"))
    private void translex$rememberRuneKill(ClientboundEntityEventPacket packet, CallbackInfo ci) {
        if (packet.getEventId() == EntityEvent.DEATH && SkyBlockRunes.active()) {
            SkyBlockRunes.onDeath(level, packet.getEntity(level));
        }
    }

    @Inject(method = "handleDamageEvent", at = @At("TAIL"))
    private void translex$rememberRuneAttacker(ClientboundDamageEventPacket packet, CallbackInfo ci) {
        if (SkyBlockRunes.active()) SkyBlockRunes.onDamage(level, packet);
    }

    @Inject(method = "handleAddEntity", at = @At("TAIL"))
    private void translex$arrowSpawn(net.minecraft.network.protocol.game.ClientboundAddEntityPacket packet, CallbackInfo ci) {
        if (packet.getData() == 0 && (packet.getType() == net.minecraft.world.entity.EntityTypes.ARROW
                || packet.getType() == net.minecraft.world.entity.EntityTypes.SPECTRAL_ARROW))
            SkyBlockRunes.unownedArrow(level, packet);
    }

    @Inject(method = "handleHurtAnimation", at = @At("TAIL"))
    private void translex$hurt(ClientboundHurtAnimationPacket packet, CallbackInfo ci) {
        SkyBlockRunes.onHurt(level, packet.id());
    }

    @Unique private LivingEntity translex$healthyTarget;

    @Inject(method = "handleSetEntityData", at = @At(value = "INVOKE", target = ON_CLIENT, shift = At.Shift.AFTER))
    private void translex$beforeHealth(ClientboundSetEntityDataPacket packet, CallbackInfo ci) {
        translex$healthyTarget = SkyBlockRunes.watchingImpact(level) && level.getEntity(packet.id()) instanceof LivingEntity mob
                && mob.getHealth() > 0 ? mob : null;
    }

    @Inject(method = "handleSetEntityData", at = @At("TAIL"))
    private void translex$afterHealth(ClientboundSetEntityDataPacket packet, CallbackInfo ci) {
        var mob = translex$healthyTarget;
        translex$healthyTarget = null;
        if (mob != null && mob.getId() == packet.id() && mob.getHealth() <= 0) SkyBlockRunes.onDeath(level, mob);
    }

    @Inject(method = "handleRemoveEntities", at = @At(value = "INVOKE", target = ON_CLIENT, shift = At.Shift.AFTER))
    private void translex$beforeRemove(ClientboundRemoveEntitiesPacket packet, CallbackInfo ci) {
        if (!SkyBlockRunes.watchingImpact(level)) return;
        var ids = packet.entityIds();
        for (int i = 0; i < ids.size(); ++i) SkyBlockRunes.onRemoval(level, level.getEntity(ids.getInt(i)));
    }

    @Inject(method = "handleSystemChat", at = @At(value = "INVOKE", target = ON_CLIENT, shift = At.Shift.AFTER))
    private void translex$spellMessage(ClientboundSystemChatPacket packet, CallbackInfo ci) {
        SkyBlockRunes.impactMessage(level, packet.content(), packet.overlay());
    }

    @Inject(method = "setActionBarText", at = @At(value = "INVOKE", target = ON_CLIENT, shift = At.Shift.AFTER))
    private void translex$spellBar(ClientboundSetActionBarTextPacket packet, CallbackInfo ci) {
        SkyBlockRunes.impactMessage(level, packet.text(), true);
    }
}
