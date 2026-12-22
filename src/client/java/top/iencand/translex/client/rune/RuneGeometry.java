package top.iencand.translex.client.rune;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.phys.Vec3;

/** Bounds are in blocks relative to the emitter. Never bridge a teleport or a world change. */
final class RuneGeometry {
    static final double MODEL_RADIUS_SQ = 2.5 * 2.5;

    private RuneGeometry() {}

    static boolean smallEffect(ClientboundLevelParticlesPacket packet) {
        // With count zero, the "distance" fields encode motion or colour, not spatial spread.
        return packet.count() == 0 || (packet.count() > 0 && packet.count() <= 32
                && Math.abs(packet.xDist()) <= 1.25 && Math.abs(packet.yDist()) <= 1.25
                && Math.abs(packet.zDist()) <= 1.25);
    }

    /** Recurring white/orange directed bursts in all four movement captures, including at rest.
     * An armor proximity match alone is insufficient for these exact shapes. An independently
     * tracked model, projectile, tool or kill can still supply its own evidence. */
    static boolean ambiguousDust(ClientboundLevelParticlesPacket p) {
        if (p.count() != 0 || !(p.particle() instanceof DustParticleOptions dust) || dust.getScale() != 1
                || !p.overrideLimiter() || !p.alwaysShow() || p.xDist() != 1
                || p.xMaxSpeed() != 1 || p.yMaxSpeed() != 1 || p.zMaxSpeed() != 1
                || p.randomizationType() != ClientboundLevelParticlesPacket.RandomizationType.DEFAULT) return false;
        var color = dust.getColor();
        if (color.x != 1 || color.y != p.yDist() || color.z != p.zDist()) return false;
        return color.y == 1 && color.z == 1 || color.y == .6f && color.z == 0;
    }

    static boolean armor(RuneRule rune, Vec3 position, Vec3 previous, ClientboundLevelParticlesPacket packet) {
        return armor(rune, position, previous.x, previous.y, previous.z, packet);
    }

    static boolean armor(RuneRule rune, Vec3 position, double oldX, double oldY, double oldZ,
                         ClientboundLevelParticlesPacket packet) {
        if (rune == null) return false;
        return armorNear(rune, position, oldX, oldY, oldZ, packet) && rune.matches(packet.particle());
    }

    /** Geometry-only check for callers that already verified rune.matches(packet.particle()). */
    static boolean armorNear(RuneRule rune, Vec3 position, double oldX, double oldY, double oldZ,
                             ClientboundLevelParticlesPacket packet) {
        if (rune == RuneEffect.BLOOMING && bloomingPoint(packet, packet.y() - position.y,
                (packet.x() - position.x) * (packet.x() - position.x)
                        + (packet.z() - position.z) * (packet.z() - position.z))) return true;
        var origin = rune == RuneEffect.SNOWRIDER ? RuneEffect.Trigger.FEET : rune.trigger();
        return atHeight(origin, packet.x() - position.x, packet.y() - position.y, packet.z() - position.z)
                || (position.distanceToSqr(oldX, oldY, oldZ) <= 9.0
                && atHeight(origin, packet.x() - oldX, packet.y() - oldY, packet.z() - oldZ));
    }

    // Only the flower and green sparkle forms get the extra upper/lower range.
    // Keep other chest effects and ambient dust at their existing bounds.
    static boolean bloomingPoint(ClientboundLevelParticlesPacket packet, double dy, double r2) {
        if (packet.particle() == net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER)
            return dy >= -.10 && dy <= .20 && r2 <= 1;
        return dy >= .05 && dy <= 3.1 && r2 <= 1.65 * 1.65
                && (packet.particle() instanceof net.minecraft.core.particles.ItemParticleOption
                    || packet.particle() instanceof net.minecraft.core.particles.BlockParticleOption)
                && RuneEffect.BLOOMING.matches(packet.particle());
    }

    private static boolean atHeight(RuneEffect.Trigger trigger, double dx, double dy, double dz) {
        double horizontal = dx * dx + dz * dz;
        return switch (trigger) {
            case FEET -> dy >= -0.55 && dy <= 0.8 && horizontal <= 1.25 * 1.25;
            case CHEST -> dy >= -0.10 && dy <= 2.75 && horizontal <= 1.65 * 1.65;
            case HEAD -> dy >= 1.4 && dy <= 3.6 && horizontal <= 1.35 * 1.35;
            default -> false;
        };
    }

    static boolean nearTrail(Vec3 from, Vec3 to, double x, double y, double z) {
        return nearTrail(from, to, x, y, z, .85);
    }

    static boolean nearTrail(Vec3 from, Vec3 to, double x, double y, double z, double radius) {
        // Fast arrows travel multiple blocks per tick. Test the swept segment, not just its endpoints.
        double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
        double lengthSq = dx * dx + dy * dy + dz * dz;
        if (lengthSq < 1.0e-6 || lengthSq > 100) return false;
        double along = Math.clamp(((x - from.x) * dx + (y - from.y) * dy + (z - from.z) * dz) / lengthSq, 0, 1);
        return from.distanceToSqr(x - along * dx, y - along * dy, z - along * dz) <= radius * radius;
    }

    static boolean nearKill(Vec3 position, double x, double y, double z) {
        return position.distanceToSqr(x, y, z) <= 1.8 * 1.8;
    }

    static boolean risingSnowflake(Vec3 launch, Vec3 current) {
        double dx = launch.x - current.x, dz = launch.z - current.z;
        double dy = current.y - launch.y;
        return dx * dx + dz * dz <= 0.75 * 0.75 && dy >= -0.34 && dy <= 4.25;
    }

    static boolean nearDeathEffect(RuneRule effect, Vec3 at, Vec3 killer, double x, double y, double z) {
        if (nearKill(at, x, y, z)) return true;
        if (effect == RuneEffect.SPIRIT) {
            return y >= at.y && y <= at.y + 3.2 && Math.hypot(x - at.x, z - at.z) < 0.75;
        }
        if (effect != RuneEffect.SOULTWIST || at.distanceToSqr(killer) > 100) return false;
        Vec3 bend = at.lerp(killer, 0.5).add(0, 0.76, 0);
        return nearTrail(at, bend, x, y, z) || nearTrail(bend, killer, x, y, z);
    }

    static double modelDistance(Vec3 position, Vec3 previous, Vec3 at) {
        double distance = position.distanceToSqr(at);
        return position.distanceToSqr(previous) <= 16 ? Math.min(distance, previous.distanceToSqr(at)) : distance;
    }

    /** When opposite settings apply in a crowd, only use a clear spatial lead. */
    static Boolean modelOwner(double selfDistanceSq, double otherDistanceSq) {
        if (Math.min(selfDistanceSq, otherDistanceSq) > MODEL_RADIUS_SQ) return null;
        if (Math.abs(Math.sqrt(selfDistanceSq) - Math.sqrt(otherDistanceSq)) < 0.45) return null;
        return selfDistanceSq < otherDistanceSq;
    }
}
