package top.iencand.translex.client.rune;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Only server rune IDs belong here. Local recordings, lobby looks and the "off" choice are not server rules. */
public final class OtherRuneFilter {
    private static final Pattern ID = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    // Keep inactive user rules across reloads, including when their file is temporarily missing.
    public static final int MAX_IDS = 512;

    private OtherRuneFilter() {}

    /** Accept the same aliases for packet recognition, user input and the shared appearance catalogue. */
    static String canonical(String id) {
        return switch (id) {
            case "BLOOD" -> "BLOOD_2";
            case "PESTILENCE" -> "ZOMBIE_SLAYER";
            case "END" -> "DRAGON";
            case "MAGICAL" -> "MAGIC";
            case "FLOWERY_CARPET" -> "FLOWER_CARPET";
            case "GRAND_LEAF-ING" -> "GRAND_LEAFING";
            case "PRANCIN'_PUMPKIN" -> "PRANCING_PUMPKIN";
            case "SNOW_RIDER" -> "SNOWRIDER";
            case "FADING_WHITE", "FADING_BLUE", "FADING_GREEN" -> "AXE_" + id;
            case "FADING_RAINBOW" -> "AXE_RAINBOW";
            case "BARKSHATTER" -> "AXE_SHATTER";
            case "SOUL_SLICE" -> "AXE_SOUL_SLICE";
            default -> id;
        };
    }

    public static String normalize(String raw) {
        if (raw == null || raw.length() > 64) throw new IllegalArgumentException("Invalid rune ID");
        String id = canonical(raw.toUpperCase(Locale.ROOT));
        if (!ID.matcher(id).matches()) throw new IllegalArgumentException("Invalid rune ID");
        return id;
    }

    public static void validate(Set<String> ids) {
        if (ids == null || ids.size() > MAX_IDS) throw new IllegalArgumentException("Invalid rune selection");
        for (String id : ids) if (!normalize(id).equals(id)) throw new IllegalArgumentException("Expected canonical rune ID");
    }

    public record Catalog(List<RunePart.Options> groups, Map<String, RunePart.Choice> named) {
        public Set<String> ids() { return named.keySet(); }
    }

    /** Published together with the rules, so WebUI and the game see the same complete snapshot. */
    static Catalog build(Map<String, RunePart> extra) {
        var groups = new ArrayList<RunePart.Options>();
        var named = new LinkedHashMap<String, RunePart.Choice>();
        for (var part : RunePart.values()) {
            var options = part.options;
            var entries = new ArrayList<RunePart.Choice>();
            for (var choice : options.choices()) {
                if (choice.value().equals("off")) continue;
                String id = normalize(choice.value());
                entries.add(new RunePart.Choice(id, choice.en(), choice.zh()));
                named.put(id, entries.getLast());
            }
            extra.entrySet().stream().filter(e -> e.getValue() == part).map(Map.Entry::getKey).sorted().forEach(id -> {
                entries.add(new RunePart.Choice(id, id, id));
                named.put(id, entries.getLast());
            });
            groups.add(new RunePart.Options(options.key(), options.en(), options.zh(), List.copyOf(entries)));
        }
        return new Catalog(List.copyOf(groups), java.util.Collections.unmodifiableMap(named));
    }

    public static Catalog catalog() { return RuneRules.catalog(); }
}
