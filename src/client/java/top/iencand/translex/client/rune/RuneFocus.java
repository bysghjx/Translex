package top.iencand.translex.client.rune;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.IdentityHashMap;

/** Opt-in crosshair capture. Resolve the wearer once, then attribute individual visuals to that object. */
final class RuneFocus {
    static final int REACH = 12;
    private static final double LEAD = 0.40;
    private static final double RIVAL_CLEARANCE = 0.75;
    private final Player wearer;
    private final RunePart slot;
    private final boolean lobby;
    private final ArrayList<Player> others = new ArrayList<>();
    private final IdentityHashMap<Entity, Launch> launches = new IdentityHashMap<>();
    private record Launch(Vec3 position, boolean ours, int tick) {}
    private int now;
    private boolean visible;

    RuneFocus(Player wearer, RunePart slot, boolean lobby, Minecraft mc) {
        this.wearer = wearer;
        this.slot = slot;
        this.lobby = lobby;
        update(mc, 0);
    }

    /** Hypixel SkyBlock NPCs use UUID version 2 fake player entities. */
    static boolean isNpc(Player player) {
        return player != null && player.getUUID().version() == 2;
    }

    private static boolean eligible(Player player, Player self) {
        return player != self && !isNpc(player) && player.isAlive() && !player.isSpectator() && !player.isRemoved()
                && !player.isInvisible() && !player.isInvisibleTo(self);
    }

    static Player pick(Minecraft mc) {
        var self = mc.player;
        if (self == null || mc.level == null || mc.getCameraEntity() != self) return null;
        Vec3 eye = self.getEyePosition();
        var obstruction = self.pick(REACH, 1.0f, false);
        Vec3 end = obstruction.getType() == HitResult.Type.BLOCK ? obstruction.getLocation()
                : eye.add(self.getViewVector(1).scale(REACH));
        // Intersect actual player hit boxes. This also works beyond vanilla's short interaction range.
        // The on-screen pick may be a decorative stand or stale while the chat screen was open.
        Player picked = mc.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof Player p ? p : null;
        Player best = null;
        double distance = Double.POSITIVE_INFINITY;
        boolean tie = false;
        for (Player player : mc.level.players()) {
            if (!eligible(player, self)) continue;
            var box = player.getBoundingBox();
            // A player overlapping our camera is behind the near plane, not a deliberate aim.
            if (box.contains(eye)) continue;
            var contact = box.clip(eye, end).orElse(null);
            if (contact == null) continue;
            double d = eye.distanceTo(contact);
            if (d + 0.02 < distance) {
                best = player;
                distance = d;
                tie = false;
            } else if (Math.abs(d - distance) <= 0.02) {
                if (player == picked) best = player;
                tie = true;
            }
        }
        return tie && best != picked ? null : best;
    }

    void update(Minecraft mc, int tick) {
        now = tick;
        visible = eligible(wearer, mc.player) && mc.player.hasLineOfSight(wearer);
        others.clear();
        if (visible) {
            for (var player : mc.level.players()) {
                if (player == wearer || isNpc(player) || player.isRemoved() || !player.isAlive() || player.isSpectator()) continue;
                // Includes the recorder: their cosmetics can also be in the frame.
                if (player.distanceToSqr(wearer) <= 12 * 12) others.add(player);
            }
        }
        launches.entrySet().removeIf(e -> e.getKey().isRemoved() || now - e.getValue().tick() > 60);
    }

    static double bodyDistance(Vec3 feet, double x, double y, double z) {
        return Math.sqrt(bodyDistanceSq(feet.x, feet.y, feet.z, x, y, z));
    }

    private static double bodyDistanceSq(double fx, double fy, double fz, double x, double y, double z) {
        double dx = fx - x, dz = fz - z;
        double dy = y - Math.clamp(y, fy, fy + 1.9);
        return dx * dx + dy * dy + dz * dz;
    }

    static boolean clearLead(double target, double rival) {
        return rival >= RIVAL_CLEARANCE && target + LEAD < rival;
    }

    private static double distance(Player player, double x, double y, double z) {
        Vec3 feet = player.position();
        double here = bodyDistanceSq(feet.x, feet.y, feet.z, x, y, z);
        if (feet.distanceToSqr(player.xOld, player.yOld, player.zOld) <= 1.0)
            here = Math.min(here, bodyDistanceSq(player.xOld, player.yOld, player.zOld, x, y, z));
        return Math.sqrt(here);
    }

    private boolean uncontested(double distance, double x, double y, double z) {
        // The previous position only participates within one block of the current one.
        double radius = 1.01 + Math.max(RIVAL_CLEARANCE, distance + LEAD);
        for (int i = 0; i < others.size(); i++) {
            var rival = others.get(i);
            double dx = x - rival.getX(), dz = z - rival.getZ();
            if (dx * dx + dz * dz > radius * radius) continue;
            if (!clearLead(distance, distance(rival, x, y, z))) return false;
        }
        return true;
    }

    static boolean inEnvelope(RunePart part, double height, double distance) {
        if (part == RunePart.HELMET) return height >= 1.35 && height <= 3.9 && distance <= 2.05;
        if (part == RunePart.BOOTS) return height >= -0.55 && height < 1.15 && distance <= 1.45;
        return height >= -0.55 && height <= 3.8 && distance <= 2.05;
    }

    /** Known SkyBlock cosmetic models (e.g. orbiting pumpkins) can roam wider than generic particles. */
    static boolean inModelEnvelope(RunePart part, double height, double distance) {
        if (part == RunePart.HELMET) return height >= 1.35 && height <= 3.9 && distance <= 2.4;
        if (part == RunePart.BOOTS) return height >= -0.55 && height < 1.35 && distance <= 2.4;
        return height >= -0.55 && height <= 3.8 && distance <= 3.8;
    }

    boolean owns(double x, double y, double z, AbstractArrow arrow, RunePart impactPart, Vec3 impact) {
        return owns(x, y, z, arrow, impactPart, impact, false);
    }

    private boolean owns(double x, double y, double z, AbstractArrow arrow, RunePart impactPart, Vec3 impact, boolean knownModel) {
        if (!visible || wearer.isRemoved() || !wearer.isAlive()) return false;
        boolean projectile = arrow != null && !arrow.isRemoved() && arrow.getOwner() == wearer;
        if (projectile && (slot == null || slot == RunePart.BOW)
                && (arrow.position().distanceToSqr(x, y, z) <= 0.7
                || RuneGeometry.nearTrail(arrow.oldPosition(), arrow.position(), x, y, z))) {
            return uncontested(0.12, x, y, z);
        }
        if (impact != null && (slot == null || slot == impactPart) && RuneGeometry.nearKill(impact, x, y, z)) {
            return uncontested(Math.min(0.65, Math.sqrt(impact.distanceToSqr(x, y, z))), x, y, z);
        }
        if (!lobby && (slot == RunePart.BOW || slot == RunePart.WEAPON)) return false;
        double d = distance(wearer, x, y, z);
        double dy = y - wearer.getY();
        boolean inside = knownModel ? inModelEnvelope(slot, dy, d) : inEnvelope(slot, dy, d);
        return inside && uncontested(d, x, y, z);
    }

    static boolean narrow(ClientboundLevelParticlesPacket packet) {
        // With count zero, distance fields encode a direction and must not be mistaken for spread.
        return packet.count() == 0 || (Math.abs(packet.xDist()) <= 1.25 && Math.abs(packet.yDist()) <= 1.25
                && Math.abs(packet.zDist()) <= 1.25);
    }

    boolean model(Entity carrier, RuneRule role, AbstractArrow arrow, RunePart impactPart, Vec3 impact) {
        if (!visible) return false;
        if (!lobby && role != null && slot != null && !matches(slot, role.trigger())) return false;
        Player owner = attachedTo(carrier);
        Vec3 at = carrier.position();
        if (role == RuneEffect.SNOWRIDER && owner == null) {
            Launch launch = launches.get(carrier);
            if (launch != null && RuneGeometry.risingSnowflake(launch.position(), at)) return launch.ours();
            launches.remove(carrier);
        }
        boolean ours = owner != null ? owner == wearer : owns(at.x, at.y, at.z, arrow, impactPart, impact, role != null);
        if (role == RuneEffect.SNOWRIDER && (launches.size() < 80 || launches.containsKey(carrier))) {
            // Preserve negative assignments as well. Walking under someone else's rising flake
            // cannot make it ours. An explicit attachment always supersedes an earlier estimate.
            launches.put(carrier, new Launch(at, ours, now));
        }
        return ours;
    }

    static Player attachedTo(Entity carrier) {
        for (Entity parent = carrier.getVehicle(); parent != null; parent = parent.getVehicle()) {
            if (parent instanceof Player player) return player;
        }
        return carrier instanceof ItemEntity item && item.getOwner() instanceof Player owner ? owner : null;
    }

    private static boolean matches(RunePart slot, RuneEffect.Trigger trigger) {
        return switch (slot) {
            case HELMET -> trigger == RuneEffect.Trigger.HEAD;
            case CHEST -> trigger == RuneEffect.Trigger.CHEST;
            case BOOTS -> trigger == RuneEffect.Trigger.FEET;
            case BOW -> trigger == RuneEffect.Trigger.ARROW;
            case WEAPON -> trigger == RuneEffect.Trigger.KILL;
            case AXE -> trigger == RuneEffect.Trigger.CHOP;
            case FARMING -> trigger == RuneEffect.Trigger.HARVEST;
        };
    }
}
