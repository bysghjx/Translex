package top.iencand.translex.client.rune;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The game, WebUI, commands and TOML share the same set of selectable local appearances. */
public enum RunePart {
    HELMET("Helmet", "头盔",
            look("Crowned", "宝石皇冠"), look("Rainy Day", "雨云"), look("Smitten", "爱心"),
            look("Spellbound", "附魔光环"), look("Blazing Sun", "烈日"), look("Antlers", "鹿角")),
    CHEST("Chestplate", "胸甲",
            look("Snowrider", "旋转雪花"), look("Grand Searing", "炽焰螺旋"), look("Grand Freezing", "冰霜螺旋"),
            look("Harmony", "和弦"), look("Enchant", "附魔"), look("Sunny Spiral", "日光菱环"),
            look("Blooming", "繁花"), new Choice("grand_leafing", "Grand Leaf-ing", "樱落"), look("Grand Gardening", "青藤"),
            look("Peafowl", "孔雀尾羽"), look("Turkey", "火鸡尾羽"), new Choice("prancing_pumpkin", "Prancin' Pumpkin", "旋舞南瓜"),
            look("Primal Fear", "幽影"), look("Ornamental", "彩球"), look("Super Pumpkin", "南瓜灯")),
    BOOTS("Boots", "靴子",
            look("Rainbow", "彩虹"), look("Ice Skates", "冰刀"), look("Hot", "熔岩"),
            look("Redstone", "红石"), look("Clouds", "云朵"), look("Sparkling", "星火"),
            look("Tidal", "潮汐"), look("Golden Carpet", "黄金地毯"), look("Rainbow Carpet", "彩虹地毯"),
            look("Flowery Carpet", "花毯"), look("Flowing Fall", "落花"), look("Couture", "流焰"),
            look("Snake", "灵蛇"), look("Endersnake", "末影蛇"), look("Darkness Within", "暗影"), look("Zap", "电光")),
    BOW("Bow", "弓箭",
            look("Fire Spiral", "火焰螺旋"), look("White Spiral", "白色螺旋"), look("Magical", "魔法"),
            look("Ice", "冰雾"), look("Lava", "熔岩"), look("Smokey", "烟雾"), look("Gem", "宝石"),
            look("Golden", "黄金"), look("Wake", "水纹"), look("Slimy", "黏液"), look("Bite", "毒牙"),
            look("End", "末影"), look("Lavatears", "熔岩之泪")),
    WEAPON("Weapon kills", "武器击杀",
            look("Hearts", "爱心"), look("Snow", "飞雪"), look("Music", "音符"), look("Blood", "血花"),
            look("Spirit", "灵魂"), look("Soultwist", "魂旋"), look("Heartsplosion", "爱心爆发"),
            look("Lightning", "闪电"), look("Bark Tunes", "犬吠"), look("Meow Music", "猫鸣"),
            look("Explosifall", "花瓣爆发"), look("Pestilence", "疫尘"), look("Jerry", "杰瑞")),
    AXE("Axe", "斧头",
            look("Fading Blue", "蓝色余晖"), look("Fading Green", "绿色余晖"), look("Fading White", "白色余晖"),
            look("Fading Rainbow", "彩虹余晖"), look("Barkshatter", "碎木"), look("Soul Slice", "魂斩")),
    FARMING("Farming tools", "农具", look("Fiery Burst", "烈焰迸发"));

    public record Choice(String value, String en, String zh) {}
    public record Options(String key, String en, String zh, List<Choice> choices) {}

    public final Options options;
    public final List<String> values;

    RunePart(String en, String zh, Choice... choices) {
        var all = new ArrayList<Choice>();
        all.add(new Choice("off", "Off", "关闭"));
        all.addAll(List.of(choices));
        options = new Options(name().toLowerCase(Locale.ROOT), en, zh, List.copyOf(all));
        values = all.stream().map(Choice::value).toList();
    }

    public static final List<Options> SCHEMA = Arrays.stream(values()).map(part -> part.options).toList();
    public static final int MAX_LAYERS = 4;

    /** The original 70 rune IDs stay stable. Lobby looks and locally recorded styles are separate. */
    public static List<Options> palette() {
        return Arrays.stream(values()).map(part -> new Options(part.options.key(), part.options.en(),
                part.options.zh(), part.choices())).toList();
    }

    public List<Choice> choices() {
        var result = new ArrayList<Choice>();
        result.add(options.choices().getFirst());
        result.addAll(RuneLibrary.choices(this));
        result.addAll(LobbyLooks.choices(this));
        result.addAll(options.choices().subList(1, options.choices().size()));
        return List.copyOf(result);
    }

    public static List<String> layers(String style) {
        if ("off".equals(style)) return List.of();
        return style.indexOf('+') < 0 ? List.of(style) : List.of(style.split("\\+", -1));
    }

    public boolean selectable(String style) {
        return values.contains(style) || LobbyLooks.has(this, style) || RuneLibrary.has(this, style);
    }

    void check(String value) {
        if (value == null || value.length() > 220) throw new IllegalArgumentException("Invalid rune settings");
        var layers = layers(value);
        if (layers.size() > MAX_LAYERS || layers.stream().distinct().count() != layers.size())
            throw new IllegalArgumentException("Duplicate or excessive effects");
        for (String layer : layers) {
            // A removed recording must not make the entire configuration unreadable on startup.
            if ("off".equals(layer) || !(values.contains(layer) || LobbyLooks.has(this, layer)
                    || RuneLibrary.validId(this, layer))) throw new IllegalArgumentException("Unknown rune appearance");
        }
    }

    public Choice choice(String value) {
        int index = values.indexOf(value);
        if (index >= 0) return options.choices().get(index);
        var saved = RuneLibrary.choice(this, value);
        if (saved != null) return saved;
        for (var look : LobbyLooks.choices(this)) if (look.value().equals(value)) return look;
        return new Choice(value, "Missing " + value, "缺失 " + value);
    }

    String shortTitle(String value, boolean chinese) {
        if (value.indexOf('+') < 0 && !"off".equals(value)) {
            var single = choice(value);
            return chinese ? single.zh() : single.en();
        }
        return String.join(" + ", layers(value).stream().map(this::choice)
                .map(c -> chinese ? c.zh() : c.en()).toList());
    }

    public String title(String value, boolean chinese) {
        if (value.contains("+")) {
            return shortTitle(value, chinese);
        }
        var choice = choice(value);
        if (RuneLibrary.validId(this, value) || "off".equals(value)) return chinese ? choice.zh() : choice.en();
        if (chinese && value.startsWith("lobby_")) return choice.zh() + " · " + choice.en().substring("Lobby · ".length());
        return chinese ? choice.zh() + " · " + choice.en() : choice.en();
    }

    private static Choice look(String en, String zh) {
        return new Choice(en.toLowerCase(Locale.ROOT).replace(' ', '_'), en, zh);
    }

    public String get(Map<String, String> selected) {
        return selected.getOrDefault(options.key(), "off");
    }

    public void set(Map<String, String> selected, String value) {
        check(value);
        if ("off".equals(value)) selected.remove(options.key());
        else selected.put(options.key(), value);
    }

    public String toggle(String current, String value) {
        if ("off".equals(value)) return "off";
        var looks = new ArrayList<>(layers(current));
        if (!looks.remove(value)) looks.add(value);
        String updated = looks.isEmpty() ? "off" : String.join("+", looks);
        check(updated);
        return updated;
    }

    public static RunePart forKey(String key) {
        for (RunePart part : values()) if (part.options.key().equals(key)) return part;
        throw new IllegalArgumentException("Unknown rune slot");
    }

    public static void validate(Map<String, String> selected) {
        if (selected == null) throw new IllegalArgumentException("Missing rune settings");
        selected.forEach((key, value) -> forKey(key).check(value));
        selected.values().removeIf("off"::equals);
    }
}
