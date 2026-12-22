package top.iencand.translex.client.rune;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/** A prepared, indexed view of one recording. The raw sample stays intact for later editing. */
final class RunePattern implements RunePlayback {
    private static final class Frame {
        final List<RuneClip.Emission> particles = new ArrayList<>();
        final List<RuneClip.Model> models = new ArrayList<>();
        Vec3 source;
        float yaw;
        boolean hasYaw;
        boolean empty() { return particles.isEmpty() && models.isEmpty(); }
    }

    private final RunePart part;
    final RuneMotion.Track motion;
    private final Frame[] frames;
    private final int first;
    final int duration;

    RunePattern(RunePart part, RuneClip clip) {
        this.part = part;
        motion = clip.motion.isEmpty() || part != RunePart.HELMET && part != RunePart.CHEST && part != RunePart.BOOTS
                ? null : new RuneMotion.Track(clip);
        frames = new Frame[clip.ticks];
        for (int t = 0; t < frames.length; t++) {
            Frame frame = frames[t] = new Frame();
            if (t < clip.facing.size()) {
                frame.hasYaw = true;
                frame.yaw = clip.facing.get(t);
                if (part == RunePart.HELMET && motion != null) frame.yaw += motion.samples.get(t).headYaw();
            }
        }
        var cues = clip.cues.stream().filter(c -> c.slot().equals(part.options.key())).toList();
        boolean projectile = part == RunePart.BOW || part == RunePart.AXE;
        boolean event = projectile || part == RunePart.FARMING || part == RunePart.WEAPON;
        int start = 0, end = frames.length;
        if (event && !cues.isEmpty()) {
            start = Math.max(0, cues.getFirst().tick() - 2);
            end = Math.min(end, cues.getFirst().tick() + (projectile ? 45 : 32));
            for (var cue : cues) {
                if (cue.tick() >= end) break;
                frames[cue.tick()].source = cue.offset();
            }
            Vec3 source = cues.getFirst().offset();
            for (var f : frames) {
                if (f.source == null) f.source = source;
                else source = f.source;
            }
        }
        for (var p : clip.particles) {
            if (p.tick >= start && p.tick < end && p.playable() && reusable(p.type) && close(p.offset, frames[p.tick].source))
                frames[p.tick].particles.add(p);
        }
        for (var m : clip.models) {
            if (m.tick() >= start && m.tick() < end && close(m.offset(), frames[m.tick()].source))
                frames[m.tick()].models.add(m);
        }
        while (start < end && frames[start].empty()) start++;
        while (end > start && frames[end - 1].empty()) end--;
        if (start == end) throw new IllegalArgumentException("No effects near selected slot or event");
        if (event && cues.isEmpty()) {
            // Legacy recordings have no event markers. Place the first burst at the new victim or tool.
            Vec3 origin = centroid(frames[start]);
            for (int i = start; i < end; i++) {
                if (projectile && !frames[i].empty()) origin = centroid(frames[i]);
                frames[i].source = origin;
            }
        }
        first = start;
        // Avoid turning an isolated sparkle into twenty bursts per second.
        duration = Math.max(event ? 1 : 8, end - start);
    }

    private static boolean reusable(String type) {
        return switch (type) {
            case "minecraft:damage_indicator", "minecraft:sweep_attack", "minecraft:fishing",
                    "minecraft:explosion_emitter", "minecraft:elder_guardian" -> false;
            default -> true;
        };
    }

    private boolean close(Vec3 p, Vec3 source) {
        if (source != null) return p.distanceToSqr(source) <= 3.25 * 3.25;
        return switch (part) {
            case HELMET -> p.horizontalDistanceSqr() <= 4 && p.y >= 1.35 && p.y < 4.6;
            case CHEST -> p.horizontalDistanceSqr() <= 3.25 * 3.25 && p.y > -0.85 && p.y < 4.5;
            case BOOTS -> p.horizontalDistanceSqr() <= 6.25 && p.y >= -0.9 && p.y < 1.15;
            default -> true;
        };
    }

    private static Vec3 centroid(Frame f) {
        Vec3 sum = Vec3.ZERO;
        for (var p : f.particles) sum = sum.add(p.offset);
        for (var m : f.models) sum = sum.add(m.offset());
        return sum.scale(1.0 / (f.particles.size() + f.models.size()));
    }

    @Override public int duration() { return duration; }
    @Override public RuneMotion.Track motion() { return motion; }

    @Override public void render(int age, Vec3 at, float yaw, LocalRuneParticles out, LocalRuneModels models, RandomGenerator rng) {
        int index = first + Math.floorMod(age, duration);
        draw(index, at, yaw, out, models, rng);
    }

    @Override public void wear(int age, RuneMotion.Clock clock, int originalTick, Vec3 at, float yaw,
              LocalRuneParticles out, LocalRuneModels models, RandomGenerator rng) {
        if (motion == null) {
            render(age, at, yaw, out, models, rng);
            return;
        }
        int index = originalTick >= 0 ? originalTick % frames.length : motion.frame(clock);
        if (index == -1) {
            // Missing actions keep the old behavior. In particular, a walking-only boot trail
            // must not appear while standing still, and an old recording remains playable.
            if (part != RunePart.BOOTS || clock.action.moving()) render(age, at, yaw, out, models, rng);
        } else if (index >= 0) {
            var sample = motion.samples.get(index);
            if (originalTick < 0 && part == RunePart.HELMET) {
                boolean crouched = clock.action == RuneMotion.Action.CROUCH || clock.action == RuneMotion.Action.SNEAK;
                if (crouched != sample.crouching()) at = at.add(0, crouched ? -.3 : .3, 0);
            }
            draw(index, at, yaw, out, models, rng);
        }
    }

    private void draw(int index, Vec3 at, float yaw, LocalRuneParticles out, LocalRuneModels models, RandomGenerator rng) {
        if (index >= frames.length) return;
        Frame frame = frames[index];
        float turn = frame.hasYaw && (part == RunePart.CHEST || part == RunePart.HELMET || part == RunePart.BOOTS)
                ? yaw - frame.yaw : 0;
        float rotation = (float) -Math.toRadians(turn);
        Vec3 anchor = frame.source == null ? at : at.subtract(frame.source.yRot(rotation));
        for (var emission : frame.particles) {
            if (out.remaining() <= 0) break;
            emission.play(anchor, rng, out, rotation);
        }
        for (var m : frame.models) models.recorded(m, anchor.add(m.offset().yRot(rotation)), turn);
    }
}
