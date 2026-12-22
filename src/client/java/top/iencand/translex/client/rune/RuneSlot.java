package top.iencand.translex.client.rune;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import top.iencand.translex.client.config.ModConfig.RuneSettings;

import java.util.Locale;
import java.util.regex.Pattern;

/** Cache each immutable component pair, including misses, so particle packets never parse equipment. */
final class RuneSlot {
    private static final Pattern APPLIED = Pattern.compile("^◆\\s+([A-Za-z '-]{2,32}) Rune (?:[1-3]|I{1,3})$");
    private final EquipmentSlot slot;
    private Item item;
    private CustomData data;
    private ItemLore lore;
    private RuneRule rune;
    private boolean occupied;
    private boolean loose;
    private RunePart handType;
    private String key = "";
    private String weaponKey = "";
    private String cropKey = "";
    private String equipmentId = "";
    private boolean invalidUuid;

    RuneSlot(EquipmentSlot slot) {
        this.slot = slot;
    }

    RuneRule read(ItemStack stack) {
        // An unapplied rune is a player head, and can itself carry the same runes compound.
        if (stack.isEmpty() || (slot == EquipmentSlot.MAINHAND && stack.is(Items.PLAYER_HEAD))) {
            data = null;
            lore = null;
            item = null;
            rune = null;
            handType = null;
            key = "";
            weaponKey = "";
            cropKey = "";
            equipmentId = "";
            invalidUuid = false;
            occupied = true;
            return null;
        }
        CustomData nextData = stack.get(DataComponents.CUSTOM_DATA);
        ItemLore nextLore = stack.get(DataComponents.LORE);
        if (data != nextData || lore != nextLore || item != stack.getItem()) {
            item = stack.getItem();
            data = nextData;
            lore = nextLore;
            occupied = false;
            loose = false;
            handType = null;
            var tag = data == null ? null : data.copyTag();
            rune = resolve(tag, lore);
            if (!loose && slot == EquipmentSlot.MAINHAND && handType == null) {
                // A real rune can be identified before the category line at the bottom of the lore.
                if (lore != null) for (var line : lore.lines()) {
                    handType = typeFromLore(ChatFormatting.stripFormatting(line.getString()).strip());
                    if (handType != null) break;
                }
                if (handType == null && rune != null) handType = switch (rune.trigger()) {
                    case ARROW -> RunePart.BOW;
                    case KILL -> RunePart.WEAPON;
                    case CHOP -> RunePart.AXE;
                    case HARVEST -> RunePart.FARMING;
                    default -> null;
                };
            }
            if (!loose && slot == EquipmentSlot.MAINHAND && handType == null) {
                if (stack.is(Items.BOW) || stack.is(Items.CROSSBOW)) handType = RunePart.BOW;
                else if (stack.is(ItemTags.HOES)) handType = RunePart.FARMING;
                else if (stack.is(ItemTags.AXES)) handType = RunePart.AXE;
                else if (stack.is(ItemTags.SWORDS) || stack.is(ItemTags.SPEARS) || stack.is(Items.MACE)) handType = RunePart.WEAPON;
            }
            String uuid = RuneBindings.uuid(tag);
            if (slot == EquipmentSlot.FEET || slot == EquipmentSlot.HEAD || slot == EquipmentSlot.CHEST
                    || slot == EquipmentSlot.MAINHAND) {
                var extra = tag == null ? null : tag.getCompound("ExtraAttributes").orElse(tag);
                equipmentId = extra == null ? "" : extra.getStringOr("id", "");
                invalidUuid = tag != null && uuid == null && (tag.contains("uuid") || extra.contains("uuid"));
                if (slot == EquipmentSlot.MAINHAND && !loose) {
                    if (witherBlade()) handType = RunePart.WEAPON;
                    else if (handType == null) {
                        if (stack.is(Items.TRIDENT) || stack.is(Items.FISHING_ROD) || offensiveItem(equipmentId)) handType = RunePart.WEAPON;
                        else if (equipmentId.endsWith("_SHORTBOW") || equipmentId.equals("TERMINATOR")) handType = RunePart.BOW;
                    }
                }
            }
            key = RuneBindings.key(part(), uuid);
            weaponKey = handType == RunePart.WEAPON ? key : combatWeapon() ? RuneBindings.key(RunePart.WEAPON, uuid) : "";
            cropKey = handType == RunePart.AXE ? RuneBindings.key(RunePart.FARMING, uuid) : "";
        }
        return rune;
    }

    boolean available(RunePart part) {
        return !occupied && part() == part;
    }

    RunePart part() {
        if (item == null || loose) return null;
        return switch (slot) {
            case MAINHAND -> handType;
            case HEAD -> RunePart.HELMET;
            case CHEST -> RunePart.CHEST;
            case FEET -> RunePart.BOOTS;
            default -> null;
        };
    }

    String key() { return key; }
    /** UUID-scoped key for kill cosmetics, independent of the item's primary rune category. */
    String weaponKey() { return weaponKey; }
    boolean combatWeapon() {
        return slot == EquipmentSlot.MAINHAND && item != null && !loose
                && (handType == RunePart.WEAPON || handType == RunePart.BOW || handType == RunePart.AXE);
    }
    // Fallback for server weapons represented by sticks or other non-weapon models.
    // Never classify by display name or infer the UUID from the type.
    private static boolean offensiveItem(String id) {
        return id.endsWith("_STAFF") || id.endsWith("_SCEPTRE") || id.endsWith("_SCEPTER")
                || id.endsWith("_DAGGER") || id.endsWith("_SPEAR") || id.endsWith("_SCYTHE")
                || id.endsWith("_BOOMERANG") || id.endsWith("_SWORD") || id.endsWith("_KATANA")
                || id.equals("INK_WAND") || id.equals("FIRE_VEIL_WAND") || id.equals("BONEMERANG");
    }
    boolean killRune() { return occupied && (rune == null || rune.trigger() == RuneEffect.Trigger.KILL); }
    String equipmentId() { return equipmentId; }
    boolean witherBlade() {
        return switch (equipmentId) {
            case "HYPERION", "ASTRAEA", "VALKYRIE", "SCYLLA" -> true;
            default -> false;
        };
    }
    boolean invalidUuid() { return invalidUuid; }
    String cropKey() { return cropKey; }
    boolean runed() { return occupied; }
    String runeId() { return rune == null ? "" : rune.id(); }

    /** Equipment packets may arrive between the last tick and this effect. Never reuse a previous slot's decision. */
    boolean stillWornBy(net.minecraft.world.entity.player.Player player) {
        return matchesStack(player.getItemBySlot(slot));
    }

    boolean matchesStack(ItemStack stack) {
        if (stack.isEmpty() || stack.getItem() != item) return false;
        if (stack.get(DataComponents.CUSTOM_DATA) == data && stack.get(DataComponents.LORE) == lore) return true;
        var current = new RuneSlot(slot);
        return current.read(stack) == rune && current.key().equals(key);
    }

    String look(RunePart part, RuneSettings settings) {
        if (part == RunePart.WEAPON && combatWeapon()) {
            if (invalidUuid || killRune() && !settings.hidesOwn(weaponKey)) return "off";
            return settings.selected(RunePart.WEAPON, weaponKey);
        }
        boolean crop = part == RunePart.FARMING && part() == RunePart.AXE;
        if (part() != part && !crop) return "off";
        String id = crop ? cropKey : key;
        if (occupied && !settings.hidesOwn(id)) return "off";
        return settings.selected(part, id);
    }

    private RuneRule resolve(CompoundTag tag, ItemLore lore) {
        if (tag != null) {
            CompoundTag extra = tag.getCompound("ExtraAttributes").orElse(tag);
            String id = extra.getStringOr("id", "");
            if (id.equals("RUNE") || id.equals("UNIQUE_RUNE") || id.contains("_RUNE;")) {
                occupied = true;
                loose = true;
                return null;
            }
            CompoundTag runes = extra.getCompound("runes").orElse(null);
            if (runes != null && !runes.isEmpty()) {
                occupied = true; // Unknown runes also pause the local appearance while server effects are visible.
                for (String key : runes.keySet()) {
                    int level = runes.getIntOr(key, 0);
                    RuneRule effect = RuneRules.named(key);
                    if (level >= 1 && level <= 3 && fits(effect)) return effect;
                }
                return null;
            }
        }
        // Some equipment packets retain only the original, untranslated lore.
        if (lore != null) {
            for (var line : lore.lines()) {
                String text = ChatFormatting.stripFormatting(line.getString()).strip();
                if (!text.startsWith("◆")) continue;
                var match = APPLIED.matcher(text);
                if (match.matches()) {
                    occupied = true;
                    RuneRule effect = RuneRules.named(match.group(1).toUpperCase(Locale.ROOT).replace(' ', '_'));
                    if (fits(effect)) return effect;
                }
            }
        }
        return null;
    }

    private static RunePart typeFromLore(String line) {
        if (line.endsWith(" BOW") || line.endsWith(" SHORTBOW")) return RunePart.BOW;
        if (line.endsWith(" SWORD") || line.endsWith(" LONGSWORD") || line.endsWith(" WEAPON")
                || line.endsWith(" WAND") || line.endsWith(" STAFF") || line.endsWith(" SCEPTRE")
                || line.endsWith(" DAGGER") || line.endsWith(" SPEAR") || line.endsWith(" GAUNTLET")
                || line.endsWith(" FISHING ROD") || line.endsWith(" BOOMERANG")) return RunePart.WEAPON;
        if (line.endsWith(" HOE") || line.endsWith(" FARMING TOOL")) return RunePart.FARMING;
        if (line.endsWith(" AXE")) return RunePart.AXE;
        return null;
    }

    private boolean fits(RuneRule effect) {
        if (effect == null) return false;
        return switch (effect.trigger()) {
            case FEET -> slot == EquipmentSlot.FEET;
            case CHEST -> slot == EquipmentSlot.CHEST;
            case HEAD -> slot == EquipmentSlot.HEAD;
            case ARROW, KILL, CHOP, HARVEST -> slot == EquipmentSlot.MAINHAND;
        };
    }
}
