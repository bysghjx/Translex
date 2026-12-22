package top.iencand.translex.client.rune;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import top.iencand.translex.client.config.ModConfig;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Only a server-issued item UUID identifies a piece of equipment. Never persist its name or item data. */
public final class RuneBindings {
    private static final Pattern COMPACT = Pattern.compile("[0-9a-fA-F]{32}");
    private static final Pattern DASHED = Pattern.compile("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}");
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.FEET, EquipmentSlot.MAINHAND};
    private static volatile Map<String, Equipped> worn = Map.of();
    // Keep the immutable component cache on the game thread. Polling the WebUI snapshot
    // must not copy and parse every equipped item's full NBT several times per second.
    private static RuneSlot[] readers;
    private static int nextRefresh;

    private RuneBindings() {}

    /** A snapshot on the client thread. The WebUI only receives the four equipped slots. */
    public record Equipped(String key, String name, boolean runed, String runeId) {
        public boolean bindable() { return !key.isEmpty(); }
        public String label() {
            return bindable() ? name + "  #" + key.substring(key.length() - 8) : name;
        }
    }

    /** Describe the result of saving the editor, independent of any temporary hover preview. */
    public static Component originalEffect(Equipped item, RunePart part, ModConfig.OwnRuneMode mode,
                                             String binding, String look, boolean chinese) {
        if (item == null || !item.runed()) return Component.empty();
        if (item.runeId().isEmpty()) return Component.translatable("translex.runes.original.unknown");
        var choice = OtherRuneFilter.catalog().named().get(item.runeId());
        String original = choice == null ? item.runeId() : chinese ? choice.zh() : choice.en();
        boolean hide = mode == ModConfig.OwnRuneMode.ALL || mode == ModConfig.OwnRuneMode.BOUND && playable(binding);
        var live = ModConfig.runeSettings();
        boolean pending = hide != live.hidesOwn(item.key()) || hide && !look.equals(live.selected(part, item.key()));
        var message = pending ? Component.translatable("translex.runes.original.pending") : Component.empty();
        if (!hide) return message.append(Component.translatable("translex.runes.original.show", original));
        if (!playable(look)) return message.append(Component.translatable("translex.runes.original.hide", original));
        return message.append(Component.translatable("translex.runes.original.swap", original, part.shortTitle(look, chinese)));
    }

    /** A separate snapshot so a spare armor piece never displaces the worn item in the settings list or WebUI. */
    public record Held(RunePart part, Equipped item) {}

    public static Held held() {
        var client = Minecraft.getInstance();
        return client != null && SkyBlockRunes.inSkyBlock(client) ? held(client.player.getMainHandItem()) : null;
    }

    static Held held(ItemStack stack) {
        if (stack.isEmpty()) return null;
        var reader = new RuneSlot(heldSlot(stack));
        reader.read(stack);
        var part = reader.part();
        return part == null ? null : new Held(part, new Equipped(reader.key(), displayName(stack), reader.runed(), reader.runeId()));
    }

    private static String displayName(ItemStack stack) {
        String name = ChatFormatting.stripFormatting(stack.getHoverName().getString()).strip();
        return name.codePointCount(0, name.length()) > 52 ? name.substring(0, name.offsetByCodePoints(0, 51)) + "…" : name;
    }

    static EquipmentSlot heldSlot(ItemStack stack) {
        if (stack.isEmpty()) return EquipmentSlot.MAINHAND;
        // SkyBlock armor may be represented by a player head, or by an item with custom equipment data.
        var lore = stack.get(DataComponents.LORE);
        if (lore != null) for (var line : lore.lines().reversed()) {
            String text = ChatFormatting.stripFormatting(line.getString()).strip().toUpperCase(Locale.ROOT);
            if (text.endsWith(" HELMET") || text.endsWith(" HAT")) return EquipmentSlot.HEAD;
            if (text.endsWith(" CHESTPLATE")) return EquipmentSlot.CHEST;
            if (text.endsWith(" BOOTS")) return EquipmentSlot.FEET;
        }
        var equippable = stack.get(DataComponents.EQUIPPABLE);
        return equippable == null ? EquipmentSlot.MAINHAND : equippable.slot();
    }

    static String uuid(CompoundTag data) {
        if (data == null) return null;
        var nested = data.getCompound("ExtraAttributes").orElse(null);
        String id = readId(data);
        if (nested == null || !nested.contains("uuid")) return id;
        String legacy = readId(nested);
        if (data.contains("uuid") && (id == null || !id.equals(legacy))) return null;
        return legacy;
    }

    private static String readId(CompoundTag data) {
        if (!data.contains("uuid")) return null;
        var ints = data.getIntArray("uuid").orElse(null);
        if (ints != null && ints.length == 4) return nonZero(UUIDUtil.uuidFromIntArray(ints));
        return normalize(data.getStringOr("uuid", ""));
    }

    private static String normalize(String value) {
        if (COMPACT.matcher(value).matches()) {
            value = value.substring(0, 8) + "-" + value.substring(8, 12) + "-" + value.substring(12, 16)
                    + "-" + value.substring(16, 20) + "-" + value.substring(20);
        } else if (!DASHED.matcher(value).matches()) return null;
        return nonZero(UUID.fromString(value));
    }

    private static String nonZero(UUID uuid) {
        return uuid.getMostSignificantBits() == 0 && uuid.getLeastSignificantBits() == 0 ? null : uuid.toString();
    }

    static String key(RunePart part, String uuid) {
        return uuid == null || part == null ? "" : part.options.key() + "_" + uuid;
    }

    public static RunePart partOf(String key) {
        int split = key == null ? -1 : key.indexOf('_');
        if (split < 1 || key.length() != split + 37) throw new IllegalArgumentException("Invalid rune item key");
        String uuid = key.substring(split + 1);
        if (!uuid.equals(normalize(uuid))) throw new IllegalArgumentException("Invalid rune item UUID");
        return RunePart.forKey(key.substring(0, split));
    }

    public static void set(Map<String, String> items, String key, String style) {
        var part = partOf(key);
        part.check(style);
        // "off" explicitly opts this UUID out of its slot default. Removing the key restores inheritance.
        items.put(key, style);
    }

    public static void validate(Map<String, String> items) {
        if (items == null) throw new IllegalArgumentException("Missing rune item bindings");
        items.forEach((key, style) -> partOf(key).check(style));
    }

    /** A missing or still loading recording cannot by itself justify hiding a server effect. */
    public static boolean playable(String style) {
        if (style == null || "off".equals(style)) return false;
        if (!style.startsWith("saved.")) return true;
        if (style.indexOf('+') < 0) return RuneLibrary.ready(style) != null;
        for (var layer : RunePart.layers(style)) {
            if (!layer.startsWith("saved.") || RuneLibrary.ready(layer) != null) return true;
        }
        return false;
    }

    public static String selected(RunePart part, String key, Map<String, String> defaults, Map<String, String> items) {
        String override = key == null || key.isEmpty() ? null : items.get(key);
        return override == null ? part.get(defaults) : override;
    }

    public static Map<String, Equipped> snapshot() { return worn; }

    static void reset() {
        worn = Map.of();
        readers = null;
        nextRefresh = 0;
    }

    static void tick(Minecraft client) {
        if (client.player == null || client.level == null) {
            if (readers != null) reset();
            return;
        }
        if (nextRefresh-- <= 0) {
            nextRefresh = 4;
            current();
        }
    }

    /** Called on the game thread when opening an editor or issuing a command, even before the first binding. */
    public static Map<String, Equipped> current() {
        var client = Minecraft.getInstance();
        if (client == null || !SkyBlockRunes.inSkyBlock(client)) {
            worn = Map.of();
            readers = null;
            return worn;
        }
        if (readers == null) readers = java.util.Arrays.stream(SLOTS).map(RuneSlot::new).toArray(RuneSlot[]::new);
        var equipment = new LinkedHashMap<String, Equipped>();
        for (int i = 0; i < SLOTS.length; i++) {
            ItemStack stack = client.player.getItemBySlot(SLOTS[i]);
            if (SkyBlockRunes.displacedArmor(client.player, SLOTS[i], stack)) continue;
            var info = readers[i];
            info.read(stack);
            RunePart part = info.part();
            if (part == null) continue;
            String name = displayName(stack);
            equipment.put(part.options.key(), new Equipped(info.key(), name, info.runed(), info.runeId()));
            if (info.combatWeapon() && part != RunePart.WEAPON)
                equipment.put(RunePart.WEAPON.options.key(), new Equipped(info.weaponKey(), name, info.killRune(),
                        info.killRune() ? info.runeId() : ""));
            if (part == RunePart.AXE) equipment.put(RunePart.FARMING.options.key(), new Equipped(info.cropKey(), name, info.runed(), info.runeId()));
        }
        if (!worn.equals(equipment)) worn = Map.copyOf(equipment);
        return worn;
    }

    static Equipped current(RunePart part) { return current().get(part.options.key()); }
}
