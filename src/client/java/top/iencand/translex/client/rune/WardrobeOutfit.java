package top.iencand.translex.client.rune;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import top.iencand.translex.client.config.ModConfig;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Snapshot targets once. Rendering, searching and clicks in the catalogue never equip an item. */
final class WardrobeOutfit {
    record Target(RuneBindings.Equipped item, ItemStack stack, boolean inHand) {
        boolean bindable() { return item != null && item.bindable(); }
        String key() { return bindable() ? item.key() : ""; }
    }

    private final Map<RunePart, Target> targets = new EnumMap<>(RunePart.class);
    private final Map<RunePart, String> trial = new EnumMap<>(RunePart.class);
    private ModConfig.Draft draft;
    private ModConfig.OwnRuneMode initialMode;
    private Map<String, String> initial;
    private final RunePart held;
    private static final Target EMPTY = new Target(null, ItemStack.EMPTY, false);

    WardrobeOutfit(Minecraft mc) {
        var current = RuneBindings.current();
        for (var part : RunePart.values()) {
            var item = current.get(part.options.key());
            if (item == null) continue;
            var slot = equipmentSlot(part);
            targets.put(part, new Target(item, mc.player.getItemBySlot(slot).copy(), slot == EquipmentSlot.MAINHAND));
        }
        ItemStack stack = mc.player.getMainHandItem();
        var hand = RuneBindings.held(stack);
        held = hand == null ? null : hand.part();
        if (hand != null) targets.put(held, new Target(hand.item(), stack.copy(), true));
        reload();
    }

    static EquipmentSlot equipmentSlot(RunePart part) {
        return switch (part) {
            case HELMET -> EquipmentSlot.HEAD;
            case CHEST -> EquipmentSlot.CHEST;
            case BOOTS -> EquipmentSlot.FEET;
            default -> EquipmentSlot.MAINHAND;
        };
    }

    RunePart first() {
        if (held != null) return held;
        for (var part : List.of(RunePart.CHEST, RunePart.HELMET, RunePart.BOOTS))
            if (target(part).bindable()) return part;
        return RunePart.CHEST;
    }

    Target target(RunePart part) { return targets.getOrDefault(part, EMPTY); }
    boolean heldArmor(RunePart part) {
        return target(part).inHand && equipmentSlot(part) != EquipmentSlot.MAINHAND;
    }

    void reload() {
        draft = ModConfig.createDraft();
        initial = Map.copyOf(draft.config().itemRunes);
        initialMode = mode();
        trial.clear();
    }

    ModConfig.OwnRuneMode mode() {
        return draft.config().hideOwnSkyBlockRunes ? ModConfig.OwnRuneMode.ALL
                : draft.config().replaceBoundRunes ? ModConfig.OwnRuneMode.BOUND : ModConfig.OwnRuneMode.ORIGINAL;
    }

    void mode(ModConfig.OwnRuneMode mode) { draft.config().ownRuneMode(mode); }

    boolean bound(RunePart part) { return draft.config().itemRunes.containsKey(target(part).key()); }

    String originalEffect(RunePart part, boolean chinese) {
        var target = target(part);
        String look = target.bindable() ? selection(part) : part.get(draft.config().localRunes);
        return RuneBindings.originalEffect(target.item(), part, mode(), draft.config().itemRunes.get(target.key()),
                look, chinese).getString();
    }

    String selection(RunePart part) {
        var target = target(part);
        if (!target.bindable()) return trial.getOrDefault(part, "off");
        return RuneBindings.selected(part, target.key(), draft.config().localRunes, draft.config().itemRunes);
    }

    void set(RunePart part, String value) {
        var target = target(part);
        if (target.bindable()) RuneBindings.set(draft.config().itemRunes, target.key(), value);
        else trial.put(part, value);
    }

    void unbind(RunePart part) {
        draft.config().itemRunes.remove(target(part).key());
        trial.remove(part);
    }

    boolean dirty() { return initialMode != mode() || !initial.equals(draft.config().itemRunes); }

    boolean pendingOriginal() {
        if (mode() != ModConfig.OwnRuneMode.ORIGINAL) return false;
        for (var target : targets.values()) {
            if (!target.bindable() || !target.item.runed()) continue;
            String value = draft.config().itemRunes.get(target.key());
            if (value != null && !"off".equals(value)) return true;
        }
        return false;
    }

    ModConfig.DraftCommit save() {
        var result = ModConfig.commitDraft(draft);
        if (result.saved()) reload();
        return result;
    }
}
