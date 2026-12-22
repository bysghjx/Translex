package top.iencand.translex.client.rune;

import net.minecraft.world.phys.Vec3;

/** One movement decision per tick for all boot layers. Input alone never generates a footprint. */
final class BootMotion {
    private Vec3 older, previous;

    void reset() { older = previous = null; }

    boolean moving(Vec3 delta, boolean input) {
        double speed2 = delta.horizontalDistanceSqr();
        if (delta.lengthSqr() > 16 || speed2 < .006 * .006) {
            reset();
            return false;
        }
        // Filter tiny back-and-forth corrections without discarding steady crouching or sliding.
        boolean moving = input || speed2 >= .04 * .04;
        if (!moving && older != null) {
            double x = older.x + previous.x + delta.x, z = older.z + previous.z + delta.z;
            moving = x * x + z * z >= .03 * .03 && x * delta.x + z * delta.z > speed2;
        }
        older = previous;
        previous = delta;
        return moving;
    }
}
