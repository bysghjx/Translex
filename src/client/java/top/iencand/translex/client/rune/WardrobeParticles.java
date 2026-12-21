package top.iencand.translex.client.rune;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.mixin.RuneParticleFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static net.minecraft.core.particles.ParticleTypes.*;

/** Private preview pool. Ask vanilla for the current resource pack's UVs, tint and size once.
 * Simulate lifetimes locally so a dripping/firework particle cannot create children in the level. */
final class WardrobeParticles extends QuadParticleRenderState implements LocalRuneParticles.Sink {
    private static final int LIMIT = 480;
    static final int MAX_LIFE = 26;
    private final Camera camera = new Camera();
    private final ArrayDeque<Dot> dots = new ArrayDeque<>();
    private final java.util.Random random = new java.util.Random(1729);
    private Sprite sampled;
    private int clock;
    private record Sprite(Identifier atlas, float s, float u0, float u1, float v0, float v1, int color) {}
    private record Dot(Sprite sprite, Vec3 at, Vec3 velocity, double acceleration, int birth, int life) {}

    void reset() {
        clock = 0;
        dots.clear();
        random.setSeed(1729);
    }

    void advance() {
        clock++;
        dots.removeIf(d -> clock - d.birth >= d.life);
    }

    @Override public void add(SingleQuadParticle.Layer layer, float x, float y, float z,
                              float qx, float qy, float qz, float qw, float size, float u0, float u1,
                              float v0, float v1, int argb, int light) {
        if (!Float.isFinite(size) || (argb >>> 24) == 0) return;
        sampled = new Sprite(layer.textureAtlasLocation(), Math.clamp(size, .026f, .28f),
                u0, u1, v0, v1, argb);
    }

    @Override public void add(ParticleOptions option, double x, double y, double z, double vx, double vy, double vz) {
        var client = Minecraft.getInstance();
        if (client.level == null || !Double.isFinite(x+y+z+vx+vy+vz)) return;
        var type = option.getType();
        if (!BuiltInRegistries.PARTICLE_TYPE.getKey(type).getNamespace().equals("minecraft")) return;
        // Never create a world event, entity tracker or particle emitter in a viewport.
        if (type == EXPLOSION_EMITTER || type == ELDER_GUARDIAN || type == VIBRATION) return;
        sampled = null;
        int life = 12;
        try {
            var factory = (RuneParticleFactory) client.particleEngine;
            var particle = factory.translex$makePreviewParticle(option, x, y, z, vx, vy, vz);
            if (particle instanceof SingleQuadParticle quad) {
                quad.extract(this, camera, 1);
                life = Math.clamp(particle.getLifetime(), 5, MAX_LIFE);
            }
        } catch (RuntimeException unavailable) {
            // An unavailable sprite should not break selection or a saved look.
            return;
        }
        if (sampled == null) return;
        double gravity = 0;
        if (type == NOTE || type == HEART) {
            vy += .057;
            life = 13;
        } else if (type == FLAME || type == SMALL_FLAME || type == SOUL_FIRE_FLAME || type == SMOKE || type == WHITE_SMOKE) {
            vy += .019;
            life = 11;
        } else if (falls(type)) {
            gravity = -.005;
            life = Math.min(life, 13);
        } else if (type == DUST || type == DUST_COLOR_TRANSITION) {
            life = Math.min(life, 10);
            // The packet velocity is an input to vanilla's normalized dust drift, not blocks per tick.
            double speed = vx * vx + vy * vy + vz * vz;
            if (speed > .012 * .012) {
                double factor = .012 / Math.sqrt(speed);
                vx *= factor;
                vy *= factor;
                vz *= factor;
            }
            vy += .003;
        }
        var velocity = new Vec3(vx + random.nextGaussian() * .004, vy, vz + random.nextGaussian() * .004);
        if (velocity.lengthSqr() > .25) velocity = velocity.normalize().scale(.5);
        if (dots.size() >= LIMIT) dots.removeFirst();
        dots.addLast(new Dot(sampled, new Vec3(x, y, z), velocity, gravity, clock, life));
    }

    private static boolean falls(ParticleType<?> type) {
        return type == ITEM || type == ITEM_SLIME || type == ITEM_SNOWBALL || type == BLOCK || type == FALLING_DUST
                || type == DRIPPING_LAVA || type == FALLING_LAVA || type == FALLING_WATER || type == LAVA;
    }

    Map<Identifier, List<WardrobeRenderer.Quad>> frame(Vec3 origin, float partial, float height) {
        if (dots.isEmpty()) return Map.of();
        var frame = new HashMap<Identifier, List<WardrobeRenderer.Quad>>();
        // A burst is appended as one age group. Integrate drag once per group, not once per quad.
        int birth = Integer.MIN_VALUE;
        float t = 0;
        double travel = 0;
        Identifier atlas = null;
        List<WardrobeRenderer.Quad> group = null;
        for (var d : dots) {
            if (birth != d.birth) {
                birth = d.birth;
                t = clock - birth + partial;
                travel = (1 - Math.pow(.89, t)) / .11;
            }
            double x = d.at.x - origin.x + d.velocity.x * travel;
            double y = d.at.y - origin.y + d.velocity.y * travel + .5 * d.acceleration * t * t;
            double z = d.at.z - origin.z + d.velocity.z * travel;
            if (x * x + y * y + z * z > 36 || y < -height - .25) continue;
            var s = d.sprite;
            float fade = Math.clamp((1 - t / d.life) * 3, 0, 1);
            int alpha = (int) ((s.color >>> 24) * fade);
            if (alpha < 6) continue;
            var quad = new WardrobeRenderer.Quad((float) x, (float) y, (float) z, s.s * (.65f + .35f * fade),
                    s.u0, s.u1, s.v0, s.v1, (alpha << 24) | (s.color & 0xFFFFFF));
            if (group == null || atlas != s.atlas) {
                atlas = s.atlas;
                group = frame.get(atlas);
                if (group == null) {
                    group = new ArrayList<>(frame.isEmpty() ? dots.size() : 8);
                    frame.put(atlas, group);
                }
            }
            group.add(quad);
        }
        return frame;
    }
}
