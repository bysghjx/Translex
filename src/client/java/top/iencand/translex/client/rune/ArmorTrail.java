package top.iencand.translex.client.rune;

import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.phys.Vec3;

/** A short history tied to one actual rune and slot UUID. Never connect positions across equipment swaps. */
final class ArmorTrail {
    private final Vec3[] steps = new Vec3[16];
    private int cursor, stationary;
    private double minX, maxX, minZ, maxZ;
    private final RuneRule effect;
    private final String key;

    ArmorTrail(RuneRule effect, String key) { this.effect = effect; this.key = key; }

    static ArmorTrail update(ArmorTrail previous, RuneRule effect, String key, Vec3 at) {
        return update(previous, effect, key, at, false);
    }

    static ArmorTrail update(ArmorTrail previous, RuneRule effect, String key, Vec3 at, boolean local) {
        if (effect == null) return null;
        if (previous == null || previous.effect != effect || !previous.key.equals(key)) previous = new ArmorTrail(effect, key);
        previous.remember(at, local && !key.isEmpty());
        return previous;
    }

    void remember(Vec3 at) { remember(at, false); }

    // A bound local wearer can still receive old server effects after a jump.
    // Retain only actual samples, never a straight segment between the endpoints.
    private void remember(Vec3 at, boolean retainDeparture) {
        Vec3 previous = steps[(cursor + steps.length - 1) % steps.length];
        if (previous == at || at.equals(previous)) {
            // Age real footsteps out first. Once the entire history is identical, leave it alone.
            if (stationary == steps.length) return;
            stationary++;
        } else {
            stationary = 1;
            if (!retainDeparture && previous != null && previous.distanceToSqr(at) > 16) {
                java.util.Arrays.fill(steps, null);
                cursor = 0;
            }
        }
        steps[cursor] = at;
        // Grow a cheap conservative bound. On wrap, discard stale bounds, never still-live steps.
        if (stationary == steps.length) {
            minX = maxX = at.x;
            minZ = maxZ = at.z;
        } else if (cursor == 0) {
            minX = maxX = at.x;
            minZ = maxZ = at.z;
            for (int i = 1; i < steps.length && steps[i] != null; i++) include(steps[i]);
        } else if (stationary == 1) include(at);
        cursor = (cursor + 1) % steps.length;
    }

    private void include(Vec3 at) {
        minX = Math.min(minX, at.x);
        maxX = Math.max(maxX, at.x);
        minZ = Math.min(minZ, at.z);
        maxZ = Math.max(maxZ, at.z);
    }

    private boolean near(double x, double z) {
        // The widest historical search is chest armor, 1.2 blocks horizontally.
        return x >= minX - 1.21 && x <= maxX + 1.21 && z >= minZ - 1.21 && z <= maxZ + 1.21;
    }

    double minX() { return minX; }
    double maxX() { return maxX; }
    double minZ() { return minZ; }
    double maxZ() { return maxZ; }

    double modelDistance(Vec3 at, double closest) {
        for (Vec3 point : steps) if (point != null) closest = Math.min(closest, point.distanceToSqr(at));
        return closest;
    }

    boolean nearDecoration(Vec3 at, boolean boots) {
        double radius = boots ? .9 : 1.45;
        if (at.x < minX - radius || at.x > maxX + radius || at.z < minZ - radius || at.z > maxZ + radius) return false;
        double maxY = boots ? .62 : 2.55;
        double r2 = radius * radius;
        for (Vec3 foot : steps) {
            if (foot == null) continue;
            double dy = at.y - foot.y;
            if (dy < -.10 || dy > maxY) continue;
            double dx = at.x - foot.x, dz = at.z - foot.z;
            if (dx * dx + dz * dz <= r2) return true;
        }
        return false;
    }

    boolean nearBloom(Vec3 at) {
        if (at.x < minX - 1.65 || at.x > maxX + 1.65 || at.z < minZ - 1.65 || at.z > maxZ + 1.65) return false;
        for (var foot : steps) if (foot != null && BloomingFlowers.near(foot, at)) return true;
        return false;
    }

    boolean stripeAt(ClientboundLevelParticlesPacket packet, boolean self) {
        return near(packet.x(), packet.z()) && RainbowCarpet.atStep(packet, self, steps);
    }

    boolean nearCenter(Vec3 feet) {
        if (!near(feet.x, feet.z)) return false;
        for (Vec3 p : steps) {
            if (p == null || Math.abs(feet.y - p.y) > .32) continue;
            double dx = p.x - feet.x, dz = p.z - feet.z;
            if (dx * dx + dz * dz <= .25 * .25) return true;
        }
        return false;
    }

    boolean matches(ClientboundLevelParticlesPacket packet, boolean self) {
        if (effect == RuneEffect.RAINBOW_CARPET) return RainbowCarpet.signature(packet) && stripeAt(packet, self);
        return effect.matches(packet.particle()) && matchesGeometry(packet);
    }

    /** Geometry-only historical check for callers that already verified effect.matches(packet.particle()). */
    boolean matchesGeometry(ClientboundLevelParticlesPacket packet) {
        if (effect == RuneEffect.BLOOMING) {
            if (packet.x() < minX - 1.66 || packet.x() > maxX + 1.66 || packet.z() < minZ - 1.66 || packet.z() > maxZ + 1.66)
                return false;
        } else if (!near(packet.x(), packet.z())) return false;
        // Only follow narrow emissions at earlier positions. Use a tighter envelope than the live one.
        if (packet.count() > 12 || packet.count() > 0 && (Math.abs(packet.xDist()) > .5f
                || Math.abs(packet.yDist()) > .5f || Math.abs(packet.zDist()) > .5f)) return false;
        var origin = effect == RuneEffect.SNOWRIDER ? RuneEffect.Trigger.FEET : effect.trigger();
        for (Vec3 pos : steps) {
            if (pos == null) continue;
            double dx = packet.x() - pos.x, dz = packet.z() - pos.z, dy = packet.y() - pos.y;
            double r2 = dx * dx + dz * dz;
            if (effect == RuneEffect.BLOOMING && RuneGeometry.bloomingPoint(packet, dy, r2)) return true;
            if (switch (origin) {
                case FEET -> dy >= -.20 && dy <= .60 && r2 <= .85 * .85;
                case CHEST -> dy >= -.10 && dy <= 2.35 && r2 <= 1.20 * 1.20;
                case HEAD -> dy >= 1.4 && dy <= 3.2 && r2 <= 1.0;
                default -> false;
            }) return true;
        }
        return false;
    }
}
