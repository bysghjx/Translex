package top.iencand.translex.client.rune;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;
import java.util.UUID;

/** The real equipment emitter on an unregistered avatar. The sink measures output before vanilla particle creation. */
public final class RuneLocalWorkload implements LocalRuneParticles.Sink {
    private static final String LAYERS = "snowrider+lobby_ice_wings+peafowl";
    private final Minecraft client;
    private final RemotePlayer avatar;
    private final Vec3[] route = new Vec3[200];
    private LocalRunes simulation;
    private boolean checking;
    private int emitted;
    private long digest;

    public RuneLocalWorkload(Minecraft mc) {
        client = mc;
        avatar = new RemotePlayer(mc.level, new GameProfile(new UUID(2, 1), "RuneEmitter"));
        avatar.setNoGravity(true);
        for (int i = 0; i < route.length; i++)
            route[i] = new Vec3(2.8 * Math.sin(i * .17), 65 + .2 * Math.cos(i * .15), 2.8 * Math.cos(i * .17));
    }

    @Override public void add(ParticleOptions p, double x, double y, double z, double vx, double vy, double vz) {
        emitted++;
        if (!checking) return;
        fold(BuiltInRegistries.PARTICLE_TYPE.getId(p.getType()));
        fold(x); fold(y); fold(z); fold(vx); fold(vy); fold(vz);
        if (p instanceof DustParticleOptions dust) {
            var color = dust.getColor();
            fold(dust.getScale()); fold(color.x); fold(color.y); fold(color.z);
        }
    }

    private void fold(double n) { digest = 31 * digest + Math.round(n * 1_000_000); }

    public long simulate() {
        emitted = 0;
        simulation = new LocalRunes(this);
        avatar.setPos(route[0]);
        avatar.setOldPosAndRot();
        for (int t = 0; t < route.length; t++) {
            avatar.setOldPosAndRot();
            avatar.setPos(route[t]);
            avatar.setYRot(t * 3.5f);
            avatar.setYHeadRot(t * 3.5f);
            int prior = emitted;
            simulation.tick(avatar, "off", LAYERS, "flowing_fall");
            if (emitted - prior > LocalRuneParticles.LIMIT) throw new AssertionError("excessive local burst");
            if (checking) {
                fold(emitted);
                for (var draw : simulation.models.extract(client, avatar, .5f)) {
                    fold(draw.position().x); fold(draw.position().y); fold(draw.position().z);
                    fold(draw.yaw()); fold(draw.tilt()); fold(draw.spin()); fold(draw.scale());
                    fold(draw.item() == null ? 0 : 1);
                }
            }
        }
        return emitted;
    }

    public long frame() {
        return simulation.models.extract(client, avatar, .5f).size();
    }

    /** Same payload, same coordinates. Only a recent point on the correct item's path may match. */
    public static void checkPath(String id, Vec3 feet, ClientboundLevelParticlesPacket sample) {
        var effect = RuneEffect.named(id);
        var trail = ArmorTrail.update(null, effect, "first", feet);
        Vec3 current = feet;
        for (int t = 1; t <= 6; t++) {
            current = current.add(t < 4 ? .65 : 0, 0, t < 4 ? 0 : .6);
            trail.remember(current);
        }
        if (RuneGeometry.armor(effect, current, current, sample) || !trail.matches(sample, true))
            throw new AssertionError("missed delayed packet around a corner " + id);
        var other = ArmorTrail.update(trail, effect, "spare", current);
        if (other.matches(sample, true)) throw new AssertionError("stale item path " + id);
        for (int t = 0; t < 16; t++) trail.remember(current);
        if (trail.matches(sample, true)) throw new AssertionError("stale stopped path " + id);
    }

    public static void checkCulling(Minecraft mc) {
        var models = new LocalRuneModels();
        var visible = new Frustum(new Matrix4f(), new Matrix4f());
        var boots = List.of("flowing_fall");
        models.tick(1, Vec3.ZERO, new Vec3(0, 0, .22), List.of(), boots);
        var first = models.extract(mc, mc.player, .5f);
        if (first.size() < 7 || first.getFirst().scale() < 1) throw new AssertionError("missing opening cluster");
        visible.prepare(50, 0, 0);
        if (!models.extract(mc, mc.player, .5f, visible).isEmpty()) throw new AssertionError("offscreen submission");
        models.tick(2, Vec3.ZERO, Vec3.ZERO, List.of(), boots);
        visible.prepare(2.8, 0, 0);
        var edge = models.extract(mc, mc.player, .5f, visible);
        // The opening ring is oriented to movement. Frustum culling can remove its first member.
        if (edge.isEmpty() || edge.size() >= first.size() || edge.stream().anyMatch(draw -> first.stream().noneMatch(
                start -> start.position().x == draw.position().x && start.position().z == draw.position().z
                        && start.item() == draw.item() && start.scale() < draw.scale())))
            throw new AssertionError("flower clipped or reset when re-entering view");
        visible.prepare(50, 0, 0);
        models.tick(1 + LocalRuneModels.FLOWER_LIFE, Vec3.ZERO, Vec3.ZERO, List.of(), boots);
        visible.prepare(0, 0, 0);
        if (!models.extract(mc, mc.player, .5f, visible).isEmpty()) throw new AssertionError("offscreen flower never expired");
        System.out.println("RuneCulling passed: offscreen, partial intersection, re-entry and expiration");
    }

    public void check() {
        checking = true;
        digest = 1;
        long dots = simulate();
        long models = frame();
        if (models < 10 || dots < 4000) throw new AssertionError("four-layer test is missing effects");
        System.out.printf("RuneLocal ticks=200 particles=%d models=%d digest=%016x%n", dots, models, digest);
        checking = false;
    }
}
