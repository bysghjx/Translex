package top.iencand.translex.client.rune;

import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;

/** Up to four disjoint rows may arrive interleaved. Every column in a row must agree on a
 * single measured pose and one of fourteen color phases. No packet allocations on this path. */
final class CarpetStripe {
    private static final int[][] PHASES = new int[11][7];
    static {
        for (int col = 1; col <= 10; col++) for (int phase = 0; phase < 14; phase++)
            PHASES[col][((phase + col - 1) / 2) % 7] |= 1 << phase;
    }
    private static final int LANES = 4;
    private final long[] feet = new long[LANES], columns = new long[12];
    private final int[] next = new int[LANES], start = new int[LANES], phases = new int[LANES];
    private long matches;

    void reset() { Arrays.fill(feet, 0L); }

    void overwrite(int slot) {
        for (int i = 0; i < feet.length; i++) feet[i] &= ~(1L << slot);
    }

    long match(ClientboundLevelParticlesPacket packet, int tick, Vec3[] steps, double[] cos, double[] sin, long poses) {
        Arrays.fill(columns, 0L);
        matches = 0;
        for (long mask = poses; mask != 0; mask &= mask - 1) {
            int i = Long.numberOfTrailingZeros(mask);
            int col = RainbowCarpet.column(packet, steps[i], cos[i], sin[i]);
            if (col < 0) continue;
            long bit = 1L << i;
            matches |= bit;
            columns[col] |= bit;
        }
        for (int i = 0; i < feet.length; i++) if (tick - start[i] > 1) feet[i] = 0;
        return matches;
    }

    boolean accept(ClientboundLevelParticlesPacket packet, int tick) {
        int free = -1;
        for (int i = 0; i < LANES; i++) {
            if (feet[i] != 0 && (matches & feet[i]) == 0) continue;
            if (feet[i] != 0 && (feet[i] &= columns[next[i]]) != 0) {
                if (next[i] == 11) {
                    feet[i] = 0;
                    return true;
                }
                int color = RainbowCarpet.gradient((DustColorTransitionOptions)packet.particle());
                phases[i] &= PHASES[next[i]][color];
                if (phases[i] != 0) {
                    next[i]++;
                    return false;
                }
            }
            feet[i] = 0;
            if (free == -1) free = i;
        }
        if (columns[0] != 0 && free >= 0) {
            start[free] = tick;
            feet[free] = columns[0];
            phases[free] = (1 << 14) - 1;
            next[free] = 1;
        }
        return false;
    }
}
