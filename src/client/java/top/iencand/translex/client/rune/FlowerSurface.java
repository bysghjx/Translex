package top.iencand.translex.client.rune;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Sample the final root, including the local tread of stairs. No chunk requests or shape lists. */
final class FlowerSurface {
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

    double height(ClientLevel level, double x, double z, double feetY) {
        int bx = (int)Math.floor(x), bz = (int)Math.floor(z);
        if (!level.hasChunk(bx >> 4, bz >> 4)) return Double.NaN;
        int bottom = (int)Math.floor(feetY - .625) - 1;
        for (int by = (int)Math.floor(feetY + .625); by >= bottom; by--) {
            cursor.set(bx, by, bz);
            var state = level.getBlockState(cursor);
            if (state.isAir()) continue;
            var shape = state.getCollisionShape(level, cursor);
            if (shape.isEmpty()) continue;
            // VoxelShape cycles the other axes FORWARD then BACKWARD: for Y these are Z and X.
            double top = by + shape.max(Direction.Axis.Y, z - bz, x - bx);
            if (top == Double.NEGATIVE_INFINITY) continue;
            // Never plant underneath a wall, or down at the bottom of a drop.
            return Math.abs(top - feetY) <= .625001 ? top : Double.NaN;
        }
        return Double.NaN;
    }
}
