package top.iencand.translex.client.rune;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.IdentityHashMap;

/** Vanilla flower carriers only. A material match alone never determines ownership. */
final class BloomingFlowers {
    private static final int MAX_DISPLAY_AGE = 32;
    private final IdentityHashMap<Entity, Motion> seen = new IdentityHashMap<>();

    static boolean near(Vec3 feet, Vec3 at) {
        double y = at.y - feet.y, dx = at.x - feet.x, dz = at.z - feet.z;
        return y >= -.1 && y <= 3.1 && dx * dx + dz * dz <= 1.65 * 1.65;
    }

    private static final class Motion {
        Vec3 point;
        int moved = -100, last;
    }

    void tick(int tick) {
        if (!seen.isEmpty() && (tick & 7) == 0)
            seen.entrySet().removeIf(e -> e.getKey().isRemoved() || tick - e.getValue().last > 4);
    }

    static Item material(Entity carrier) {
        Item item = DecorationTracker.item(carrier, true);
        return item != null && RuneEffect.BLOOMING.matchesMaterial(item) ? item : null;
    }

    static Vec3 point(Entity carrier) {
        return DecorationTracker.point(carrier);
    }

    /** An attached decoration can stay fixed to its wearer. Otherwise require recent real motion,
     * including movement driven by the display transform while the entity anchor stays put. */
    Vec3 movingPoint(Entity carrier, boolean attached, int tick) {
        if (carrier.hasCustomName() || !attached && carrier.tickCount > MAX_DISPLAY_AGE) return null;
        if (carrier instanceof ItemEntity item) {
            // Ordinary loot, including thrown flowers with a vanilla pickup delay, stays
            // visible. An unattached display item must have both nonphysical flags.
            if (item.onGround() || !attached && (!item.isNoGravity() || !item.hasPickUpDelay()
                    || item.getOwner() != null)) return null;
        } else if (carrier instanceof FallingBlockEntity && !attached && !carrier.isNoGravity()) return null;
        else if (carrier instanceof ArmorStand stand && !stand.isMarker() && !attached
                && !(stand.isSmall() && stand.isNoGravity())) return null;
        var at = point(carrier);
        if (!Double.isFinite(at.x) || !Double.isFinite(at.y) || !Double.isFinite(at.z)) return null;
        if (attached) return at;
        Motion motion = seen.get(carrier);
        if (motion == null) {
            if (seen.size() >= 96) return null;
            motion = new Motion();
            seen.put(carrier, motion);
        }
        double step = motion.point == null ? carrier.position().distanceToSqr(carrier.oldPosition())
                : motion.point.distanceToSqr(at);
        motion.point = at;
        motion.last = tick;
        if (step > 4) motion.moved = -100;
        else if (step >= 1e-5) motion.moved = tick;
        return tick - motion.moved <= 2 ? at : null;
    }
}
