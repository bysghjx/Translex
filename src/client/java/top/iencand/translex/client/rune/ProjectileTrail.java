package top.iencand.translex.client.rune;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Recent swept segments for visual packets arriving shortly after an arrow or axe has passed. */
final class ProjectileTrail {
    private static final int LIFE = 10;
    private final Vec3[] start = new Vec3[LIFE], end = new Vec3[LIFE];
    private final int[] time = new int[LIFE];
    private int latest = -LIFE;

    void sample(Vec3 from, Vec3 to, int tick) {
        double distance = from.distanceToSqr(to);
        if (distance < 1e-6 || distance > 100) return;
        int i = Math.floorMod(tick, LIFE);
        start[i] = from;
        end[i] = to;
        time[i] = latest = tick;
    }

    boolean expired(int tick) { return tick - latest >= LIFE; }

    boolean near(Entity entity, int tick, double x, double y, double z) {
        if (!entity.isRemoved() && RuneGeometry.nearTrail(entity.oldPosition(), entity.position(), x, y, z)) return true;
        return recent(tick, x, y, z);
    }

    boolean recent(int tick, double x, double y, double z) {
        if (expired(tick)) return false;
        for (int i = 0; i < start.length; i++) {
            if (start[i] == null || tick - time[i] >= LIFE) continue;
            if (RuneGeometry.nearTrail(start[i], end[i], x, y, z, .52)) return true;
        }
        return false;
    }
}
