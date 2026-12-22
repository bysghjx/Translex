package top.iencand.translex.client.rune;

import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;

import java.util.LinkedHashSet;
import java.util.Set;

/** A five-second, explicit, local inspection. Never persists packets, coordinates or player identities. */
final class RuneInspection {
    private static RuneInspection current;
    private final ClientLevel level;
    private final FabricClientCommandSource source;
    private final Set<String> runes = new LinkedHashSet<>();
    private final Set<String> models = new LinkedHashSet<>();
    private final Set<String> particles = new LinkedHashSet<>();
    private int ticks;
    private int seen, blocked;

    private RuneInspection(ClientLevel level, FabricClientCommandSource source) {
        this.level = level;
        this.source = source;
    }

    static int start(FabricClientCommandSource source) {
        Minecraft client = Minecraft.getInstance();
        if (!SkyBlockRunes.inSkyBlock(client)) {
            source.sendError(Component.translatable("translex.runes.need_skyblock"));
            return 0;
        }
        current = new RuneInspection(client.level, source);
        source.sendFeedback(Component.translatable("translex.runes.inspecting"));
        return 1;
    }

    static void cancel() { current = null; }

    static void observe(ClientLevel level, ClientboundLevelParticlesPacket packet, boolean hidden) {
        if (current == null || current.level != level) return;
        var player = Minecraft.getInstance().player;
        if (player == null || player.distanceToSqr(packet.x(), packet.y(), packet.z()) > 100) return;
        current.seen++;
        if (hidden) current.blocked++;
        if (current.particles.size() < 24) {
            current.particles.add(BuiltInRegistries.PARTICLE_TYPE.getKey(packet.particle().getType()).toString());
        }
        if (packet.particle() instanceof ItemParticleOption item) {
            current.addModel(item.getItem().get(DataComponents.ITEM_MODEL));
        }
    }

    static void tick(Minecraft mc) {
        if (current == null) return;
        if (mc.level != current.level || !SkyBlockRunes.inSkyBlock(mc)) {
            cancel();
            return;
        }
        if (current.ticks % 4 == 0 && current.models.size() < 12) {
            for (var entity : mc.level.entitiesForRendering()) {
                if (entity.distanceToSqr(mc.player) <= 100) current.addModel(RuneModels.model(entity));
            }
        }
        if (current.ticks == 0 || current.ticks == 99) {
            for (var player : mc.level.players()) {
                if (player.distanceToSqr(mc.player) > 100 || current.runes.size() >= 24) continue;
                for (var slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.FEET, EquipmentSlot.MAINHAND}) {
                    var data = player.getItemBySlot(slot).get(DataComponents.CUSTOM_DATA);
                    if (data == null) continue;
                    var root = data.copyTag();
                    var tag = root.getCompound("ExtraAttributes").orElse(root);
                    for (String id : tag.getCompoundOrEmpty("runes").keySet()) {
                        if (current.runes.size() < 24 && id.matches("[A-Z0-9_]{1,64}")) current.runes.add(id);
                    }
                }
            }
        }
        if (++current.ticks >= 100) {
            current.report("gear", current.runes);
            current.report("models", current.models);
            current.report("particles", current.particles);
            current.source.sendFeedback(Component.translatable("translex.runes.inspect.result",
                    current.seen, current.blocked, current.seen - current.blocked));
            cancel();
        }
    }

    private void addModel(Identifier model) {
        if (models.size() < 12 && RuneRules.cosmetic(model) && model.getPath().length() <= 192) models.add(model.toString());
    }

    private void report(String name, Set<String> ids) {
        String text = ids.isEmpty() ? "—" : String.join(", ", ids);
        source.sendFeedback(Component.translatable("translex.runes.inspect." + name, text)
                .withStyle(style -> style.withClickEvent(new ClickEvent.CopyToClipboard(text))));
    }
}
