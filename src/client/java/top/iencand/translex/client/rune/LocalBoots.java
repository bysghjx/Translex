package top.iencand.translex.client.rune;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;

/** One player in one world. Inventory slot 36 and the rendered FEET slot share EntityEquipment. */
final class LocalBoots extends LocalArmor.Slot {
    static final int SLOT = EquipmentSlot.FEET.getIndex(Inventory.INVENTORY_SIZE);
    private static final int HISTORY = 16;
    // Age in ticks independently of the number of corrections delivered during one tick.
    private static final int CAPACITY = Long.SIZE;
    private final Vec3[] steps = new Vec3[CAPACITY];
    private final double[] sideX = new double[CAPACITY], sideZ = new double[CAPACITY];
    private final int[] sampled = new int[CAPACITY];
    private long valid, moving, disputed, priorDisputes;
    private Vec3 lastStep;
    private final CarpetStripe stripe = new CarpetStripe();
    // Corrections can add a landing after this tick's competition check.
    private final ArrayList<ArmorTrail> competitors = new ArrayList<>();
    private Player wearer;

    LocalBoots(LocalArmor armor) {
        super(armor, EquipmentSlot.FEET, RunePart.BOOTS);
    }

    // size counts tick samples in the current movement segment. The ring also holds exact
    // poses from earlier segments for delayed packets, never points along a teleport.
    private int cursor, size, retained, tick, lastMove;
    private int completeRows, corrections;
    private String lastCheck = "none";
    private int offPath, ambiguous;

    @Override void breakPath() {
        super.breakPath();
        lastCheck = "none";
        lastMove = tick - HISTORY - 1;
        size = retained = cursor = 0;
        valid = moving = disputed = priorDisputes = 0;
        lastStep = null;
        stripe.reset();
    }

    void suspend() {
        breakPath();
        competitors.clear();
        lastMove = tick - HISTORY - 1;
    }

    @Override void clear() {
        super.clear();
        wearer = null;
        competitors.clear();
    }

    void correction() {
        Player self = wearer;
        if (self == null || self.isRemoved() || self.isSpectator()) {
            clear();
            return;
        }
        // Vanilla has applied the corrected position and yaw. A stripe (or another correction)
        // can arrive before the next end-of-tick sample, so capture this exact pose now.
        corrections++;
        samplePose(self, true);
    }

    static ItemStack equipped(Player player) {
        return player.getInventory().getItem(SLOT);
    }

    @Override void inventory(Player self, SkyBlockRunes.BootUpdate source) {
        super.inventory(self, source);
        wearer = self;
    }

    ItemStack sample(Player self, int now) {
        tick = now;
        competitors.clear();
        while (retained > 0) {
            int oldest = (cursor - retained) & (CAPACITY - 1);
            if (tick - sampled[oldest] < HISTORY) break;
            valid &= ~(1L << oldest);
            stripe.overwrite(oldest);
            retained--;
        }
        return samplePose(self, false);
    }

    private ItemStack samplePose(Player self, boolean correction) {
        var pos = self.position();
        double distanceSq = lastStep == null ? 0 : lastStep.distanceToSqr(pos);
        ItemStack stack = current(self);
        if (lastStep == null || distanceSq > 1e-6) lastMove = tick;
        wearer = self;
        if (correction || distanceSq > 16) {
            // Only a confirmed piece of equipment can retain its own pre-jump poses.
            if (!key.isEmpty()) {
                size = 0;
                // Both players can teleport away in one tick. A competing trail may have
                // reset by the time the delayed row arrives at the old location.
                priorDisputes = disputed;
            } else breakPath();
        }
        lastStep = pos;
        if (!correction) disputed = priorDisputes;
        if (!correction && size < HISTORY) size++;
        remember(pos, self.getYRot(), distanceSq > 1e-6);
        return stack;
    }

    /** An extra real pose before a correction or at the vanilla movement write. No interpolated points. */
    void pose(Player self, Vec3 pos, float yaw) {
        if (wearer != self || !carpet() || !Float.isFinite(yaw)) return;
        current(self);
        if (!carpet()) return;
        boolean moved = lastStep != null && lastStep.distanceToSqr(pos) > 1e-6;
        if (moved) lastMove = tick;
        remember(pos, yaw, moved);
    }

    private void remember(Vec3 pos, float yaw, boolean moved) {
        double angle = Math.toRadians(yaw);
        double x = Math.cos(angle), z = Math.sin(angle);
        int previous = (cursor - 1) & (CAPACITY - 1);
        // Vanilla's sendPosition and the end-tick sample often describe one identical step.
        // Keep its end-tick time without filling the ring twice or refreshing old idle steps.
        if (retained > 0 && (sampled[previous] == tick || moved && sampled[previous] == tick - 1
                && (moving & (1L << previous)) != 0) && steps[previous].equals(pos)
                && sideX[previous] == x && sideZ[previous] == z) {
            sampled[previous] = tick;
            if (moved) moving |= 1L << previous;
            return;
        }
        long bit = 1L << cursor;
        stripe.overwrite(cursor);
        priorDisputes &= ~bit;
        disputed &= ~bit;
        moving = moved ? moving | bit : moving & ~bit;
        valid |= bit;
        for (int i = 0; i < competitors.size(); i++) {
            if (competitors.get(i).nearCenter(pos)) {
                disputed |= bit;
                priorDisputes |= bit;
                break;
            }
        }
        steps[cursor] = pos;
        sampled[cursor] = tick;
        sideX[cursor] = x;
        sideZ[cursor] = z;
        cursor = (cursor + 1) & (CAPACITY - 1);
        if (retained < CAPACITY) retained++;
    }

    long matchingFeet(Player self, ClientboundLevelParticlesPacket packet) {
        lastCheck = "inactive";
        if (retained == 0 || !carpet() || wearer != self) return 0;
        // A client-side move can precede both the correction callback and the tick sample.
        if (lastStep != null && lastStep.distanceToSqr(self.position()) > 16) correction();
        else current(self);
        if (retained == 0 || !carpet()) return 0;
        // While idle, never let an isolated spark or static decoration restart the trail.
        if (tick - lastIdentified > HISTORY && tick - lastMove > HISTORY) {
            lastCheck = "idle";
            return 0;
        }
        long matches = stripe.match(packet, tick, steps, sideX, sideZ, valid);
        if (matches == 0) {
            lastCheck = "off_path";
            offPath++;
        }
        return matches;
    }

    /** Mark a disputed center once for the entire row, including both ends. */
    void compete(ArmorTrail other) {
        competitors.add(other);
        for (long rest = valid; rest != 0; rest &= rest - 1) {
            int i = Long.numberOfTrailingZeros(rest);
            if (other.nearCenter(steps[i])) disputed |= 1L << i;
        }
    }

    boolean contested(long matches) { return (matches & disputed) != 0; }
    boolean overlaps(long matches, Vec3 at) {
        for (long rest = matches; rest != 0; rest &= rest - 1) {
            Vec3 step = steps[Long.numberOfTrailingZeros(rest)];
            if (Math.abs(step.y - at.y) > .32) continue;
            double dx = step.x - at.x, dz = step.z - at.z;
            if (dx * dx + dz * dz <= .25 * .25) return true;
        }
        return false;
    }
    void dispute(long matches) { disputed |= matches; priorDisputes |= matches; }
    void reject() {
        lastCheck = "ambiguous";
        ambiguous++;
        stripe.reset();
    }

    /** Completeness is diagnostic only. It never changes the equipment or the next packet's decision. */
    void countColumn(ClientboundLevelParticlesPacket packet) {
        if (stripe.accept(packet, tick)) {
            lastCheck = "complete";
            completeRows++;
        } else lastCheck = "matched";
    }

    String key() { return key; }
    int completeRows() { return completeRows; }
    int corrections() { return corrections; }
    int offPath() { return offPath; }
    int ambiguous() { return ambiguous; }
    int generation() { return generation; }
    int historySize() { return retained; }
    boolean bridged() { return bridged; }
    boolean carpet() { return original.equals("RAINBOW_CARPET"); }
    RuneClip.BootState diagnostics(boolean hiding) {
        return new RuneClip.BootState(source, observed.has(DataComponents.CUSTOM_DATA), !live.key().isEmpty(),
                live.invalidUuid(), live.runeId().equals("RAINBOW_CARPET"), bridged, carpet(), hiding, retained, completeRows,
                reason, key.isEmpty() ? -1 : tick - lastIdentified, corrections, lastCheck, offPath, ambiguous);
    }
}
