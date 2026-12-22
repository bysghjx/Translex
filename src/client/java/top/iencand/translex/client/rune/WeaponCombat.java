package top.iencand.translex.client.rune;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.rune.SkyBlockRunes.Hit;

import java.util.ArrayList;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

/** Short client-thread history. No world entity queries, combat automation or outgoing packets. */
final class WeaponCombat {
    enum Kind { MELEE, BEAM, BOW, SPELL, BLADE, PROJECTILE }
    private static final double RADIUS_SQ = 6.5 * 6.5;
    private static final double MELEE_CONTEST_SQ = 3.0 * 3.0;
    private static final Pattern SUMMARY = Pattern.compile(
            "^Your ([\\p{L}0-9 '’!\\-]{1,64}) hit ([1-9][0-9]{0,3}) enem(?:y|ies) for ([0-9,.]+)[kKmMbB]? damage[.!]?$");
    private static final Pattern MANA = Pattern.compile("[-−][0-9][0-9,.]*\\s*(?:Mana|✎)\\s*\\(([^()]{1,64})\\)");
    private static final Pattern XP = Pattern.compile("\\+[0-9][0-9,.]*\\s+Combat\\b");
    private final ArrayList<Action> actions = new ArrayList<>(6);
    private final ArrayList<Target> targets = new ArrayList<>(32);
    private final ArrayList<Flight> flights = new ArrayList<>(64);
    // A small ring of non-local shots can veto an ambiguous death. Never use it to claim a kill.
    private final Projectile[] incoming = new Projectile[32];
    private final int[] incomingUntil = new int[32];
    private int cursor;
    private int xpTick = -100, xpSpent = -100;
    int uses, confirmed, hurt, died, removed, played, launched, attributed, vetoes;
    int bowUses, anonymousArrows, matchedArrows;

    private static final class Action {
        final Hit weapon;
        final int start;
        final Kind kind;
        final LivingEntity victim;
        final Vec3 from, aim;
        Flight flight;
        Vec3 end;
        String ability;
        boolean acknowledged;
        int personalHits, claimed;
        Action(Hit weapon, Kind kind, LivingEntity victim, int tick) {
            this.weapon = weapon;
            this.kind = kind;
            this.victim = victim;
            start = tick;
            from = kind == Kind.BLADE ? weapon.player().position() : weapon.player().getEyePosition();
            aim = weapon.player().getLookAngle();
        }
        int window() {
            return switch (kind) {
                case MELEE, BEAM -> 12;
                case BLADE -> 10;
                case SPELL -> 20;
                case BOW -> 8;
                case PROJECTILE -> 4;
            };
        }
        boolean near(LivingEntity mob) {
            if (victim != null) return victim == mob;
            if (kind == Kind.BLADE) return (end == null ? from : end).distanceToSqr(mob.position()) <= RADIUS_SQ;
            if (kind != Kind.SPELL && kind != Kind.BEAM) return false;
            // A short, aimed corridor, not a sphere around every player holding a weapon.
            var offset = mob.getBoundingBox().getCenter().subtract(from);
            double forward = aim.dot(offset);
            double radius = kind == Kind.BEAM
                    ? Math.min(2.2, 1.15 + mob.getBbWidth() * .5)
                    : Math.min(3, 1.6 + mob.getBbWidth() * .5);
            return forward >= 0 && forward <= 48 && offset.lengthSqr() - forward * forward <= radius * radius;
        }
    }

    private static final class Target {
        final LivingEntity mob;
        final Action action;
        int damage = -100, death = -100, removal = -100;
        Target(LivingEntity mob, Action action) { this.mob = mob; this.action = action; }
    }

    private static final class Flight {
        final Projectile shot;
        final Hit weapon;
        final boolean provisional;
        int expires;
        Flight(Projectile shot, Hit weapon, int tick, boolean provisional) {
            this.shot = shot;
            this.weapon = weapon;
            this.provisional = provisional;
            expires = tick + (provisional ? 40 : 100);
        }
        boolean compatible() {
            var owner = shot.getOwner();
            return owner == weapon.player() || owner == null && provisional;
        }
        static boolean intersects(Projectile shot, LivingEntity mob) {
            Vec3 point = mob.getBoundingBox().getCenter();
            double radius = Math.clamp(mob.getBbWidth() * .5 + .5, .8, 1.65);
            return shot.distanceToSqr(point) <= radius * radius
                    || RuneGeometry.nearTrail(shot.oldPosition(), shot.position(), point.x, point.y, point.z, radius);
        }
    }

    void clear() {
        actions.clear();
        flights.clear();
        targets.clear();
        java.util.Arrays.fill(incoming, null);
        xpTick = xpSpent = -100;
    }

    boolean active() { return !actions.isEmpty() || !targets.isEmpty() || !flights.isEmpty(); }

    void incoming(Projectile shot, int tick) {
        incoming[cursor] = shot;
        incomingUntil[cursor] = tick + 80;
        cursor = (cursor + 1) % incoming.length;
    }

    private boolean incomingAt(LivingEntity mob, int tick) {
        for (int i = 0; i < incoming.length; i++) {
            var shot = incoming[i];
            if (shot == null) continue;
            if (tick > incomingUntil[i]) { incoming[i] = null; continue; }
            if (shot.isRemoved()) incomingUntil[i] = Math.min(incomingUntil[i], tick + 2);
            if (Flight.intersects(shot, mob)) return true;
        }
        return false;
    }

    void use(Hit weapon, Kind kind, LivingEntity victim, int tick) {
        if (!actions.isEmpty()) {
            var last = actions.getLast();
            if (last.start == tick && last.kind == kind && last.victim == victim && last.weapon.key().equals(weapon.key())) return;
        }
        if (actions.size() == 6) actions.removeFirst();
        actions.add(new Action(weapon, kind, victim, tick));
        uses++;
        if (kind == Kind.BOW) bowUses++;
    }

    void cancelUse() {
        // A second use on another, unbound item cancels speculative casts. Already fired shots
        // and confirmed damage snapshots keep their original item even after a hotbar switch.
        actions.clear();
        targets.removeIf(t -> t.action.kind != Kind.PROJECTILE);
    }

    void launched(Projectile shot, Hit held, boolean holdingBow, int tick) {
        boolean arrow = shot instanceof AbstractArrow;
        Hit launch = null;
        for (int i = actions.size() - 1; i >= 0; i--) {
            Action a = actions.get(i);
            if (tick - a.start > 5) break;
            if (a.kind == Kind.MELEE || a.kind == Kind.BEAM || a.kind == Kind.BLADE || !arrow && a.kind == Kind.BOW) continue;
            if (arrow && a.kind != Kind.BOW && holdingBow) continue;
            launch = a.weapon;
            break;
        }
        if (launch == null && (!arrow || holdingBow || shot instanceof net.minecraft.world.entity.projectile.arrow.ThrownTrident))
            launch = held;
        if (launch == null || "off".equals(launch.look()) && launch.rune() == null) return;
        if (flights.size() == 64) flights.removeFirst();
        flights.add(new Flight(shot, launch, tick, false));
        launched++;
    }

    // Called only for a vanilla spawn packet with owner data exactly zero. A nonzero
    // unresolved entity ID must never become an anonymous shot by accident.
    void anonymousArrow(AbstractArrow shot, int tick) {
        if (actions.isEmpty() || shot.getOwner() != null) return;
        anonymousArrows++;
        var velocity = shot.getDeltaMovement();
        double speed = velocity.length();
        if (!(speed > .15 && speed <= 8)) return;
        Action launch = null;
        for (int i = actions.size() - 1; i >= 0; i--) {
            var a = actions.get(i);
            if (tick - a.start > 5) break;
            if (a.kind != Kind.BOW || a.weapon.key().isEmpty() || a.from.distanceToSqr(shot.position()) > 2.25
                    || a.aim.dot(velocity) < .92 * speed) continue;
            if (launch != null && !launch.weapon.key().equals(a.weapon.key())) return;
            if (launch == null) launch = a;
        }
        if (launch == null) return;
        var self = launch.weapon.player();
        var players = self.level().players();
        for (int i = 0; i < players.size(); ++i) {
            Player peer = players.get(i);
            if (peer != self && !peer.isRemoved() && !peer.isSpectator()
                    && peer.getEyePosition().distanceToSqr(shot.position()) <= 2.25) return;
        }
        // ENTITY_LOAD marked this as possible crossfire before the raw spawn data was
        // available. Promote only this exact object. All other incoming shots still veto.
        for (int i = 0; i < incoming.length; i++) if (incoming[i] == shot) incoming[i] = null;
        if (flights.size() == 64) flights.removeFirst();
        flights.add(new Flight(shot, launch.weapon, tick, true));
        matchedArrows++;
        launched++;
    }

    Hit projectile(int id, Entity current, int tick, boolean explicitSelf) {
        for (int i = flights.size() - 1; i >= 0; --i) {
            Flight f = flights.get(i);
            if (f.shot.getId() != id) continue;
            if (current != null && current != f.shot || f.expires < tick) return null;
            var owner = f.shot.getOwner();
            if (f.provisional && owner == null && !explicitSelf) return null;
            return owner == null || owner == f.weapon.player() ? f.weapon : null;
        }
        return null;
    }

    void moved(Vec3 position, int tick) {
        if (actions.isEmpty()) return;
        var cast = actions.getLast();
        if (cast.kind != Kind.BLADE || tick - cast.start > 10) return;
        double distance = cast.from.distanceToSqr(position);
        if (distance > 13 * 13) { cancelUse(); return; }
        if (distance > .25 && cast.end == null) {
            cast.end = position;
            acknowledge(cast);
        }
    }

    private void acknowledge(Action cast) {
        if (!cast.acknowledged) confirmed++;
        cast.acknowledged = true;
    }

    void sound(ClientboundSoundPacket packet) {
        if (actions.isEmpty() || actions.getLast().kind != Kind.BLADE
                || Math.abs(packet.getPitch() - .7f) > .015f || Math.abs(packet.getVolume() - 1) > .01f
                || !packet.getSound().value().location().equals(SoundEvents.ZOMBIE_VILLAGER_CURE.location())) return;
        var cast = actions.getLast();
        var at = new Vec3(packet.getX(), packet.getY(), packet.getZ());
        if ((cast.end == null ? cast.from : cast.end).distanceToSqr(at) <= RADIUS_SQ
                || cast.weapon.player().distanceToSqr(at) <= 9) acknowledge(cast);
    }

    void message(Component message, boolean overlay, int tick) {
        if (!active()) return;
        String line = ChatFormatting.stripFormatting(message.getString()).strip();
        if (line.length() > 384) return;
        if (overlay && line.contains("Combat") && XP.matcher(line).find()) xpTick = tick;
        if (actions.isEmpty()) return;
        var cast = actions.getLast();
        if (cast.kind != Kind.SPELL && cast.kind != Kind.BLADE || tick - cast.start > cast.window()) return;
        if (overlay) {
            var mana = MANA.matcher(line);
            if (!mana.find()) return;
            String ability = mana.group(1);
            if (cast.kind == Kind.BLADE && !ability.equals("Wither Impact") && !ability.equals("Implosion")) return;
            cast.ability = ability;
        } else {
            if (!line.startsWith("Your ")) return;
            var summary = SUMMARY.matcher(line);
            if (!summary.matches() || summary.group(3).chars().noneMatch(c -> c >= '1' && c <= '9')) return;
            String ability = summary.group(1);
            if (cast.kind == Kind.BLADE ? !ability.equals("Implosion")
                    : ability.equals("Implosion") || cast.ability != null && !cast.ability.equalsIgnoreCase(ability)) return;
            cast.personalHits = Math.min(32, Integer.parseInt(summary.group(2)));
        }
        acknowledge(cast);
    }

    Hit ownedHit(LivingEntity mob, int tick) {
        for (int i = actions.size() - 1; i >= 0; --i) {
            var a = actions.get(i);
            if (tick - a.start <= a.window() && a.near(mob)) return a.weapon;
        }
        return null;
    }

    private Flight crossingFlight(LivingEntity mob, int id, Entity current, int tick) {
        // With no reported shooter, geometry can support a local effect only with additional
        // independent evidence. Two different UUIDs at the same impact are ambiguous.
        Flight shot = null;
        for (int i = flights.size() - 1; i >= 0; i--) {
            var f = flights.get(i);
            if (id != -1 && (f.shot.getId() != id || current != null && current != f.shot)) continue;
            if (f.expires < tick || !f.compatible()
                    || f.provisional && f.shot.oldPosition().distanceToSqr(f.shot.position()) < .0025
                    || !Flight.intersects(f.shot, mob)) continue;
            if (shot != null && !shot.weapon.key().equals(f.weapon.key())) return null;
            shot = f;
        }
        return shot;
    }

    Hit ownedProjectile(LivingEntity mob, int tick, boolean arrow) {
        var shot = crossingFlight(mob, -1, null, tick);
        if (!arrow) return shot == null ? null : shot.weapon;
        if (shot != null && !(shot.shot instanceof net.minecraft.world.entity.projectile.arrow.Arrow
                || shot.shot instanceof net.minecraft.world.entity.projectile.arrow.SpectralArrow)) return null;
        // Only reached for an explicit local shooter and ARROW damage. Some servers
        // supply no separate arrow entity. Do not borrow whatever is in hand at death.
        Hit found = shot == null ? null : shot.weapon;
        for (int i = actions.size() - 1; i >= 0; --i) {
            var a = actions.get(i);
            if (a.kind != Kind.BOW || tick - a.start > a.window() || a.weapon.key().isEmpty()) continue;
            Vec3 offset = mob.getBoundingBox().getCenter().subtract(a.from);
            double distance = offset.length();
            if (distance > 48 || a.aim.dot(offset) < .92 * distance) continue;
            if (found != null && !found.key().equals(a.weapon.key())) return null;
            found = a.weapon;
        }
        return found;
    }

    private static Action impact(Flight shot, LivingEntity mob, int tick) {
        var action = new Action(shot.weapon, Kind.PROJECTILE, mob, tick);
        action.flight = shot;
        return action;
    }

    // Missing shooter information is not a personal kill. Require a tracked arrow crossing
    // this mob, then let the normal delayed hurt/death/XP and crossfire checks run.
    boolean arrowDamage(LivingEntity mob, int direct, Entity current, int tick) {
        if (!SkyBlockRunes.isTargetable(mob) || incomingAt(mob, tick)) return false;
        var flight = crossingFlight(mob, direct, current, tick);
        if (flight == null || !(flight.shot instanceof net.minecraft.world.entity.projectile.arrow.Arrow
                || flight.shot instanceof net.minecraft.world.entity.projectile.arrow.SpectralArrow)) return false;
        Target t = find(mob, tick, false);
        if (t != null && t.action.flight != flight) return false;
        if (t == null) {
            if (targets.size() >= 32) return false;
            t = new Target(mob, impact(flight, mob, tick));
            targets.add(t);
        }
        if (t.damage < 0) hurt++;
        t.damage = tick;
        return true;
    }

    private Action candidate(LivingEntity mob, int tick) {
        var shot = crossingFlight(mob, -1, null, tick);
        if (shot != null) return impact(shot, mob, tick);
        for (int i = actions.size() - 1; i >= 0; --i) {
            var a = actions.get(i);
            if (tick - a.start > a.window() || a.kind == Kind.BOW) continue;
            if (a.near(mob) || a.kind == Kind.BLADE && a.end == null && a.from.distanceToSqr(mob.position()) <= 400)
                return a;
        }
        return null;
    }

    private Target find(LivingEntity mob, int tick, boolean create) {
        if (!SkyBlockRunes.isTargetable(mob) || !active()) return null;
        for (int i = targets.size() - 1; i >= 0; --i) {
            var old = targets.get(i);
            if (old.mob == mob && (old.death >= 0 || old.removal >= 0 || tick - old.damage <= 2)) return old;
        }
        if (!create || targets.size() >= 32) return null;
        var a = candidate(mob, tick);
        if (a == null || incomingAt(mob, tick)) return null;
        var target = new Target(mob, a);
        targets.add(target);
        return target;
    }

    boolean reject(LivingEntity mob) {
        int before = targets.size();
        for (int i = targets.size() - 1; i >= 0; i--) if (targets.get(i).mob == mob) targets.remove(i);
        return targets.size() != before;
    }

    void damage(LivingEntity mob, int tick) {
        Target t = find(mob, tick, true);
        if (t != null) {
            if (t.damage < 0) hurt++;
            t.damage = tick;
        }
    }

    void death(LivingEntity mob, int tick) {
        Target t = find(mob, tick, true);
        if (t != null && t.death < 0) {
            t.death = tick;
            died++;
        }
    }

    void removal(LivingEntity mob, int tick) {
        Target t = find(mob, tick, false);
        if (t != null && tick - t.damage <= 2 && t.death < 0 && t.removal < 0) {
            t.removal = tick;
            removed++;
        }
    }

    private static boolean contested(Player self, LivingEntity mob, Kind kind) {
        double radiusSq = kind == Kind.MELEE || kind == Kind.BEAM ? MELEE_CONTEST_SQ : RADIUS_SQ;
        for (Player other : self.level().players()) {
            // 排除自身与 Hypixel 地牢人形 NPC（UUID v2），避免 NPC 怪互相干扰判定。
            if (other != self && other != mob && !other.isSpectator() && !other.isRemoved()
                    && other.getUUID().version() != 2 && other.distanceToSqr(mob) <= radiusSq)
                return true;
        }
        return false;
    }

    void tick(int tick, BiConsumer<LivingEntity, Hit> play) {
        for (int i = flights.size() - 1; i >= 0; --i) {
            var f = flights.get(i);
            if (f.provisional && !f.compatible()) {
                incoming(f.shot, tick);
                flights.remove(i);
                continue;
            }
            if (f.shot.isRemoved()) f.expires = Math.min(f.expires, tick + 2);
            if (tick > f.expires) flights.remove(i);
        }
        for (int i = actions.size() - 1; i >= 0; i--) {
            var a = actions.get(i);
            if (tick - a.start > a.window()) actions.remove(i);
        }
        for (int i = targets.size() - 1; i >= 0; --i) {
            Target t = targets.get(i);
            Action a = t.action;
            int event = Math.max(t.death, t.removal);
            if (tick - a.start > a.window() + 3 || event >= 0 && tick - event > 3
                    || event < 0 && tick - t.damage > 3) {
                targets.remove(i);
                continue;
            }
            if (event < 0 || !a.near(t.mob)) continue;
            // Let damage and the owner of a last-moment projectile catch up with a death packet.
            if (a.kind != Kind.BLADE && tick <= event + 1) continue;
            if (a.personalHits > 0 && a.claimed >= a.personalHits) { targets.remove(i); continue; }
            boolean xp = xpTick >= a.start && Math.abs(xpTick - event) <= 3 && (xpSpent != xpTick || a.kind == Kind.MELEE || a.kind == Kind.BEAM);
            boolean hurtHere = t.damage >= a.start && Math.abs(event - t.damage) <= 3;
            boolean personal = a.personalHits > a.claimed;
            boolean enough = switch (a.kind) {
                case BLADE -> t.death >= 0 ? a.acknowledged || hurtHere && xp
                        : hurtHere && (personal || a.acknowledged && xp);
                case SPELL -> hurtHere && (t.death >= 0 ? personal || a.acknowledged && xp : personal && xp);
                // 明确左键点中实体（MELEE）或沿准星光束线（BEAM）命中后，收到该怪受伤与死亡/秒杀移除即可触发，
                // 不再强依赖 ActionBar 刷出 +Combat XP（地牢与连杀场景常缺失），同时仍要求有实际 hurt 且无他人抢杀。
                case MELEE, BEAM -> hurtHere && (t.death >= 0 || t.removal >= 0 && t.removal - t.damage <= 2);
                case PROJECTILE -> hurtHere && xp && t.death >= 0;
                case BOW -> false;
            };
            if (!enough) continue;
            targets.remove(i);
            if (a.flight != null && !a.flight.compatible()
                    || contested(a.weapon.player(), t.mob, a.kind) || incomingAt(t.mob, tick)) { vetoes++; continue; }
            if (xp && a.kind != Kind.MELEE && a.kind != Kind.BEAM) xpSpent = xpTick;
            a.claimed++;
            play.accept(t.mob, a.weapon);
        }
    }
}
