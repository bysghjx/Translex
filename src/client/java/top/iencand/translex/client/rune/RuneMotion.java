package top.iencand.translex.client.rune;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;

/** Per-tick relative motion. No player identity or world coordinates are stored. */
final class RuneMotion {
    private RuneMotion() {}

    enum Action {
        IDLE, WALK, SPRINT, CROUCH, SNEAK, RISE, FALL, SPRINT_RISE, SPRINT_FALL, LAND;

        boolean air() { return this == RISE || this == FALL || this == SPRINT_RISE || this == SPRINT_FALL; }
        boolean moving() { return this == WALK || this == SPRINT || this == SNEAK; }
    }

    record Sample(float dx, float dy, float dz, boolean grounded, boolean crouching, boolean sprinting,
                  float pitch, float headYaw, float bodyYaw, float stride, float strideSpeed) {
        Sample(float dx, float dy, float dz, boolean grounded, boolean crouching, boolean sprinting,
               float pitch, float headYaw) {
            this(dx, dy, dz, grounded, crouching, sprinting, pitch, headYaw, 0, 0, 0);
        }

        Sample {
            if (!(dx * dx + dy * dy + dz * dz <= 16.01f) || !(Math.abs(pitch) <= 90) || !(Math.abs(headYaw) <= 180)
                    || !(Math.abs(bodyYaw) <= 180) || !(Math.abs(stride) <= 1.0e7f) || !(strideSpeed >= 0 && strideSpeed <= 4))
                throw new IllegalArgumentException("Invalid relative motion");
        }

        static Sample capture(Player player, Vec3 delta) {
            if (!(delta.lengthSqr() <= 16)) delta = Vec3.ZERO; // Never encode teleports.
            float pitch = player.getXRot();
            float turn = Mth.wrapDegrees(player.getYHeadRot() - player.getYRot());
            float torso = Mth.wrapDegrees(player.yBodyRot - player.getYRot());
            float stride = player.walkAnimation.position(), speed = player.walkAnimation.speed();
            return new Sample((float)delta.x, (float)delta.y, (float)delta.z, player.onGround(),
                    player.isCrouching() || player.isShiftKeyDown(), player.isSprinting(),
                    Float.isFinite(pitch) ? Math.clamp(pitch, -90, 90) : 0, Float.isFinite(turn) ? turn : 0,
                    Float.isFinite(torso) ? torso : 0, Math.abs(stride) <= 1.0e7f ? stride : 0,
                    Float.isFinite(speed) ? Math.clamp(speed, 0, 4) : 0);
        }

        Vec3 delta() { return new Vec3(dx, dy, dz); }

        Action action(Action previous) {
            // A remote player can lack a ground update while standing still. Require actual vertical
            // motion to enter an airborne phase, then keep the apex until descent begins.
            if (!grounded && (Math.abs(dy) > .002f || previous != null && previous.air())) {
                boolean rising = dy > .002f || Math.abs(dy) <= .002f && (previous == Action.RISE || previous == Action.SPRINT_RISE);
                return sprinting ? rising ? Action.SPRINT_RISE : Action.SPRINT_FALL : rising ? Action.RISE : Action.FALL;
            }
            if (previous != null && previous.air()) return Action.LAND;
            boolean moving = dx * dx + dz * dz >= .0004f;
            if (crouching) return moving ? Action.SNEAK : Action.CROUCH;
            if (!moving) return Action.IDLE;
            return sprinting ? Action.SPRINT : Action.WALK;
        }
    }

    /** One clock per wearer, shared by all of their effect layers. */
    static final class Clock {
        Action action;
        int elapsed;

        void reset() { action = null; elapsed = 0; }

        void advance(Sample sample) {
            Action next = sample.action(action);
            elapsed = action == next ? elapsed + 1 : 0;
            action = next;
        }
    }

    /** Preserve quiet frames too. A recorded pause while crouching must stay quiet on the wearer. */
    static final class Track {
        final List<Sample> samples;
        private final List<Float> facing;
        private final int[][] byAction = new int[Action.values().length][];
        final float maxLift;

        Track(RuneClip clip) {
            samples = List.copyOf(clip.motion);
            facing = List.copyOf(clip.facing);
            int[] sizes = new int[byAction.length];
            for (int i = 0; i < byAction.length; i++) byAction[i] = new int[samples.size()];
            Action previous = null;
            float lift = 0, peak = 0;
            for (int t = 0; t < samples.size(); t++) {
                Sample sample = samples.get(t);
                previous = sample.action(previous);
                int key = previous.ordinal();
                byAction[key][sizes[key]++] = t;
                lift = sample.grounded ? 0 : Math.clamp(lift + sample.dy, 0f, 3f);
                peak = Math.max(peak, lift);
            }
            for (int i = 0; i < byAction.length; i++) byAction[i] = Arrays.copyOf(byAction[i], sizes[i]);
            maxLift = peak;
        }

        float facing(int t) { return t < facing.size() ? facing.get(t) : 0; }
        boolean has(Action action) { return byAction[action.ordinal()].length > 0; }

        private Action fallback(Action action) {
            return switch (action) {
                case SNEAK -> has(Action.CROUCH) ? Action.CROUCH : Action.WALK;
                case CROUCH -> Action.IDLE;
                case SPRINT -> Action.WALK;
                case WALK -> Action.SPRINT;
                case SPRINT_RISE -> Action.RISE;
                case SPRINT_FALL -> Action.FALL;
                case RISE -> Action.SPRINT_RISE;
                case FALL -> Action.SPRINT_FALL;
                default -> action;
            };
        }

        // -1 = no matching action (use the legacy loop), -2 = intentional silence.
        int frame(Clock clock) {
            Action action = clock.action;
            if (action == null) return -1;
            int[] sequence = byAction[(has(action) ? action : fallback(action)).ordinal()];
            if (sequence.length == 0) return -1;
            int i = clock.elapsed;
            if (!action.air() && action != Action.LAND) i %= Math.max(8, sequence.length);
            return i < sequence.length ? sequence[i] : -2;
        }
    }
}
