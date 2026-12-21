package top.iencand.translex.client.rune;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;

import static net.minecraft.core.particles.ParticleTypes.*;

/** A local particle design. Resolve options and sample geometry once, before replacing a live effect. */
final class RuneDesign implements RunePlayback {
    static final int MAX_BYTES = 65_536;
    private static final int MAX_EMITTERS = 16;
    private static final Set<String> ROOT = Set.of("format", "name", "slot", "duration", "emitters");
    private static final Set<String> LAYER = Set.of("shape", "particle", "color", "toColor", "scale", "space",
            "offset", "velocity", "count", "radius", "height", "angle", "spin", "start", "end", "every");

    private final RunePart part;
    private final String name;
    private final int duration;
    private final List<Emitter> emitters;

    private RuneDesign(RunePart part, String name, int duration, List<Emitter> emitters) {
        this.part = part;
        this.name = name;
        this.duration = duration;
        this.emitters = List.copyOf(emitters);
    }

    RunePart part() { return part; }
    String name() { return name; }
    @Override public int duration() { return duration; }
    int emitterCount() { return emitters.size(); }

    static RuneDesign parse(String json) {
        if (json == null || json.length() > MAX_BYTES || json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw error("$", "expected a JSON document of at most 65536 UTF-8 bytes");
        var in = new JsonReader(new StringReader(json));
        in.setStrictness(Strictness.STRICT);
        in.setNestingLimit(4); // document object, emitters array, emitter object, vector
        Fields root;
        try {
            root = new Fields("$", read(in), ROOT);
            if (in.peek() != JsonToken.END_DOCUMENT) throw error("$", "unexpected trailing data");
        } catch (IOException | IllegalStateException e) {
            throw error(in.getPath(), "invalid JSON");
        }
        if (!"translex:effect/1".equals(root.text("format"))) throw error("$.format", "expected translex:effect/1");
        String name = root.text("name");
        if (!RuneLibrary.validName(name)) throw error("$.name", "use 1-32 letters, digits, underscores or hyphens");
        String slot = root.text("slot");
        RunePart part;
        try {
            part = RunePart.forKey(slot);
        } catch (IllegalArgumentException e) {
            throw error("$.slot", "unknown rune slot");
        }
        int duration = root.integer("duration", 40, 1, 400);
        var layers = root.array("emitters");
        if (layers.isEmpty() || layers.size() > MAX_EMITTERS) throw error("$.emitters", "expected 1-16 emitters");
        var emitters = new ArrayList<Emitter>(layers.size());
        int[] budget = new int[duration];
        for (int i = 0; i < layers.size(); i++) {
            var layer = new Fields("$.emitters[" + i + "]", layers.get(i), LAYER);
            var emitter = compile(layer, duration);
            // Staggered layers can each use the full budget when they don't coincide.
            for (int t = emitter.start; t < emitter.end; t += emitter.every) {
                budget[t] += emitter.points.size();
                if (budget[t] > LocalRuneParticles.LIMIT)
                    throw error(layer.path + ".count", "exceeds " + LocalRuneParticles.LIMIT + " particles at tick " + t);
            }
            emitters.add(emitter);
        }
        return new RuneDesign(part, name, duration, emitters);
    }

    private record Point(Vec3 position, Vec3 velocity) {}
    private record Emitter(ParticleOptions particle, List<Point> points, boolean local,
                           int start, int end, int every, double angle, double spin) {}

    @Override
    public void render(int age, Vec3 at, float yaw, LocalRuneParticles out, LocalRuneModels models, RandomGenerator rng) {
        int tick = Math.floorMod(age, duration);
        for (var e : emitters) {
            if (out.remaining() <= 0) return;
            int elapsed = tick - e.start;
            if (elapsed < 0 || tick >= e.end || elapsed % e.every != 0) continue;
            double turn = Math.toRadians((e.local ? yaw : 0) + e.angle + elapsed * e.spin);
            double cos = Math.cos(turn), sin = Math.sin(turn);
            for (var point : e.points) {
                if (out.remaining() <= 0) return;
                Vec3 p = point.position, v = point.velocity;
                out.emit(e.particle, at.x + p.x * cos - p.z * sin, at.y + p.y, at.z + p.x * sin + p.z * cos,
                        v.x * cos - v.z * sin, v.y, v.x * sin + v.z * cos);
            }
        }
    }

    private static Emitter compile(Fields layer, int duration) {
        String shape = layer.text("shape");
        boolean local = switch (layer.text("space", "local")) {
            case "local" -> true;
            case "world" -> false;
            default -> throw error(layer.path + ".space", "expected local or world");
        };
        int start = layer.integer("start", 0, 0, duration - 1);
        int end = layer.integer("end", duration, start + 1, duration);
        int every = layer.integer("every", 1, 1, 400);
        int count = layer.integer("count", shape.equals("point") ? 1 : 8, 1, LocalRuneParticles.LIMIT);
        if (shape.equals("point")) layer.forbid("radius");
        if (!shape.equals("line") && !shape.equals("helix")) layer.forbid("height");
        double radius = layer.number("radius", .5, 0, 8);
        double height = layer.number("height", shape.equals("helix") ? 1 : 0, -8, 8);
        double angle = layer.number("angle", 0, -3600, 3600);
        double spin = layer.number("spin", 0, -360, 360);
        Vec3 offset = layer.vector("offset", 8), velocity = layer.vector("velocity", 1);
        var points = new ArrayList<Point>(count);
        for (int i = 0; i < count; i++) {
            double u = count == 1 ? 0 : (double) i / (count - 1);
            Vec3 p = offset, v = velocity;
            switch (shape) {
                case "point" -> {}
                case "line" -> p = p.add(u * radius, u * height, 0);
                case "ring", "helix" -> {
                    double a = Math.TAU * (shape.equals("ring") ? (double) i / count : u);
                    p = p.add(radius * Math.cos(a), u * height, radius * Math.sin(a));
                }
                case "burst" -> {
                    // A Fibonacci sphere keeps repeated previews identical without consuming world RNG.
                    double y = 1 - (2.0 * i + 1) / count, r = Math.sqrt(1 - y * y);
                    double a = i * Math.PI * (3 - Math.sqrt(5));
                    var direction = new Vec3(r * Math.cos(a), y, r * Math.sin(a));
                    p = p.add(direction.scale(radius));
                    v = v.add(direction.scale(.08));
                }
                default -> throw error(layer.path + ".shape", "expected point, line, ring, helix or burst");
            }
            points.add(new Point(p, v));
        }
        return new Emitter(particle(layer), List.copyOf(points), local, start, end, every, angle, spin);
    }

    private static ParticleOptions particle(Fields layer) {
        String id = layer.text("particle");
        if (id.equals("minecraft:dust") || id.equals("minecraft:dust_color_transition")) {
            float scale = (float) layer.number("scale", 1, .01, 4);
            int color = layer.color("color");
            if (id.equals("minecraft:dust_color_transition"))
                return new DustColorTransitionOptions(color, layer.color("toColor"), scale);
            layer.forbid("toColor");
            return new DustParticleOptions(color, scale);
        }
        ParticleOptions simple = switch (id) {
            case "minecraft:end_rod" -> END_ROD;
            case "minecraft:flame" -> FLAME;
            case "minecraft:small_flame" -> SMALL_FLAME;
            case "minecraft:soul_fire_flame" -> SOUL_FIRE_FLAME;
            case "minecraft:snowflake" -> SNOWFLAKE;
            case "minecraft:heart" -> HEART;
            case "minecraft:cloud" -> CLOUD;
            case "minecraft:smoke" -> SMOKE;
            case "minecraft:white_smoke" -> WHITE_SMOKE;
            case "minecraft:crit" -> CRIT;
            case "minecraft:enchanted_hit" -> ENCHANTED_HIT;
            case "minecraft:enchant" -> ENCHANT;
            case "minecraft:electric_spark" -> ELECTRIC_SPARK;
            case "minecraft:glow" -> GLOW;
            case "minecraft:portal" -> PORTAL;
            case "minecraft:reverse_portal" -> REVERSE_PORTAL;
            case "minecraft:witch" -> WITCH;
            case "minecraft:happy_villager" -> HAPPY_VILLAGER;
            case "minecraft:cherry_leaves" -> CHERRY_LEAVES;
            default -> throw error(layer.path + ".particle", "unsupported particle");
        };
        layer.forbid("color");
        layer.forbid("toColor");
        layer.forbid("scale");
        return simple;
    }

    // Tree deserialization normally overwrites duplicate keys. Reject them while the original path is available.
    private static JsonElement read(JsonReader in) throws IOException {
        return switch (in.peek()) {
            case BEGIN_OBJECT -> {
                in.beginObject();
                var obj = new JsonObject();
                while (in.hasNext()) {
                    String key = in.nextName();
                    if (obj.has(key)) throw error(in.getPath(), "duplicate field");
                    obj.add(key, read(in));
                }
                in.endObject();
                yield obj;
            }
            case BEGIN_ARRAY -> {
                in.beginArray();
                var array = new JsonArray();
                while (in.hasNext()) {
                    if (array.size() >= MAX_EMITTERS) throw error(in.getPath(), "array too long");
                    array.add(read(in));
                }
                in.endArray();
                yield array;
            }
            case STRING -> new JsonPrimitive(in.nextString());
            case NUMBER -> {
                String path = in.getPath();
                try {
                    yield new JsonPrimitive(new BigDecimal(in.nextString()));
                } catch (NumberFormatException e) {
                    throw error(path, "invalid number");
                }
            }
            default -> throw error(in.getPath(), "unexpected JSON value");
        };
    }

    private record Fields(String path, JsonObject obj) {
        Fields(String path, JsonElement value, Set<String> allowed) {
            this(path, value.isJsonObject() ? value.getAsJsonObject() : null);
            if (obj == null) throw error(path, "expected an object");
            for (String key : obj.keySet())
                if (!allowed.contains(key)) throw error(path + "." + key, "unknown field");
        }

        void forbid(String key) {
            if (obj.has(key)) throw error(path + "." + key, "field does not apply here");
        }

        JsonArray array(String key) {
            if (!obj.has(key) || !obj.get(key).isJsonArray()) throw error(path + "." + key, "expected an array");
            return obj.getAsJsonArray(key);
        }

        String text(String key, String fallback) { return obj.has(key) ? text(key) : fallback; }

        String text(String key) {
            if (obj.get(key) instanceof JsonPrimitive value && value.isString()) return value.getAsString();
            throw error(path + "." + key, "expected a string");
        }

        int color(String key) {
            String hex = text(key);
            if (!hex.matches("#[0-9A-Fa-f]{6}")) throw error(path + "." + key, "expected #RRGGBB");
            return Integer.parseInt(hex, 1, 7, 16);
        }

        int integer(String key, int fallback, int min, int max) {
            if (!obj.has(key)) return fallback;
            var n = bounded(obj.get(key), path + "." + key, min, max);
            try {
                return n.intValueExact();
            } catch (ArithmeticException e) {
                throw error(path + "." + key, "expected an integer");
            }
        }

        double number(String key, double fallback, double min, double max) {
            return obj.has(key) ? bounded(obj.get(key), path + "." + key, min, max).doubleValue() : fallback;
        }

        Vec3 vector(String key, int limit) {
            if (!obj.has(key)) return Vec3.ZERO;
            JsonArray a = array(key);
            String field = path + "." + key;
            if (a.size() != 3) throw error(field, "expected [x,y,z]");
            return new Vec3(bounded(a.get(0), field + "[0]", -limit, limit).doubleValue(),
                    bounded(a.get(1), field + "[1]", -limit, limit).doubleValue(),
                    bounded(a.get(2), field + "[2]", -limit, limit).doubleValue());
        }
    }

    private static BigDecimal bounded(JsonElement value, String path, double min, double max) {
        if (value instanceof JsonPrimitive p && p.isNumber()) {
            var n = p.getAsBigDecimal();
            if (n.compareTo(BigDecimal.valueOf(min)) >= 0 && n.compareTo(BigDecimal.valueOf(max)) <= 0) return n;
        }
        throw error(path, "expected a number in [" + min + ", " + max + "]");
    }

    private static IllegalArgumentException error(String path, String reason) {
        // Unknown JSON keys may contain newlines, formatting codes or an entire pasted document.
        String shortPath = path.length() <= 96 ? path : path.substring(0, 93) + "...";
        String safePath = shortPath.replaceAll("[^\\p{L}\\p{N}_.$\\[\\]-]", "?");
        return new IllegalArgumentException(safePath + ": " + reason);
    }
}
