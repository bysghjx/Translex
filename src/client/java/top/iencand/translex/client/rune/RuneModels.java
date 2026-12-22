package top.iencand.translex.client.rune;

import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** Item models in the Hypixel pack. Only inspect the cosmetic carrier, never a player's gear or a GUI. */
final class RuneModels {
    private RuneModels() {}

    static Identifier model(Entity entity) {
        if (entity instanceof Display.ItemDisplay display) return model(display.getSlot(0).get());
        if (entity instanceof ArmorStand stand && stand.isInvisible()) {
            Identifier head = model(stand.getItemBySlot(EquipmentSlot.HEAD));
            if (head != null) return head;
            Identifier hand = model(stand.getMainHandItem());
            return hand != null ? hand : model(stand.getOffhandItem());
        }
        if (entity instanceof ItemEntity item) return model(item.getItem());
        return null;
    }

    private static Identifier model(ItemStack stack) {
        Identifier id = stack.isEmpty() ? null : stack.get(DataComponents.ITEM_MODEL);
        return RuneRules.cosmetic(id) ? id : null;
    }

    /** Some cosmetic emitters use an ordinary visible item on a temporary non-pickup carrier.
     * Real ground items, named stands and customized display stacks are never inferred from the material. */
    static Item decorativeItem(Entity entity) {
        if (entity.tickCount > 32 || entity.hasCustomName()) return null;
        double moved = entity.position().distanceToSqr(entity.oldPosition());
        if (entity.getVehicle() == null && (moved < 1e-5 || moved > 4)) return null;
        ItemStack stack;
        if (entity instanceof Display.ItemDisplay display) stack = display.getSlot(0).get();
        else if (entity instanceof ArmorStand stand && stand.isInvisible() && stand.isMarker()) {
            stack = stand.getItemBySlot(EquipmentSlot.HEAD);
            if (stack.isEmpty()) stack = stand.getMainHandItem();
            if (stack.isEmpty()) stack = stand.getOffhandItem();
        } else return null;
        return stack.isEmpty() || stack.getCount() != 1 || !stack.getComponentsPatch().isEmpty() ? null : stack.getItem();
    }

    static RuneRule identify(Identifier model) {
        if (model == null || !model.getNamespace().equals("hypixel_skyblock")) return null;
        RuneEffect builtin = builtin(model);
        return builtin != null ? builtin : RuneRules.model(model);
    }

    static RuneEffect builtin(Identifier model) {
        return BUILTIN.get(model);
    }

    static final List<Identifier> SNOWFLAKES = variants("taylor/winter26/snowflake_large", 3, "");
    static final List<Identifier> PUMPKINS = variants("bundles/halloween26/pumpkin_", 3, "_tintable");
    static final List<Identifier> PETALS = variants("taylor/fall26/flower_petal_", 8, "_tintable");
    static final List<Identifier> FLOWERS = List.of("globe_thistle", "bell", "large", "daisy_small", "tulip")
            .stream().map(name -> cosmetic("taylor/fall26/flower_" + name + "_tintable")).toList();
    private static final Map<Identifier, RuneEffect> BUILTIN = new HashMap<>();
    static {
        SNOWFLAKES.forEach(id -> BUILTIN.put(id, RuneEffect.SNOWRIDER));
        PUMPKINS.forEach(id -> BUILTIN.put(id, RuneEffect.PRANCING_PUMPKIN));
        FLOWERS.forEach(id -> BUILTIN.put(id, RuneEffect.FLOWING_FALL));
        PETALS.forEach(id -> BUILTIN.put(id, RuneEffect.EXPLOSIFALL));
    }

    private static List<Identifier> variants(String prefix, int count, String suffix) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> cosmetic(prefix + i + suffix)).toList();
    }

    private static Identifier cosmetic(String path) {
        return Identifier.fromNamespaceAndPath("hypixel_skyblock", "item/cosmetic/" + path);
    }
}
