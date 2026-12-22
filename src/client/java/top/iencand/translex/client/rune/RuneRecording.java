package top.iencand.translex.client.rune;

import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.TranslexClient;
import top.iencand.translex.client.keybinding.ModKeybindings;

import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;

/** Explicit local recording of decoded visual events. The recorder only holds a player reference while active. */
final class RuneRecording {
    enum Mode {
        SELF("self"), TARGET("target"), OTHERS("others"), PLAYER("player");
        final String key;
        Mode(String key) { this.key = key; }
    }

    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.FEET, EquipmentSlot.MAINHAND};
    private static RuneRecording active;
    private static RuneClip last;

    private final FabricClientCommandSource source;
    private final Player target;
    private final RuneClip clip;
    private final RuneFocus focus;
    private int rejectedPackets, rejectedPoints, rejectedModels;
    private boolean rejectedPoint;
    private final boolean lobby;
    private final RunePart destination;
    private final RuneBindings.Equipped destinationItem;
    private final String name;
    private AbstractArrow arrow;
    private RunePart impactPart;
    private Vec3 impact;
    private int impactUntil;
    private final long start = System.nanoTime();
    private ClientboundLevelParticlesPacket packetInProgress;
    private Vec3 packetAnchor;
    private Vec3 previousPosition;
    private RuneClip.Emission emission;

    private RuneRecording(FabricClientCommandSource source, Player target, Mode mode, boolean lobby,
                          RunePart destination, String name) {
        this.source = source;
        this.target = target;
        this.lobby = lobby;
        this.destination = destination;
        // A wardrobe or hotbar change during the capture must never redirect its saved appearance.
        destinationItem = destination == null ? null : RuneBindings.current(destination);
        this.name = name;
        focus = mode == Mode.TARGET ? new RuneFocus(target, destination, lobby, Minecraft.getInstance()) : null;
        clip = new RuneClip(mode != Mode.SELF);
        clip.targeted = focus != null;
        gear();
    }

    static void reset() {
        active = null;
        last = null;
    }

    static int start(FabricClientCommandSource source, Mode mode, boolean lobby, RunePart destination, String name) {
        return start(source, mode, lobby, destination, name, null);
    }

    static int start(FabricClientCommandSource source, Mode mode, boolean lobby, RunePart destination,
                     String name, String playerName) {
        var client = Minecraft.getInstance();
        // 在 Hypixel 非 SkyBlock 大厅自动切到大厅录制模式，不再强制多输入 lobby。
        if (!lobby && !SkyBlockRunes.inSkyBlock(client) && SkyBlockRunes.onHypixel(client)) lobby = true;
        if (!(lobby ? SkyBlockRunes.onHypixel(client) : SkyBlockRunes.inSkyBlock(client)))
            return fail(source, lobby ? "need_hypixel" : "need_skyblock");
        if (active != null) return fail(source, "record_busy");
        if (destination != null) {
            if (!RuneLibrary.validName(name)) return fail(source, "name_invalid");
            if (RuneLibrary.has(destination, RuneLibrary.id(destination, name))) return fail(source, "name_taken");
        }
        Player player = client.player;
        if (mode == Mode.TARGET) {
            player = RuneFocus.pick(client);
            if (player == null) return fail(source, "target_miss");
        } else if (mode == Mode.OTHERS) {
            // 排除 Hypixel UUID v2 NPC 假人，并将最近玩家搜索半径放宽至 12 格与准星模式对齐。
            player = client.level.players().stream().filter(p -> p != client.player && !RuneFocus.isNpc(p)
                            && !p.isSpectator() && !p.isInvisible() && !p.isInvisibleTo(client.player)
                            && p.isAlive() && p.distanceToSqr(client.player) <= 12 * 12)
                    .min(Comparator.comparingDouble(p -> p.distanceToSqr(client.player))).orElse(null);
            if (player == null) return fail(source, "record_no_player");
        } else if (mode == Mode.PLAYER) {
            String wanted = playerName == null ? "" : playerName.strip();
            player = wanted.isEmpty() ? null : client.level.players().stream()
                    .filter(p -> p != client.player && !RuneFocus.isNpc(p) && !p.isSpectator()
                            && !p.isInvisible() && !p.isInvisibleTo(client.player) && p.isAlive()
                            && p.distanceToSqr(client.player) <= 16 * 16
                            && p.getGameProfile().name().equalsIgnoreCase(wanted))
                    .min(Comparator.comparingDouble(p -> p.distanceToSqr(client.player))).orElse(null);
            if (player == null) {
                source.sendError(Component.translatable("translex.runes.record_player_missing", wanted));
                return 0;
            }
        }
        SkyBlockRunes.stopPreview();
        active = new RuneRecording(source, player, mode, lobby, destination, name);
        String targetName = player.getGameProfile().name();
        var feedback = switch (mode) {
            case TARGET -> Component.translatable("translex.runes.target_locked", targetName);
            case OTHERS -> Component.translatable("translex.runes.record_other", targetName);
            case PLAYER -> Component.translatable("translex.runes.record_player", targetName);
            case SELF -> Component.translatable("translex.runes.record_self");
        };
        feedback.append(RuneCommands.link(Component.translatable("translex.runes.record_stop_btn").getString(), "record stop"))
                .append(RuneCommands.link(Component.translatable("translex.runes.record_cancel_btn").getString(), "record cancel"));
        source.sendFeedback(feedback);
        return 1;
    }

    /** 返回 16 格内可见的真实玩家名列表（按距离升序），供 record/capture player 自动补全。 */
    static java.util.List<String> nearbyPlayers() {
        var client = Minecraft.getInstance();
        if (client.player == null || client.level == null) return java.util.List.of();
        return client.level.players().stream()
                .filter(p -> p != client.player && !RuneFocus.isNpc(p) && !p.isSpectator()
                        && !p.isInvisible() && !p.isInvisibleTo(client.player)
                        && p.isAlive() && p.distanceToSqr(client.player) <= 16 * 16)
                .sorted(Comparator.comparingDouble(p -> p.distanceToSqr(client.player)))
                .map(p -> p.getGameProfile().name())
                .filter(n -> n != null && !n.isBlank())
                .distinct()
                .toList();
    }

    static RuneClip last() { return last; }
    static Component actionLabel(RuneMotion.Action action) {
        return Component.translatable("translex.runes.action." + action.name());
    }
    static int replayMotion(FabricClientCommandSource source) {
        var mc = Minecraft.getInstance();
        if (active != null) return fail(source, "record_busy");
        if (last == null) return fail(source, "record_missing");
        if (last.motion.isEmpty()) return fail(source, "motion_missing");
        if (!SkyBlockRunes.onHypixel(mc) && !SkyBlockRunes.inSkyBlock(mc)) return fail(source, "need_hypixel");
        var clip = last;
        mc.schedule(() -> {
            if (mc.player != null && mc.level != null && clip == last)
                mc.gui.setScreen(new RuneReplayScreen(mc, clip));
        });
        return 1;
    }
    static boolean needsEvents() { return active != null && !active.lobby; }
    static boolean tracking(Player player) { return active != null && active.target == player; }

    static void arrow(AbstractArrow arrow) {
        if (active != null && active.arrow == null && arrow.getOwner() == active.target) active.arrow = arrow;
    }

    static void cue(Player player, RunePart part, Vec3 at) {
        if (!tracking(player) || active.clip.cues.size() >= RuneClip.DURATION * 3) return;
        var offset = at.subtract(player.position());
        if (offset.lengthSqr() > 16 * 16) return;
        if (part != RunePart.BOW) {
            // Preserve the first impact in world space while the wearer moves. Only offsets are saved.
            if (active.impact != null && active.impactPart == part) return;
            if (active.destination != null && active.destination != part) return;
            active.impactPart = part;
            active.impact = at;
            active.impactUntil = active.clip.ticks + 32;
        }
        active.clip.cues.add(new RuneClip.Cue(active.clip.ticks, part.options.key(), offset));
    }

    static int stop(FabricClientCommandSource source, boolean discard) {
        if (active == null) return fail(source, "record_idle");
        var recording = active;
        active = null;
        if (discard) source.sendFeedback(Component.translatable("translex.runes.record_cancelled"));
        else recording.finish();
        return 1;
    }

    static int replay(FabricClientCommandSource source) {
        var mc = Minecraft.getInstance();
        if (!SkyBlockRunes.inSkyBlock(mc)) return fail(source, "need_skyblock");
        if (active != null) return fail(source, "record_busy");
        if (last == null) return fail(source, "record_missing");
        SkyBlockRunes.replay(mc, last);
        source.sendFeedback(Component.translatable("translex.runes.record_play", last.ticks));
        return 1;
    }

    private static int fail(FabricClientCommandSource source, String key) {
        source.sendError(Component.translatable("translex.runes." + key));
        return 0;
    }

    private boolean belongs(double x, double y, double z) {
        return focus.owns(x, y, z, arrow, impactPart, clip.ticks < impactUntil ? impact : null);
    }

    // Distinguish a packet hidden before expansion (no actual points) from a packet whose
    // generated points were all rejected. Only the former may be randomized during replay.
    private void closePacket() {
        if (rejectedPoint && emission != null && (emission.points == null || emission.points.isEmpty())
                && !clip.particles.isEmpty() && clip.particles.getLast() == emission) {
            clip.particles.removeLast();
            rejectedPackets++;
        }
        packetInProgress = null;
        emission = null;
        rejectedPoint = false;
    }

    static void observe(net.minecraft.client.multiplayer.ClientLevel level, ClientboundLevelParticlesPacket packet) {
        RuneRecording capture = active;
        if (capture == null || capture.target.level() != level || capture.target.isRemoved()) return;
        capture.closePacket();
        var pos = capture.target.position();
        if (pos.distanceToSqr(packet.x(), packet.y(), packet.z()) > 64) return;
        if (capture.focus != null && (!RuneFocus.narrow(packet) || !capture.belongs(packet.x(), packet.y(), packet.z()))) {
            capture.rejectedPackets++;
            return;
        }
        try {
            capture.emission = capture.clip.particle((System.nanoTime() - capture.start) / 1_000_000L, pos, packet);
            if (capture.emission != null) {
                capture.emission.hidden = false;
                capture.packetInProgress = packet;
                capture.packetAnchor = pos;
            }
        } catch (RuntimeException unsupported) {
            // A modded particle codec must never prevent vanilla packet handling.
            capture.clip.skipped++;
        }
    }

    static void decision(ClientboundLevelParticlesPacket packet, boolean hidden) {
        var capture = active;
        if (capture == null || capture.packetInProgress != packet) return;
        capture.emission.hidden = hidden;
        // Gear packets may change the slot between the stripe and the end-of-tick sample.
        if (!capture.lobby && capture.target == Minecraft.getInstance().player && RainbowCarpet.signature(packet))
            capture.emission.boots = SkyBlockRunes.packetBoots(capture.target);
    }

    static void samplePoint(ClientboundLevelParticlesPacket packet, double x, double y, double z,
                            double vx, double vy, double vz) {
        var capture = active;
        if (capture != null && packet.count() > 0 && capture.packetInProgress == packet) {
            if (capture.focus != null && !capture.belongs(x, y, z)) {
                capture.rejectedPoints++;
                capture.rejectedPoint = true;
                return;
            }
            capture.clip.point(capture.emission, capture.packetAnchor, x, y, z, vx, vy, vz);
        }
    }

    static void shortcut(Minecraft mc) {
        boolean pressed = false;
        while (ModKeybindings.RECORD_RUNE_TARGET.consumeClick()) pressed = true;
        if (!pressed || mc.gui.screen() != null || mc.player == null || mc.getConnection() == null) return;
        if (!(mc.getConnection().getSuggestionsProvider() instanceof FabricClientCommandSource source)) return;
        if (active != null && active.focus != null) stop(source, false);
        else start(source, Mode.TARGET, false, null, null);
    }

    static void tick(Minecraft mc) {
        if (active == null) return;
        if (active.target.level() != mc.level || !(active.lobby ? SkyBlockRunes.onHypixel(mc) : SkyBlockRunes.inSkyBlock(mc))) {
            active = null;
            return;
        }
        if (active.target.isRemoved() || active.target.distanceToSqr(mc.player) > 16 * 16
                || active.focus != null && (!active.target.isAlive() || active.target.isSpectator()
                || active.target.isInvisible() || active.target.isInvisibleTo(mc.player))) {
            if (active.focus != null) active.source.sendFeedback(Component.translatable("translex.runes.target_lost"));
            stop(active.source, false);
            return;
        }
        active.sample(mc);
        if (++active.clip.ticks >= RuneClip.DURATION) stop(active.source, false);
    }

    private void sample(Minecraft mc) {
        closePacket();
        if (focus != null) focus.update(mc, clip.ticks);
        sampleMotion();
        if (impact != null && clip.ticks < impactUntil && clip.ticks != impactUntil - 32) {
            Vec3 relative = impact.subtract(target.position());
            if (relative.lengthSqr() <= 16 * 16 && clip.cues.size() < RuneClip.DURATION * 3)
                clip.cues.add(new RuneClip.Cue(clip.ticks, impactPart.options.key(), relative));
        }
        if (arrow != null && !arrow.isRemoved() && arrow.getDeltaMovement().lengthSqr() > 0.001)
            cue(target, RunePart.BOW, arrow.position());
        if (clip.ticks % 10 == 0) gear();
        var pos = target.position();
        int budget = Math.min(RuneClip.MODELS_PER_TICK, RuneClip.MAX_MODELS - clip.models.size());
        int before = clip.models.size();
        int flowers = !lobby && target == mc.player && (clip.ticks & 1) == 0 ? 8 : 0;
        for (var entity : mc.level.entitiesForRendering()) {
            if (clip.models.size() - before >= budget) {
                clip.skipped++;
                break;
            }
            if (entity.isRemoved() || entity.distanceToSqr(pos) > 64) continue;
            if (flowers > 0 && (clip.flowers == null || clip.flowers.size() < 512)) {
                var material = BloomingFlowers.material(entity);
                if (material != null) {
                    var offset = BloomingFlowers.point(entity).subtract(pos);
                    if (offset.lengthSqr() <= 64) {
                        if (clip.flowers == null) clip.flowers = new java.util.ArrayList<>();
                        clip.flowers.add(new RuneClip.FlowerSample(clip.ticks,
                                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath(),
                                net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(material).getPath(),
                                entity.tickCount, entity.isPassenger(), entity.isNoGravity(), entity.onGround(),
                                SkyBlockRunes.wasHidden(entity), offset));
                        flowers--;
                    }
                }
            }
            var model = RuneModels.model(entity);
            if (model == null) continue;
            if (focus != null && !focus.model(entity, RuneModels.identify(model), arrow, impactPart,
                    clip.ticks < impactUntil ? impact : null)) {
                rejectedModels++;
                continue;
            }
            clip.model(pos, entity, model);
        }
    }

    private void sampleMotion() {
        Vec3 previous = previousPosition != null ? previousPosition : target.oldPosition();
        previousPosition = target.position();
        if (!lobby && target == Minecraft.getInstance().player) {
            if (clip.boots == null) clip.boots = new java.util.ArrayList<>(RuneClip.DURATION);
            clip.boots.add(SkyBlockRunes.bootSample(target));
            if (clip.armor == null) clip.armor = new java.util.ArrayList<>(RuneClip.DURATION);
            clip.armor.add(SkyBlockRunes.armorSample(target));
            var impact = SkyBlockRunes.impactSample(target, clip.motion.size());
            if (impact != null) {
                if (clip.impacts == null) clip.impacts = new java.util.ArrayList<>();
                clip.impacts.add(impact);
            }
        }
        clip.facing.add(net.minecraft.util.Mth.wrapDegrees(target.getYRot()));
        clip.motion.add(RuneMotion.Sample.capture(target, previousPosition.subtract(previous)));
    }

    private void gear() {
        for (var slot : SLOTS) {
            var data = target.getItemBySlot(slot).get(DataComponents.CUSTOM_DATA);
            if (data == null) continue;
            var root = data.copyTag();
            var runes = root.getCompound("ExtraAttributes").orElse(root).getCompoundOrEmpty("runes");
            for (String key : runes.keySet()) {
                int tier = runes.getIntOr(key, 0);
                if (clip.runes.size() < 24 && tier > 0 && tier <= 3 && key.matches("[A-Z0-9_]{1,64}"))
                    clip.runes.add(slot.getName() + "/" + key + "/" + tier);
            }
        }
    }

    private void finish() {
        closePacket();
        if (focus != null) source.sendFeedback(Component.translatable("translex.runes.target_result",
                rejectedPackets, rejectedPoints, rejectedModels));
        if (clip.empty()) {
            if (destination == null && clip.flowers != null && !clip.flowers.isEmpty()) {
                save(clip, source);
                return;
            }
            source.sendFeedback(Component.translatable("translex.runes.record_empty"));
            return;
        }
        if (!clip.particles.isEmpty()) clip.ticks = Math.max(clip.ticks, clip.particles.getLast().tick + 1);
        if (!clip.cues.isEmpty()) clip.ticks = Math.max(clip.ticks, clip.cues.getLast().tick() + 1);
        // A manual stop can arrive after the last packet but before END_CLIENT_TICK.
        while (clip.motion.size() < clip.ticks) sampleMotion();
        last = clip;
        long hidden = clip.particles.stream().filter(p -> Boolean.TRUE.equals(p.hidden)).count();
        source.sendFeedback(Component.translatable("translex.runes.record_summary", clip.particles.size(),
                clip.sampled, clip.models.size(), clip.skipped, hidden));
        var actions = new java.util.LinkedHashSet<RuneMotion.Action>();
        var clock = new RuneMotion.Clock();
        for (var sample : clip.motion) {
            clock.advance(sample);
            actions.add(clock.action);
        }
        if (!actions.isEmpty()) source.sendFeedback(Component.translatable("translex.runes.motion_summary",
                String.join(" · ", actions.stream().map(a -> actionLabel(a).getString()).toList()))
                .append(RuneCommands.link(Component.translatable("translex.runes.motion_replay").getString(), "record replay motion")));
        save(clip, source);
        if (destination != null) RuneCommands.saveRecording(source, destination, name, clip, null, destinationItem);
        else source.sendFeedback(Component.translatable("translex.runes.save_tip")
                .append(RuneCommands.link(Component.translatable("translex.runes.capture_save").getString(), "record save")));
    }

    private static void save(RuneClip snapshot, FabricClientCommandSource source) {
        var mc = Minecraft.getInstance();
        var connection = mc.getConnection();
        var path = FabricLoader.getInstance().getConfigDir().resolve("translex/rune-recordings")
                .resolve("runes-" + NAME.format(LocalDateTime.now()) + ".json");
        Thread.startVirtualThread(() -> {
            try {
                Files.createDirectories(path.getParent());
                Files.writeString(path, snapshot.json(), StandardOpenOption.CREATE_NEW);
                mc.execute(() -> {
                    if (connection == mc.getConnection()) source.sendFeedback(Component.translatable(
                            "translex.runes.record_saved", path.getFileName().toString()).withStyle(style ->
                            style.withClickEvent(new ClickEvent.CopyToClipboard(path.toAbsolutePath().toString()))));
                });
            } catch (Exception e) {
                TranslexClient.LOGGER.warn("Could not save the local rune recording", e);
                mc.execute(() -> {
                    if (connection == mc.getConnection()) fail(source, "record_write_error");
                });
            }
        });
    }
}
