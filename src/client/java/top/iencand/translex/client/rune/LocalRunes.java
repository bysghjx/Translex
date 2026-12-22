package top.iencand.translex.client.rune;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.List;

/** The same emitters drive actual equipment and short, unsaved try-ons. */
final class LocalRunes {
    static final int PREVIEW_TICKS = 160;
    private static final int MAX_BURSTS = 8;
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private record Burst(String look, Vec3 origin, int start) {}
    private record RecordedBurst(RunePlayback pattern, Vec3 origin, int start) {}
    private record Preview(RunePart part, String look, int start) {}
    private final ArrayDeque<Burst> bursts = new ArrayDeque<>();
    private final ArrayDeque<RecordedBurst> recordedBursts = new ArrayDeque<>();
    private final LocalRuneParticles particles;
    final LocalRuneModels models = new LocalRuneModels();
    private final ClientLevel level;
    private Preview preview;
    // This key cannot be saved as a binding. Each editor owns only its own mannequin's draft.
    static final String DRAFT = "saved.@draft";
    private RuneDesign draft;
    private RuneClip clip;
    private int playTick, particleCursor, modelCursor;
    private final java.util.Random playbackRandom = new java.util.Random();
    private final RuneMotion.Clock motionClock = new RuneMotion.Clock();
    private final Layers headLooks = new Layers(), chestLooks = new Layers(), bootLooks = new Layers();
    private int originalTick = -1;
    private Vec3 lastFeet;
    private final BootMotion strides = new BootMotion();
    private boolean newBootPath;
    private float replayTurn;
    private int tick;

    /** Styles change on equipment/config edits, much less often than the emitter ticks. */
    private static final class Layers {
        private String last = "off";
        private List<String> parts = List.of();

        List<String> read(String value) {
            if (!last.equals(value)) {
                last = value;
                parts = RunePart.layers(value);
            }
            return parts;
        }
    }

    LocalRunes(ClientLevel level) {
        this.level = level;
        particles = new LocalRuneParticles(level::addParticle);
    }

    LocalRunes(LocalRuneParticles.Sink previewSink) {
        level = null;
        particles = new LocalRuneParticles(previewSink);
    }

    void draft(RuneDesign design) {
        if (level != null) throw new IllegalStateException("Drafts require an isolated preview");
        draft = design;
    }

    private RunePlayback playback(String look) {
        return DRAFT.equals(look) ? draft : RuneLibrary.ready(look);
    }

    /** A long design must finish in the preview before a synthetic repeat can evict it. */
    int previewInterval(String stack, int minimum) {
        if (!stack.contains("saved.")) return minimum;
        for (String layer : RunePart.layers(stack)) {
            if (layer.startsWith("saved.") && playback(layer) instanceof RuneDesign design)
                minimum = Math.max(minimum, design.duration());
        }
        return minimum;
    }

    boolean previewing() { return preview != null || clip != null; }
    int emitted() { return LocalRuneParticles.LIMIT - particles.remaining(); }
    Vec3 lastBootPosition(Player player) { return lastFeet == null ? player.position() : lastFeet; }

    void replay(RuneClip recording) {
        replay(recording, 0);
    }

    void replay(RuneClip recording, float turn) {
        clear();
        replayTurn = turn;
        clip = recording;
        particleCursor = modelCursor = playTick = 0;
        playbackRandom.setSeed(0x72756e65);
    }

    void preview(RunePart part, String look) {
        clear();
        preview = new Preview(part, look, tick + 1);
    }

    void skipReplayTo(int tick) {
        if (clip == null || level != null || tick <= playTick) return;
        playTick = tick;
        while (particleCursor < clip.particles.size() && clip.particles.get(particleCursor).tick < tick) particleCursor++;
        while (modelCursor < clip.models.size() && clip.models.get(modelCursor).tick() < tick) modelCursor++;
    }

    void clear() {
        motionClock.reset();
        strides.reset();
        newBootPath = false;
        lastFeet = null;
        originalTick = -1;
        preview = null;
        clip = null;
        bursts.clear();
        recordedBursts.clear();
        models.clear();
    }

    void resetBootPath() {
        newBootPath = true;
        models.clearFlowers();
        strides.reset();
    }

    void landAt(Vec3 correctedFeet) {
        // Vanilla can still run movement after applying a correction in this same tick.
        // Keep that first stride, using the exact landing as the new origin.
        strides.reset();
        models.resetFlowerStride();
        lastFeet = correctedFeet;
        newBootPath = false;
        motionClock.reset();
    }

    void tick(Player player, String helmet, String chest, String boots) {
        tick(player, helmet, chest, boots, -1);
    }

    void tick(Player player, String helmet, String chest, String boots, int recordedFrame) {
        tick++;
        originalTick = recordedFrame;
        Vec3 feet = player.position();
        // Use consecutive client samples even if another mod rewrites vanilla interpolation positions.
        Vec3 motion = feet.subtract(lastFeet == null ? player.oldPosition() : lastFeet);
        lastFeet = feet;
        if (clip != null) {
            if (playTick < clip.ticks) {
                particles.begin(playTick);
                if (level == null) playbackRandom.setSeed(0x72756e65L + playTick);
                while (particleCursor < clip.particles.size() && clip.particles.get(particleCursor).tick == playTick) {
                    clip.particles.get(particleCursor++).play(feet, playbackRandom, particles, (float)-Math.toRadians(replayTurn));
                }
                int start = modelCursor;
                while (modelCursor < clip.models.size() && clip.models.get(modelCursor).tick() == playTick) modelCursor++;
                models.replay(clip.models.subList(start, modelCursor), replayTurn);
                playTick++;
                return;
            }
            clear();
        }
        int age = preview == null ? -1 : tick - preview.start;
        if (age >= PREVIEW_TICKS) clear();
        particles.begin(preview == null ? tick : age);
        if (preview != null) {
            String look = preview.look;
            helmet = preview.part == RunePart.HELMET ? look : "off";
            chest = preview.part == RunePart.CHEST ? look : "off";
            boots = preview.part == RunePart.BOOTS ? look : "off";
            if (preview.part == RunePart.BOOTS) {
                // Show a walking trail even when standing still. No input or player movement is synthesized.
                Vec3 across = across(player);
                feet = feet.add(across.cross(UP).scale(3.5)).add(across.scale(2.3 - (age % 27) * 0.18));
                motion = across.scale(-0.18);
            }
        }
        if (motion.lengthSqr() > 16) motionClock.reset();
        motionClock.advance(RuneMotion.Sample.capture(player, motion));
        var heads = headLooks.read(helmet);
        var torsos = chestLooks.read(chest);
        var shoes = bootLooks.read(boots);
        boolean world = level != null && preview == null;
        boolean input = world && player instanceof LocalPlayer p && p.input.getMoveVector().lengthSquared() > 0;
        Vec3 bootMotion = newBootPath && world ? Vec3.ZERO : motion;
        if (world && bootMotion.lengthSqr() > 16) {
            models.resetFlowerStride();
            strides.reset();
            bootMotion = Vec3.ZERO;
        }
        newBootPath = false;
        boolean moving = strides.moving(bootMotion, input);
        models.tick(tick, feet, bootMotion, torsos, shoes, moving, !world || player.onGround(), world ? level : null);
        if (preview != null) sample(player, age);
        int waiting = recordedBursts.size() + bursts.size();
        for (var it = recordedBursts.iterator(); it.hasNext();) {
            var effect = it.next();
            int held = particles.reserve(--waiting);
            int elapsed = tick - effect.start;
            if (elapsed >= effect.pattern.duration()) it.remove();
            else if (elapsed >= 0) effect.pattern.render(elapsed, effect.origin, 0, particles, models, playbackRandom);
            particles.release(held);
        }
        for (var it = bursts.iterator(); it.hasNext();) {
            var burst = it.next();
            int held = particles.reserve(--waiting);
            int elapsed = tick - burst.start;
            // Already-triggered effects belong to the hit, including after a hotbar switch.
            if (elapsed >= 18) it.remove();
            else if (elapsed == 0) {
                killEffect(burst.look, burst.origin);
                if (!timed(burst.look)) it.remove();
            }
            else if (elapsed > 0) particles.afterKill(burst.look, burst.origin, player.position().add(0, 1.08, 0), elapsed);
            particles.release(held);
        }
        int total = heads.size() + torsos.size() + shoes.size();
        for (int k = 0; k < total; k++) {
            int index = (k + tick) % total;
            int held = particles.reserve(total - k - 1);
            if (index < heads.size()) {
                String look = heads.get(index);
                Vec3 top = feet.add(0, player.getBbHeight() + 0.12, 0);
                if (look.startsWith("lobby_")) LobbyLooks.draw(look, particles, top, player.getYHeadRot(), tick);
                else if (!recorded(look, feet, player.getYHeadRot(), age)) particles.helmet(look, top, player.getYHeadRot());
            } else if (index < heads.size() + torsos.size()) {
                String look = torsos.get(index - heads.size());
                if ("snowrider".equals(look)) {
                    models.snow.update(tick, feet, motion, preview != null || level == null, player.getYRot());
                    for (var pose : models.snow.poses(feet, 0)) particles.snow(pose);
                } else if (look.startsWith("lobby_")) LobbyLooks.draw(look, particles, feet, player.getYRot(), tick);
                else if (!recorded(look, feet, player.getYRot(), age)) particles.chest(look, feet, player.getYRot());
            } else {
                String look = shoes.get(index - heads.size() - torsos.size());
                if (look.startsWith("saved.")) {
                    var style = playback(look);
                    if (style != null && (moving || style.motion() != null))
                        style.wear(playbackAge(age), motionClock, originalTick, feet, player.getYRot(), particles, models, playbackRandom);
                } else if (moving) particles.boots(look, feet, bootMotion, player.getYRot());
            }
            particles.release(held);
        }
    }

    private int playbackAge(int age) {
        return age >= 0 ? age : draft != null && originalTick >= 0 ? originalTick : tick;
    }

    private boolean recorded(String look, Vec3 at, float yaw, int age) {
        if (!look.startsWith("saved.")) return false;
        var style = playback(look);
        if (style != null) style.wear(playbackAge(age), motionClock, originalTick, at, yaw, particles, models, playbackRandom);
        return true;
    }

    private boolean burst(String look, Vec3 at) {
        if (!look.startsWith("saved.")) return false;
        var style = playback(look);
        if (style != null) {
            if (recordedBursts.size() >= MAX_BURSTS) recordedBursts.removeFirst();
            recordedBursts.addLast(new RecordedBurst(style, at, preview == null ? tick + 1 : tick));
        }
        return true;
    }

    private static Vec3 across(Player player) {
        double angle = Math.toRadians(player.getYRot());
        return new Vec3(Math.cos(angle), 0, Math.sin(angle));
    }

    private void sample(Player player, int age) {
        var part = preview.part;
        if (part == RunePart.HELMET || part == RunePart.CHEST || part == RunePart.BOOTS) return;
        Vec3 across = across(player);
        Vec3 center = player.position().add(across.cross(UP).scale(4.25));
        String look = preview.look;
        int step = age % 32;
        switch (part) {
            case BOW -> {
                if (step < 16) {
                    Vec3 a = flight(center, across, step);
                    Vec3 b = flight(center, across, step + 1);
                    arrow(look, a, b, step);
                    models.arrowTip(a, b);
                }
            }
            case WEAPON -> {
                if (step == 0) {
                    Vec3 at = center.add(0, 0.86, 0);
                    if (look.equals("soultwist")) at = at.add(across.scale(2.12));
                    kill(look, at);
                }
            }
            case AXE -> {
                if (step < 16) {
                    Vec3 a = flight(center, across, step);
                    Vec3 b = flight(center, across, step + 1);
                    axe(look, a, b, step);
                    models.axeTip(a, b);
                } else if (step == 16) tool(look, flight(center, across, step));
            }
            case FARMING -> {
                if (step <= 18 && step % 3 == 0) tool(look, center.add(across.scale(1.8 - 0.2 * step)).add(0, 0.24, 0));
            }
        }
    }

    private static Vec3 flight(Vec3 center, Vec3 across, int step) {
        return center.add(across.scale(2.56 - 0.32 * step)).add(0, 1.08 + 0.48 * Math.sin(Math.PI * step / 16), 0);
    }

    void arrow(String stack, Vec3 from, Vec3 to) {
        arrow(stack, from, to, preview == null ? tick : tick - preview.start);
    }

    void arrow(String stack, Vec3 from, Vec3 to, int age) {
        for (String look : RunePart.layers(stack)) {
            if (!recorded(look, to, 0, age)) arrowEffect(look, from, to);
        }
    }

    private void arrowEffect(String look, Vec3 from, Vec3 to) {
        particles.arrow(look, from, to);
        if ("golden".equals(look) && tick % 2 == 0 && from.distanceToSqr(to) <= 100) {
            models.gold(from.lerp(to, 0.5));
        }
    }

    void axe(String stack, Vec3 from, Vec3 to) {
        axe(stack, from, to, preview == null ? -1 : tick - preview.start);
    }

    void axe(String stack, Vec3 from, Vec3 to, int flightAge) {
        for (String look : RunePart.layers(stack)) {
            if (!recorded(look, to, 0, flightAge)) axeEffect(look, from, to);
        }
    }

    private void axeEffect(String look, Vec3 from, Vec3 to) {
        particles.axe(look, from, to);
        if ("soul_slice".equals(look) && tick % 3 == 0) models.skull(from);
    }

    void tool(String stack, Vec3 center) {
        for (String look : RunePart.layers(stack)) {
            if (!burst(look, center)) toolEffect(look, center);
        }
    }

    private void toolEffect(String look, Vec3 center) {
        particles.tool(look, center);
        if ("soul_slice".equals(look)) models.skull(center);
    }

    void kill(String stack, Vec3 at) {
        for (String look : RunePart.layers(stack)) {
            if (burst(look, at)) continue;
            if (bursts.size() >= MAX_BURSTS) bursts.removeFirst();
            bursts.addLast(new Burst(look, at, preview == null ? tick + 1 : tick));
        }
    }

    private static boolean timed(String look) {
        return switch (look) {
            case "spirit", "soultwist", "lightning", "heartsplosion" -> true;
            default -> false;
        };
    }

    private void killEffect(String look, Vec3 at) {
        particles.kill(look, at);
        switch (look) {
            case "explosifall" -> models.petals(at);
            case "music", "bark_tunes", "meow_music" -> {
                var sound = switch (look) {
                    case "bark_tunes" -> SoundEvents.WOLF_AMBIENT_BABY.value();
                    case "meow_music" -> SoundEvents.CAT_AMBIENT_BABY.value();
                    default -> SoundEvents.NOTE_BLOCK_HARP.value();
                };
                if (level != null) level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.PLAYERS, 0.45f, 1.0f, false);
            }
        }
    }
}
