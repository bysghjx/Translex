package top.iencand.translex.client.rune;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket.RandomizationType;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;

/** A bounded visual trace. Only offsets and public visual properties cross the export boundary. */
final class RuneClip {
    static final int DURATION = 200;
    static final int MAX_PACKETS = 8192;
    static final int MAX_POINTS = 8192;
    static final int MAX_MODELS = 2400;
    static final int MODELS_PER_TICK = 16;
    private static final Gson GSON = new Gson();

    record Model(int tick, String id, Vec3 offset, float yaw, float pitch, int tint,
                 ItemDisplayContext context, float[] transform) {}

    record Point(double x, double y, double z, double vx, double vy, double vz) {}

    static final class Emission {
        final int tick;
        final long millis;
        final String type;
        final Vec3 offset;
        final float xDist, yDist, zDist, xMaxSpeed, yMaxSpeed, zMaxSpeed;
        final int count;
        final RandomizationType randomization;
        final boolean overrideLimiter, alwaysShow;
        JsonElement data;
        // Null in earlier recordings. A zero-count directed packet also has no points, so don't infer this from points.
        Boolean hidden;
        BootState boots;
        List<Point> points;
        private transient ParticleOptions render;

        Emission(int tick, long millis, Vec3 anchor, ClientboundLevelParticlesPacket packet) {
            this.tick = tick;
            this.millis = millis;
            type = BuiltInRegistries.PARTICLE_TYPE.getKey(packet.particle().getType()).toString();
            offset = new Vec3(packet.x() - anchor.x, packet.y() - anchor.y, packet.z() - anchor.z);
            xDist = packet.xDist();
            yDist = packet.yDist();
            zDist = packet.zDist();
            xMaxSpeed = packet.xMaxSpeed();
            yMaxSpeed = packet.yMaxSpeed();
            zMaxSpeed = packet.zMaxSpeed();
            count = packet.count();
            randomization = packet.randomizationType();
            overrideLimiter = packet.overrideLimiter();
            alwaysShow = packet.alwaysShow();
            render = visual(packet.particle(), anchor);
            // Dust options contain immutable colors and scale. Defer their codecs to the file writer.
            if (!(render instanceof DustParticleOptions || render instanceof DustColorTransitionOptions))
                data = describe(render);
        }

        private static ParticleOptions visual(ParticleOptions options, Vec3 anchor) {
            if (options instanceof SimpleParticleType || options instanceof DustParticleOptions
                    || options instanceof DustColorTransitionOptions || options instanceof ColorParticleOption
                    || options instanceof SpellParticleOption || options instanceof BlockParticleOption
                    || options instanceof SculkChargeParticleOptions || options instanceof ShriekParticleOption) return options;
            if (options instanceof TrailParticleOption trail) {
                Vec3 relative = trail.target().subtract(anchor);
                if (!(relative.lengthSqr() < 64 * 64)) return null;
                return new TrailParticleOption(relative, trail.color(), trail.duration());
            }
            if (options instanceof ItemParticleOption item) {
                // Never serialize the server's item template, names, profiles, lore or arbitrary components.
                var patch = DataComponentPatch.builder();
                var model = item.getItem().get(DataComponents.ITEM_MODEL);
                var color = item.getItem().get(DataComponents.DYED_COLOR);
                if (RuneRules.cosmetic(model) && model.getPath().length() <= 192) patch.set(DataComponents.ITEM_MODEL, model);
                if (color != null) patch.set(DataComponents.DYED_COLOR, color);
                return new ItemParticleOption(item.getType(), new ItemStackTemplate(item.getItem().item().value(), patch.build()));
            }
            // An unknown option may reference entities, world locations or non-visual data. Keep just its type.
            return null;
        }

        private static JsonElement describe(ParticleOptions option) {
            if (option == null || option instanceof SimpleParticleType) return null;
            if (option instanceof ItemParticleOption item) {
                var obj = new JsonObject();
                obj.addProperty("item", BuiltInRegistries.ITEM.getKey(item.getItem().item().value()).toString());
                var id = item.getItem().get(DataComponents.ITEM_MODEL);
                if (RuneRules.cosmetic(id)) obj.addProperty("model", id.toString());
                var tint = item.getItem().get(DataComponents.DYED_COLOR);
                if (tint != null) obj.addProperty("tint", tint.rgb());
                return obj;
            }
            return ParticleTypes.CODEC.encodeStart(JsonOps.INSTANCE, option).result().orElse(null);
        }

        /** Rebuild only explicitly supported visual options, never arbitrary item components. */
        private boolean restore() {
            Identifier id = Identifier.parse(type);
            if (!id.getNamespace().equals("minecraft")) return false;
            var kind = BuiltInRegistries.PARTICLE_TYPE.getOptional(id).orElse(null);
            if (kind instanceof SimpleParticleType simple) {
                render = simple;
            } else if (data != null && data.isJsonObject()) {
                var obj = data.getAsJsonObject();
                if (kind == ParticleTypes.ITEM) {
                    var itemId = Identifier.parse(obj.get("item").getAsString());
                    if (!itemId.getNamespace().equals("minecraft")) return false;
                    var base = BuiltInRegistries.ITEM.getOptional(itemId).orElseThrow();
                    var patch = DataComponentPatch.builder();
                    if (obj.has("model")) {
                        var model = Identifier.parse(obj.get("model").getAsString());
                        if (!RuneRules.cosmetic(model) || model.getPath().length() > 192) return false;
                        patch.set(DataComponents.ITEM_MODEL, model);
                    }
                    if (obj.has("tint")) patch.set(DataComponents.DYED_COLOR, new DyedItemColor(obj.get("tint").getAsInt()));
                    render = new ItemParticleOption(ParticleTypes.ITEM, new ItemStackTemplate(base, patch.build()));
                } else if (kind != null && type.equals(obj.get("type").getAsString()) && switch (id.getPath()) {
                    case "dust", "dust_color_transition", "entity_effect", "effect", "instant_effect", "sculk_charge",
                            "shriek", "block", "falling_dust", "block_crumble", "dust_pillar", "trail", "tinted_leaves" -> true;
                    default -> false;
                }) {
                    var parsed = ParticleTypes.CODEC.parse(JsonOps.INSTANCE, obj).result().orElse(null);
                    if (parsed instanceof TrailParticleOption t && (t.duration() < 1 || t.duration() > 200)) return false;
                    if (parsed != null && parsed.getType() == kind) render = visual(parsed, Vec3.ZERO);
                }
            }
            return render != null;
        }

        boolean playable() { return render != null; }

        // 26.3 has per-axis speed and three distributions. A zero count encodes one directed particle.
        void play(Vec3 anchor, RandomGenerator rng, LocalRuneParticles output) {
            play(anchor, rng, output, 0);
        }

        void play(Vec3 anchor, RandomGenerator rng, LocalRuneParticles output, float rotation) {
            if (render == null || output.remaining() == 0) return;
            ParticleOptions particle = render;
            if (particle instanceof TrailParticleOption trail) {
                particle = new TrailParticleOption(anchor.add(trail.target().yRot(rotation)), trail.color(), trail.duration());
            }
            // Reuse the same vanilla rotation for every point and velocity in this emission.
            double cos = rotation == 0 ? 1 : Mth.cos(rotation), sin = rotation == 0 ? 0 : Mth.sin(rotation);
            if (points != null && !points.isEmpty()) {
                for (int i = 0; i < points.size() && output.remaining() > 0; i++) {
                    var p = points.get(i);
                    emit(output, particle, anchor, p.x, p.y, p.z, cos, sin, p.vx, p.vy, p.vz);
                }
                return;
            }
            Vec3 pos = offset;
            if (count == 0) {
                emit(output, particle, anchor, pos.x, pos.y, pos.z, cos, sin,
                        xDist * xMaxSpeed, yDist * yMaxSpeed, zDist * zMaxSpeed);
                return;
            }
            int amount = Math.min(count, LocalRuneParticles.LIMIT);
            for (int i = 0; i < amount && output.remaining() > 0; i++) {
                if (randomization.isAlternative()) {
                    boolean randomSpeed = randomization == RandomizationType.ALTERNATIVE_WITH_SPEED;
                    emit(output, particle, anchor, pos.x + rng.nextDouble() * xDist, pos.y + rng.nextDouble() * yDist,
                            pos.z + rng.nextDouble() * zDist, cos, sin, xMaxSpeed * (randomSpeed ? rng.nextDouble() : 1),
                            yMaxSpeed * (randomSpeed ? rng.nextDouble() : 1), zMaxSpeed * (randomSpeed ? rng.nextDouble() : 1));
                } else {
                    emit(output, particle, anchor, pos.x + rng.nextGaussian() * xDist, pos.y + rng.nextGaussian() * yDist,
                            pos.z + rng.nextGaussian() * zDist, cos, sin, rng.nextGaussian() * xMaxSpeed,
                            rng.nextGaussian() * yMaxSpeed, rng.nextGaussian() * zMaxSpeed);
                }
            }
        }

        private static void emit(LocalRuneParticles out, ParticleOptions particle, Vec3 anchor, double x, double y, double z,
                                 double cos, double sin, double vx, double vy, double vz) {
            if (cos != 1 || sin != 0) {
                double oldX = x;
                x = oldX * cos + z * sin;
                z = z * cos - oldX * sin;
                if (particle.getType() != ParticleTypes.NOTE) {
                    double oldVx = vx;
                    vx = oldVx * cos + vz * sin;
                    vz = vz * cos - oldVx * sin;
                }
            }
            out.emit(particle, anchor.x + x, anchor.y + y, anchor.z + z, vx, vy, vz);
        }
    }

    final int format = 1;
    final String anchor;
    boolean targeted;
    final Set<String> runes = new LinkedHashSet<>();
    final List<Emission> particles = new ArrayList<>();
    final List<Model> models = new ArrayList<>();
    final List<Float> facing = new ArrayList<>();
    final List<RuneMotion.Sample> motion = new ArrayList<>();
    // Optional self-recording diagnostics. Never store inventory contents, UUIDs or player names.
    record BootState(SkyBlockRunes.BootUpdate source, boolean hasCustomData, boolean rawIdentified,
                     boolean invalidUuid, boolean rawCarpet, boolean displayBridge, boolean carpet, boolean hiding,
                     int steps, int completeRows, String reason, int uuidAge, int corrections,
                     String lastCheck, int offPath, int ambiguous) {}
    record BootSample(boolean equipped, boolean identified, boolean carpet, boolean hiding,
                      boolean displayBridge, boolean flowingFall, int steps, int flowers, int nearFlowers, int flowerProbes,
                      BootState state) {}
    List<BootSample> boots;
    record ArmorSlotState(SkyBlockRunes.BootUpdate update, boolean rawIdentified, boolean identified,
                          boolean bridged, boolean hiding, String original, String reason) {}
    record ArmorSample(ArmorSlotState helmet, ArmorSlotState chest, ArmorSlotState feet) {}
    List<ArmorSample> armor;
    // Diagnostic only. Never turn an ordinary flower or an item drop into a replay model.
    record FlowerSample(int tick, String carrier, String material, int age, boolean mounted, boolean noGravity,
                        boolean grounded, boolean previouslyHidden, Vec3 offset) {}
    List<FlowerSample> flowers;
    record ImpactSample(int tick, boolean blade, boolean identified, boolean selected, int uses, int confirmed,
                        int hurt, int died, int removed, int played, int launched, int attributed, int vetoes,
                        int bowUses, int anonymousArrows, int matchedArrows) {}
    List<ImpactSample> impacts;
    record Cue(int tick, String slot, Vec3 offset) {}
    final List<Cue> cues = new ArrayList<>();
    int ticks;
    int skipped;
    int sampled;

    RuneClip(boolean other) { anchor = other ? "other" : "self"; }

    Emission particle(long millis, Vec3 anchor, ClientboundLevelParticlesPacket packet) {
        if (particles.size() >= MAX_PACKETS || packet.count() < 0 || !(anchor.distanceToSqr(packet.x(), packet.y(), packet.z()) <= 64)
                || !Float.isFinite(packet.xDist()) || !Float.isFinite(packet.yDist()) || !Float.isFinite(packet.zDist())
                || !Float.isFinite(packet.xMaxSpeed()) || !Float.isFinite(packet.yMaxSpeed()) || !Float.isFinite(packet.zMaxSpeed())) {
            skipped++;
            return null;
        }
        var event = new Emission(ticks, millis, anchor, packet);
        particles.add(event);
        return event;
    }

    void point(Emission emission, Vec3 anchor, double x, double y, double z, double vx, double vy, double vz) {
        if (sampled >= MAX_POINTS || !(anchor.distanceToSqr(x, y, z) <= 32 * 32)
                || !Double.isFinite(vx) || !Double.isFinite(vy) || !Double.isFinite(vz)) {
            skipped++;
            return;
        }
        if (emission.points == null) emission.points = new ArrayList<>(Math.clamp(emission.count, 1, 16));
        emission.points.add(new Point(x - anchor.x, y - anchor.y, z - anchor.z, vx, vy, vz));
        sampled++;
    }

    void model(Vec3 anchor, Entity entity, Identifier id) {
        if (id.getPath().length() > 192) return;
        var offset = entity.position().subtract(anchor);
        if (!(offset.lengthSqr() <= 64)) return;
        int tint = -1;
        float[] matrix = null;
        var context = ItemDisplayContext.NONE;
        if (entity instanceof Display.ItemDisplay display) {
            var stack = display.getSlot(0).get();
            var dye = stack.get(DataComponents.DYED_COLOR);
            if (dye != null) tint = dye.rgb();
            if (display.itemRenderState() != null) context = display.itemRenderState().itemTransform();
            var state = display.renderState();
            // Read the latest server transform, without updating vanilla's interpolation progress.
            // ItemDisplayRenderer rotates the submitted item by a further half turn after the display transform.
            if (state != null) matrix = state.transformation().get(1).getMatrixCopy().rotateY((float) Math.PI).get(new float[16]);
        }
        if (matrix != null) for (float n : matrix) if (!Float.isFinite(n)) return;
        models.add(new Model(ticks, id.toString(), offset, entity.getYRot(), entity.getXRot(), tint, context, matrix));
    }

    boolean empty() { return particles.isEmpty() && models.isEmpty(); }
    // An automatic capture can save both a raw file and a library entry on two writer threads.
    synchronized String json() {
        for (var event : particles) {
            if (event.data == null && (event.render instanceof DustParticleOptions || event.render instanceof DustColorTransitionOptions))
                event.data = Emission.describe(event.render);
        }
        return GSON.toJson(this);
    }

    static RuneClip decode(String json) {
        var root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        if (root.get("format").getAsInt() != 1) throw new IllegalArgumentException("Unsupported rune recording");
        int duration = root.get("ticks").getAsInt();
        if (duration < 1 || duration > DURATION || root.getAsJsonArray("particles").size() > MAX_PACKETS
                || root.getAsJsonArray("models").size() > MAX_MODELS) throw new IllegalArgumentException("Clip exceeds limits");
        var copy = new RuneClip("other".equals(root.get("anchor").getAsString()));
        copy.targeted = root.has("targeted") && root.get("targeted").getAsBoolean();
        copy.ticks = duration;
        int previous = -1;
        for (var element : root.getAsJsonArray("particles")) {
            var p = GSON.fromJson(element, Emission.class);
            if (p.tick < previous || p.tick < 0 || p.tick >= duration || p.count < 0 || p.randomization == null
                    || !bounded(p.offset, 8.01) || !finite(p.xDist, p.yDist, p.zDist, p.xMaxSpeed, p.yMaxSpeed, p.zMaxSpeed))
                throw new IllegalArgumentException("Invalid particle recording");
            previous = p.tick;
            if (p.points != null) {
                if ((copy.sampled += p.points.size()) > MAX_POINTS) throw new IllegalArgumentException("Too many points");
                for (Point point : p.points) {
                    if (!bounded(new Vec3(point.x, point.y, point.z), 32.01) || !finite(point.vx, point.vy, point.vz))
                        throw new IllegalArgumentException("Invalid recorded point");
                }
            }
            if (p.restore()) copy.particles.add(p);
            else copy.skipped++;
        }
        previous = -1;
        int atTick = 0;
        for (var element : root.getAsJsonArray("models")) {
            var model = GSON.fromJson(element, Model.class);
            atTick = model.tick != previous ? 1 : atTick + 1;
            if (model.tick < previous || model.tick < 0 || model.tick >= duration || atTick > MODELS_PER_TICK
                    || !bounded(model.offset, 8.01) || !RuneRules.cosmetic(Identifier.parse(model.id))
                    || model.id.length() > 220 || !Float.isFinite(model.yaw) || !Float.isFinite(model.pitch)
                    || model.context == null) throw new IllegalArgumentException("Invalid cosmetic model");
            if (model.transform != null) {
                if (model.transform.length != 16) throw new IllegalArgumentException("Invalid transform");
                for (float x : model.transform) if (!Float.isFinite(x) || Math.abs(x) > 64)
                    throw new IllegalArgumentException("Invalid transform values");
            }
            previous = model.tick;
            copy.models.add(model);
        }
        if (root.has("facing")) for (var angle : root.getAsJsonArray("facing")) {
            float yaw = angle.getAsFloat();
            if (copy.facing.size() >= duration || !Float.isFinite(yaw)) throw new IllegalArgumentException("Invalid rotation");
            copy.facing.add(yaw);
        }
        if (root.has("motion")) {
            var samples = root.getAsJsonArray("motion");
            if (!samples.isEmpty() && samples.size() != duration) throw new IllegalArgumentException("Incomplete motion track");
            for (var sample : samples) {
                if (!sample.isJsonObject()) throw new IllegalArgumentException("Invalid motion sample");
                var fields = sample.getAsJsonObject();
                for (String name : List.of("dx", "dy", "dz", "pitch", "headYaw")) {
                    if (!fields.has(name) || !fields.get(name).isJsonPrimitive() || !fields.getAsJsonPrimitive(name).isNumber())
                        throw new IllegalArgumentException("Missing motion value");
                }
                for (String name : List.of("grounded", "crouching", "sprinting")) {
                    if (!fields.has(name) || !fields.get(name).isJsonPrimitive() || !fields.getAsJsonPrimitive(name).isBoolean())
                        throw new IllegalArgumentException("Missing motion flag");
                }
                copy.motion.add(GSON.fromJson(sample, RuneMotion.Sample.class));
            }
        }
        if (root.has("cues")) for (var element : root.getAsJsonArray("cues")) {
            var cue = GSON.fromJson(element, Cue.class);
            if (copy.cues.size() >= DURATION * 3 || cue.tick < 0 || cue.tick >= duration || !bounded(cue.offset, 16.01))
                throw new IllegalArgumentException("Invalid cue");
            RunePart.forKey(cue.slot);
            copy.cues.add(cue);
        }
        if (copy.empty()) throw new IllegalArgumentException("No supported visuals");
        return copy;
    }

    private static boolean bounded(Vec3 v, double range) { return v != null && v.lengthSqr() <= range * range; }
    private static boolean finite(double... components) {
        for (double d : components) if (!Double.isFinite(d) || Math.abs(d) > 256) return false;
        return true;
    }
}
