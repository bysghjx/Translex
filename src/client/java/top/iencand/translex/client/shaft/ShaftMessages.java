package top.iencand.translex.client.shaft;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static top.iencand.translex.client.shaft.ShaftConfig.Feature.*;

/** Split the channel envelope before looking at its content. No untrusted text becomes a command. */
final class ShaftMessages {
    static final List<String> GEMS = List.of("Ruby", "Amethyst", "Jade", "Amber", "Sapphire", "Topaz",
            "Jasper", "Peridot", "Onyx", "Opal", "Aquamarine", "Citrine");
    static final List<String> TIERS = List.of("Rough", "Flawed", "Fine", "Flawless");
    private static final Set<String> OTHER = Set.of("Titanium", "Tungsten", "Umber", "Vanguard", "Littlefoot");
    private static final Pattern COLOR = Pattern.compile("(?i)§[0-9a-fklmnorx]");
    private static final Pattern BUTTON = Pattern.compile("^\\[(?:翻译|Translate|T)]\\s*");
    private static final String RANK = "(?:\\[[^]\\r\\n]{1,24}]\\s*)?";
    private static final String PLAYER = "([A-Za-z0-9_]{1,16})";
    private static final Pattern CHANNEL = Pattern.compile("^(?:(Party|Guild|Co-op)\\s*>\\s*|(From)\\s+)"
            + RANK + PLAYER + "\\s*[ቾ⚒]?\\s*" + RANK + ":\\s*(.{1,512})$");
    private static final Pattern ENTRY = Pattern.compile("(?i)^\\[SkyHanni]\\s+You entered an? ([a-z0-9 ()']{2,40}) mineshaft[!.]?$");
    private static final Pattern OCEAN = Pattern.compile("(?i)^\\[SkyOcean][^|\\r\\n]{0,48}?Mineshaft Entered\\s*\\|\\s*"
            + "([a-z ()]{2,36}?)\\s+(One|Two|Three|[123])\\s*\\|\\s*([^|\\r\\n]{0,72})$");
    private static final Pattern SHARE = Pattern.compile("^\\[ShaftComm]\\s+挖到了\\s+([A-Za-z0-9 ()']{2,40}?)\\s+shaft"
            + "(?:\\s*\\[([^]\\r\\n]{1,64})])?[^#\\r\\n]{0,120}#([a-zA-Z0-9]{7})(?:\\s[^\\r\\n]{0,96})?$");
    private static final Pattern CORPSES = Pattern.compile("(?i)[0-9VLUT x,+×]{1,30}");
    private static final Pattern NAMED_CORPSE = Pattern.compile(
            "(?i)^(?:(\\d{1,2})\\s*[x×]?\\s*)?(Lapis|Vanguard|Umber|Tungsten)(?:\\s+Corpse)?(?:\\s*[x×]\\s*(\\d{1,2}))?$");
    private static final Pattern SUFFIX = Pattern.compile("(?i)^(?:[123]|One|Two|Three|Crystal|\\(Crystal\\))$");
    private static final Pattern INVITE = Pattern.compile("^" + RANK + PLAYER
            + " has invited you to join their party!(?:\\s+You have 60 seconds to accept\\.)?(?:\\s+Click here to join!)?$");
    private static final Pattern OTHER_INVITE = Pattern.compile("^" + RANK + PLAYER + " invited " + RANK + PLAYER + " to the party!$");
    private static final Pattern CONFIRM = Pattern.compile("^You (?:have )?joined " + RANK + PLAYER + "['’]s party[!.]$");
    private static final Pattern CLOSED = Pattern.compile("(?i)^(?:[⚠❄!]\\s*)?The mineshaft entrance has caved in[!.]?$");
    private static final Pattern EXIT = Pattern.compile("(?i)^(?:BYE! You got a \\+[\\d,]+ \\w+ Powder bonus for leaving\\b.*"
            + "|(?:☠\\s+)?You froze to death[!.]?)$");
    private static final Pattern DROP = Pattern.compile("^PRISTINE! You found (?:\\S+ )?Flawed ([a-zA-Z]+) Gemstone x([\\d,]{1,12})!$");
    private static final Pattern SACK = Pattern.compile("(?m)^\\s*\\+([\\d,]{1,12})\\s+(?:\\S+\\s+)?"
            + "(Rough|Flawed|Fine|Flawless) ([a-zA-Z]+) Gemstone(?:\\s*\\([^\\r\\n)]*\\))?\\s*$");
    private static final Pattern DECORATION = Pattern.compile("^-{4,}\\s*|\\s*-{4,}$");
    private static final Pattern COMMAND = Pattern.compile("(?i)^!(invite|inv|party|coords|co|warp|w)(?:\\s+#([a-z0-9]{7})(?:_[a-z0-9]{1,64})?)?$");

    record Channel(String name, String sender, String body) {
        boolean listened(ShaftConfig cfg) {
            return cfg.on(switch (name) {
                case "Guild" -> GUILD;
                case "Party" -> PARTY;
                case "Co-op" -> COOP;
                default -> PRIVATE;
            });
        }
        boolean replies(ShaftConfig cfg) {
            return cfg.on(REPLIES) && switch (name) {
                case "Guild" -> cfg.on(GUILD_COMMANDS);
                case "Party" -> cfg.on(PARTY_COMMANDS);
                case "From" -> cfg.on(PRIVATE_COMMANDS);
                default -> false;
            };
        }
    }

    record Mine(String type, String corpses, String id) {
        String base() { return type.split(" ", 2)[0]; }
        String gem() { return GEMS.contains(base()) ? base() : null; }
        boolean allowed(ShaftConfig cfg) {
            return ShaftConfig.contains(cfg.types, type) || ShaftConfig.contains(cfg.types, base());
        }
        Mine combine(Mine other) {
            String name = type.length() >= other.type.length() ? type : other.type;
            return new Mine(name, corpses.isEmpty() ? other.corpses : corpses, id.isEmpty() ? other.id : id);
        }
    }

    record Drop(String gem, int tier, int amount) {}
    record Command(String name, String id) {}

    static String clean(String text) {
        if (text == null || text.length() > 2048) return "";
        if (text.indexOf('§') >= 0) text = COLOR.matcher(text).replaceAll("");
        text = text.strip();
        if (text.startsWith("[")) text = BUTTON.matcher(text).replaceFirst("");
        return text;
    }

    static Channel channel(String text) {
        Matcher match = CHANNEL.matcher(text);
        if (!match.matches()) return null;
        return new Channel(match.group(1) == null ? "From" : match.group(1), match.group(3), match.group(4).strip());
    }

    static Command command(String body) {
        if (!body.startsWith("!")) return null;
        Matcher m = COMMAND.matcher(body);
        return m.matches() ? new Command(m.group(1).toLowerCase(Locale.ROOT), m.group(2)) : null;
    }

    static Mine local(String text, ShaftConfig cfg) {
        if (!text.startsWith("[")) return null;
        if (cfg.on(SKYOCEAN)) {
            var m = OCEAN.matcher(text);
            if (m.matches()) {
                String kind = m.group(1).strip();
                return mine(kind.contains(" ") ? kind : kind + " " + m.group(2), m.group(3), "");
            }
        }
        if (cfg.on(SKYHANNI)) {
            var m = ENTRY.matcher(text);
            if (m.matches()) return mine(m.group(1), "", "");
        }
        return null;
    }

    static Mine shared(String text, ShaftConfig cfg) {
        var m = SHARE.matcher(text);
        if (m.matches()) return mine(m.group(1), m.group(2), m.group(3));
        var entry = local(text, cfg);
        if (entry != null || !cfg.on(KEYWORDS) || cfg.keywords.isBlank()) return entry;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String keyword : cfg.keywords.split("[,，]")) {
            String k = keyword.strip().toLowerCase(Locale.ROOT);
            if (k.isEmpty() || !lower.contains(k)) continue;
            for (String gem : GEMS) if (lower.contains(gem.toLowerCase(Locale.ROOT))) return new Mine(gem, "", "");
            for (String ore : OTHER) if (lower.contains(ore.toLowerCase(Locale.ROOT))) return new Mine(ore, "", "");
        }
        return null;
    }

    private static Mine mine(String raw, String info, String id) {
        if (raw.isBlank()) return null;
        String[] words = raw.strip().split("\\s+", 2);
        String base = words[0].substring(0, 1).toUpperCase(Locale.ROOT) + words[0].substring(1).toLowerCase(Locale.ROOT);
        if (!GEMS.contains(base) && !OTHER.contains(base)) return null;
        if (words.length == 2) {
            if (!SUFFIX.matcher(words[1]).matches()) return null;
            base += switch (words[1].toLowerCase(Locale.ROOT)) {
                case "one", "1" -> " 1";
                case "two", "2" -> " 2";
                case "three", "3" -> " 3";
                default -> " Crystal";
            };
        }
        return new Mine(base, corpses(info), id);
    }

    private static String corpses(String info) {
        if (info == null || info.isBlank()) return "";
        if (CORPSES.matcher(info).matches()) return info.replace(',', ' ').strip().replaceAll(" +", " ");
        var result = new StringBuilder();
        for (String part : info.split("[,+]")) {
            var corpse = NAMED_CORPSE.matcher(part.strip());
            if (!corpse.matches() || (corpse.group(1) != null && corpse.group(3) != null)) return "";
            String count = corpse.group(1) != null ? corpse.group(1) : corpse.group(3);
            if (!result.isEmpty()) result.append(' ');
            result.append(count == null ? "1" : count).append(Character.toUpperCase(corpse.group(2).charAt(0)));
        }
        return result.toString();
    }

    static String inviter(String text, String self) {
        if (!text.contains("invited")) return null;
        var m = INVITE.matcher(DECORATION.matcher(text).replaceAll("").strip());
        if (m.matches()) return m.group(1);
        m = OTHER_INVITE.matcher(text);
        return m.matches() && m.group(2).equalsIgnoreCase(self) ? m.group(1) : null;
    }

    static String partyJoined(String text) {
        var m = CONFIRM.matcher(text);
        return m.matches() ? m.group(1) : null;
    }

    static boolean closed(String text) { return CLOSED.matcher(text).matches(); }
    static boolean exited(String text) { return EXIT.matcher(text).matches(); }

    static Drop pristine(String text) {
        var m = DROP.matcher(text);
        if (!m.matches()) return null;
        int amount = positive(m.group(2));
        return amount > 0 && GEMS.contains(m.group(1)) ? new Drop(m.group(1), 1, amount) : null;
    }

    static List<Drop> sacks(String hover) {
        if (hover == null || hover.length() > 16384) return List.of();
        if (hover.indexOf('§') >= 0) hover = COLOR.matcher(hover).replaceAll("");
        var m = SACK.matcher(hover);
        List<Drop> drops = new ArrayList<>();
        while (m.find() && drops.size() < 64) {
            int tier = TIERS.indexOf(m.group(2));
            int amount = positive(m.group(1));
            // Flawed is reported by PRISTINE itself.
            if (tier != 1 && amount > 0 && GEMS.contains(m.group(3))) drops.add(new Drop(m.group(3), tier, amount));
        }
        return drops;
    }

    private static int positive(String digits) {
        try { return Integer.parseInt(digits.replace(",", "")); }
        catch (NumberFormatException invalid) { return 0; }
    }

    private ShaftMessages() {}
}
