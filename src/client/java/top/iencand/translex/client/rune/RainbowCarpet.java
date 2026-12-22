package top.iencand.translex.client.rune;

import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import static net.minecraft.core.particles.ParticleTypes.END_ROD;

/** A one-block stripe centered 0.2 blocks above the actual footstep, often received several ticks later. */
final class RainbowCarpet {
    private static final int[] COLORS = {0xff0000, 0xff7f00, 0xffff00, 0x00ff00, 0x0000ff, 0x4b0082, 0x8a2be2};
    private static final DustColorTransitionOptions[] GRADIENT = new DustColorTransitionOptions[COLORS.length];
    static {
        for (int i = 0; i < COLORS.length; i++)
            GRADIENT[i] = new DustColorTransitionOptions(COLORS[i], COLORS[(i + 1) % COLORS.length], 1);
    }

    private RainbowCarpet() {}

    private static int rgb(Vector3f v) {
        return (Math.round(v.x * 255) << 16) | (Math.round(v.y * 255) << 8) | Math.round(v.z * 255);
    }

    static int gradient(DustColorTransitionOptions dust) {
        if (dust.getScale() != 1) return -1;
        int from = rgb(dust.getFromColor()), to = rgb(dust.getToColor());
        for (int i = 0; i < COLORS.length; i++)
            if (from == COLORS[i] && to == COLORS[(i + 1) % COLORS.length]) return i;
        return -1;
    }

    static boolean signature(ClientboundLevelParticlesPacket packet) {
        boolean edge = packet.particle() == END_ROD;
        if (!edge && !(packet.particle() instanceof DustColorTransitionOptions)) return false;
        if (packet.count() != (edge ? 0 : 1) || packet.xDist() != 0 || packet.yDist() != 0 || packet.zDist() != 0
                || packet.xMaxSpeed() != 1 || packet.yMaxSpeed() != 1 || packet.zMaxSpeed() != 1) return false;
        return edge || gradient((DustColorTransitionOptions)packet.particle()) >= 0;
    }

    static boolean atStep(ClientboundLevelParticlesPacket packet, boolean self, Vec3[] steps) {
        boolean edge = packet.particle() == END_ROD;
        // No wide radius around the current player. White endpoints must be on a stripe edge.
        // Other players' server positions are interpolated, so allow more quantization there.
        double height = packet.y() - .2;
        for (Vec3 feet : steps) {
            if (feet == null || Math.abs(height - feet.y) > (self ? .035 : .32)) continue;
            double dx = packet.x() - feet.x, dz = packet.z() - feet.z;
            double r2 = dx * dx + dz * dz;
            if (r2 > (self ? .29 : .81)) continue;
            double distance = Math.sqrt(r2);
            if (edge) {
                if (Math.abs(distance - .5) <= (self ? .03 : .25)) return true;
            } else if (!self || Math.abs(distance * 10 - Math.round(distance * 10)) <= .3) return true;
        }
        return false;
    }

    /** Exact local signature. The observed endpoints lie on the wearer's horizontal facing axis,
     * even while strafing or backing up. Shared vanilla particles outside that line don't qualify. */
    static boolean onLine(ClientboundLevelParticlesPacket packet, Vec3 feet, double cos, double sin) {
        return column(packet, feet, cos, sin) >= 0;
    }

    /** 0/11 are the white edges. Column 10 shares the position of 11. */
    static int column(ClientboundLevelParticlesPacket packet, Vec3 feet, double cos, double sin) {
        if (Math.abs(packet.y() - feet.y - .2) > .012) return -1;
        double dx = packet.x() - feet.x, dz = packet.z() - feet.z;
        if (Math.abs(dz * cos - dx * sin) > .012) return -1;
        double along = dx * cos + dz * sin;
        if (packet.particle() == END_ROD) return Math.abs(Math.abs(along) - .5) <= .012 ? (along < 0 ? 0 : 11) : -1;
        int index = (int)Math.round(along * 10);
        return index >= -4 && index <= 5 && Math.abs(along - index * .1) <= .012 ? index + 5 : -1;
    }

    static void emit(LocalRuneParticles out, Vec3 feet, Vec3 side, int tick) {
        // Keep the two white edges and the ten color stops atomic under shared-layer pressure.
        if (out.remaining() < 12) return;
        double y = feet.y + .2;
        var random = java.util.concurrent.ThreadLocalRandom.current();
        out.emit(END_ROD, feet.x - .5 * side.x, y, feet.z - .5 * side.z, 0, 0, 0);
        for (int i = 1; i <= 10; i++) {
            int color = Math.floorMod(Math.floorDiv(tick + i, 2), GRADIENT.length);
            double step = i * .1 - .5;
            // Vanilla expands each count-one gradient with Gaussian velocities on all three axes.
            out.emit(GRADIENT[color], feet.x + step * side.x, y, feet.z + step * side.z,
                    random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
        }
        out.emit(END_ROD, feet.x + .5 * side.x, y, feet.z + .5 * side.z, 0, 0, 0);
    }
}
