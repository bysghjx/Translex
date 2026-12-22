package top.iencand.translex.client.rune;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Grow under a standing wearer. Departing crystals keep their own launch position and size. */
final class SnowriderMotion {
    // The three pack quads measure 31, 23 and 15 model units. One block is 16 units.
    private static final float[] WIDTHS = {31 / 16f, 23 / 16f, 15 / 16f};
    // Estimated client timings. The server does not publish its growth timer.
    static final int MEDIUM_AFTER = 10, LARGE_AFTER = 25, PREVIEW_HOLD = 39;
    static final int LIFTOFF = 8;
    static final int FLIGHT = 26;

    record Pose(int variant, Vec3 center, float yaw, float tilt, float scale) {
        float diameter() { return WIDTHS[variant] * scale; }
        // Rotate in the same order as the item render state so the small glints follow its tips.
        Vec3 rim(int arm) {
            double angle = arm * Math.PI / 4;
            double r = diameter() * ((arm & 1) == 0 ? 0.465 : 0.405);
            double x = Math.cos(angle) * r, z = Math.sin(angle) * r;
            double pitch = Math.toRadians(tilt), turn = Math.toRadians(yaw);
            return center.add(x * Math.cos(turn) + z * Math.cos(pitch) * Math.sin(turn),
                    -z * Math.sin(pitch) + 0.035, -x * Math.sin(turn) + z * Math.cos(pitch) * Math.cos(turn));
        }
    }

    private record Flight(Vec3 origin, Vec3 drift, int shape, int born, int released) {}
    private final ArrayDeque<Flight> flights = new ArrayDeque<>();
    private Vec3 origin;
    private int born, now, nextMoving, nextPreview;

    void clear() {
        origin = null;
        flights.clear();
        nextMoving = nextPreview = 0;
    }

    private static int variant(int age) {
        return age >= LARGE_AFTER ? 0 : age >= MEDIUM_AFTER ? 1 : 2;
    }

    void update(int tick, Vec3 feet, Vec3 motion, boolean preview, float yaw) {
        now = tick;
        if (motion.lengthSqr() > 16) clear();
        while (!flights.isEmpty() && tick - flights.getFirst().released >= FLIGHT) flights.removeFirst();
        if (origin == null) {
            boolean moving = motion.horizontalDistanceSqr() >= .0004 || Math.abs(motion.y) > .02;
            if (moving && tick < nextMoving || preview && tick < nextPreview) return;
            born = tick;
            origin = feet;
            return;
        }
        boolean moved = feet.distanceToSqr(origin) > .17 * .17;
        if (!moved && (!preview || tick - born < PREVIEW_HOLD)) return;
        Vec3 drift;
        if (moved) {
            drift = new Vec3(motion.x, 0, motion.z).normalize().scale(-.18);
        } else {
            // The stationary try-on demonstrates the launch without moving the real player.
            double a = Math.toRadians(yaw);
            drift = new Vec3(Math.cos(a), 0, Math.sin(a)).scale(1.43);
            nextPreview = tick + FLIGHT;
        }
        if (flights.size() == 3) flights.removeFirst();
        flights.addLast(new Flight(origin, drift, variant(tick - born), born, tick));
        nextMoving = tick + 14;
        origin = null;
    }

    List<Pose> poses(Vec3 feet, float partial) {
        var poses = new ArrayList<Pose>(flights.size() + 1);
        if (origin != null) {
            float age = now - born + partial;
            poses.add(new Pose(variant(now - born), feet.add(0, .043, 0), age % 3600 * 3.6f, 0, 1));
        }
        for (var flight : flights) poses.add(flying(flight, partial));
        return poses;
    }

    private Pose flying(Flight flight, float partial) {
        int shape = flight.shape;
        float spin = (now - flight.born + partial) % 3600 * 3.6f;
        float elapsed = now - flight.released + partial;
        float t = Math.clamp((elapsed - LIFTOFF) / (FLIGHT - LIFTOFF), 0, 1);
        float u = Math.clamp(elapsed / 12, 0, 1);
        Vec3 base = flight.origin.add(flight.drift.scale(u * u * (3 - 2 * u)));
        float tilt = (float) (69 * Math.sin(t * Math.PI * 0.65)) * (shape == 1 ? -1 : 1);
        // Keep the lower edge above the ground as the plate starts to bank.
        double lift = 2.55 * t * t + 0.5 * WIDTHS[shape] * Math.abs(Math.sin(Math.toRadians(tilt))) * (1 - t);
        float scale = Math.clamp((FLIGHT - elapsed) / 4, 0, 1);
        return new Pose(shape, base.add(0, 0.043 + lift, 0), spin + 96 * t * t, tilt, scale);
    }

    static float fallbackScale(int variant) { return WIDTHS[variant] / 1.8f; }
}
