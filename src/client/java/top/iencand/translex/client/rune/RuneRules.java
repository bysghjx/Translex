package top.iencand.translex.client.rune;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import top.iencand.translex.client.TranslexClient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static top.iencand.translex.client.rune.RuneEffect.Trigger;

/** Optional data-only extensions. A failed reload retains the previous complete set. */
final class RuneRules {
    private static final Pattern NAME = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    private static final Set<String> FIELDS = Set.of("slot", "particles", "models");
    private static final int MAX_BYTES = 65536;
    private record Extra(String id, Trigger trigger, Set<ParticleType<?>> types) implements RuneRule {
        @Override public boolean emits(ParticleType<?> type) { return types.contains(type); }
        @Override public boolean matches(ParticleOptions particle) { return types.contains(particle.getType()); }
    }
    private record Rules(Map<String, RuneRule> names, Map<Identifier, RuneRule> models, OtherRuneFilter.Catalog catalog) {}
    private static final Rules BUILTINS = new Rules(Map.of(), Map.of(), OtherRuneFilter.build(Map.of()));
    private static volatile Rules current = BUILTINS;

    private RuneRules() {}

    static RuneRule named(String name) {
        RuneRule extra = current.names.get(name);
        return extra == null ? RuneEffect.named(name) : extra;
    }

    static RuneRule model(Identifier id) { return current.models.get(id); }
    static OtherRuneFilter.Catalog catalog() { return current.catalog; }

    static int reload() {
        try {
            return load(FabricLoader.getInstance().getConfigDir().resolve("translex/rune-rules.json"));
        } catch (IOException | RuntimeException e) {
            TranslexClient.LOGGER.warn("Invalid or unreadable rune-rules.json. Keeping previous rune rules.", e);
            return -1;
        }
    }

    static int load(Path path) throws IOException {
        if (Files.notExists(path)) {
            current = BUILTINS;
            return 0;
        }
        if (Files.size(path) > MAX_BYTES) throw new IllegalArgumentException("Rune rules exceed 64 KiB");
        JsonObject input = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        if (input.size() > 128) throw new IllegalArgumentException("Too many rune rules");
        Map<String, RuneRule> names = new HashMap<>();
        Map<String, RunePart> parts = new HashMap<>();
        Map<Identifier, RuneRule> models = new HashMap<>();
        for (var entry : input.entrySet()) {
            String name = entry.getKey();
            if (!NAME.matcher(name).matches() || RuneEffect.named(name) != null)
                throw new IllegalArgumentException("Invalid or built-in rune ID: " + name);
            JsonObject rule = entry.getValue().getAsJsonObject();
            if (!FIELDS.containsAll(rule.keySet())) throw new IllegalArgumentException("Unknown rule field for " + name);
            var part = RunePart.forKey(string(rule.get("slot")));
            Trigger trigger = switch (part) {
                case HELMET -> Trigger.HEAD;
                case CHEST -> Trigger.CHEST;
                case BOOTS -> Trigger.FEET;
                case BOW -> Trigger.ARROW;
                case WEAPON -> Trigger.KILL;
                case AXE -> Trigger.CHOP;
                case FARMING -> Trigger.HARVEST;
            };
            Set<ParticleType<?>> particles = new HashSet<>();
            for (Identifier id : ids(rule, "particles")) {
                if (!id.getNamespace().equals("minecraft")) throw new IllegalArgumentException("Expected vanilla particle");
                particles.add(BuiltInRegistries.PARTICLE_TYPE.getOptional(id)
                        .orElseThrow(() -> new IllegalArgumentException("Unknown particle: " + id)));
            }
            Set<Identifier> assets = ids(rule, "models");
            if (particles.isEmpty() && assets.isEmpty()) throw new IllegalArgumentException("Empty rule for " + name);
            RuneRule extra = new Extra(name, trigger, Set.copyOf(particles));
            parts.put(name, part);
            for (Identifier id : assets) {
                if (!cosmetic(id) || RuneModels.builtin(id) != null || models.putIfAbsent(id, extra) != null)
                    throw new IllegalArgumentException("Invalid or duplicate cosmetic model: " + id);
            }
            names.put(name, extra);
        }
        current = new Rules(Map.copyOf(names), Map.copyOf(models), OtherRuneFilter.build(parts));
        return names.size();
    }

    static boolean cosmetic(Identifier id) {
        return id != null && id.getNamespace().equals("hypixel_skyblock")
                && id.getPath().startsWith("item/cosmetic/") && !id.getPath().contains("..");
    }

    private static Set<Identifier> ids(JsonObject rule, String key) {
        if (!rule.has(key)) return Set.of();
        var values = rule.getAsJsonArray(key);
        if (values.size() > 32) throw new IllegalArgumentException("Too many " + key);
        Set<Identifier> ids = new HashSet<>();
        for (var value : values) {
            String raw = string(value);
            if (raw.length() > 192 || !raw.contains(":")) throw new IllegalArgumentException("Expected full ID");
            ids.add(Identifier.parse(raw));
        }
        return ids;
    }

    private static String string(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Expected a string");
        return value.getAsString();
    }
}
