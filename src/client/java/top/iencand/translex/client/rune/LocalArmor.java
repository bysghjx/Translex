package top.iencand.translex.client.rune;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** One wearer and one world. All three cosmetic slots share one scan of the bag and cursor. */
final class LocalArmor {
    final Slot helmet = new Slot(this, EquipmentSlot.HEAD, RunePart.HELMET);
    final Slot chest = new Slot(this, EquipmentSlot.CHEST, RunePart.CHEST);
    final LocalBoots boots = new LocalBoots(this);
    private final CustomData[] checked = new CustomData[Inventory.INVENTORY_SIZE + 3];
    private final String[] otherIds = new String[checked.length];
    int clock;

    static EquipmentSlot inventorySlot(int slot) {
        if (slot == LocalBoots.SLOT) return EquipmentSlot.FEET;
        if (slot == EquipmentSlot.HEAD.getIndex(Inventory.INVENTORY_SIZE)) return EquipmentSlot.HEAD;
        if (slot == EquipmentSlot.CHEST.getIndex(Inventory.INVENTORY_SIZE)) return EquipmentSlot.CHEST;
        return null;
    }

    Slot slot(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> helmet;
            case CHEST -> chest;
            case FEET -> boots;
            default -> null;
        };
    }

    boolean known() { return !helmet.key.isEmpty() || !chest.key.isEmpty() || !boots.key.isEmpty(); }

    void clear() {
        helmet.clear();
        chest.clear();
        boots.clear();
    }

    void waiting(Player player) {
        clock++;
        inventoryChanged(player);
        readSlots(player);
    }

    void readSlots(Player player) {
        helmet.current(player);
        chest.current(player);
        boots.current(player);
    }

    ItemStack sample(Player player, int tick) {
        clock = tick;
        inventoryChanged(player);
        return boots.sample(player, tick);
    }

    void inventoryChanged(Player self) {
        if (!known()) return;
        scan(self);
        helmet.checkMove();
        chest.checkMove();
        boots.checkMove();
    }

    // Inventory packet order is significant. Even a transient move through the cursor
    // must revoke the old slot. Only decode components which have actually changed.
    private void scan(Player self) {
        var inventory = self.getInventory();
        for (int i = 0; i < checked.length; i++) {
            ItemStack stack = i < Inventory.INVENTORY_SIZE ? inventory.getItem(i)
                    : i == Inventory.INVENTORY_SIZE ? self.getOffhandItem()
                    : i == Inventory.INVENTORY_SIZE + 1 ? self.containerMenu.getCarried()
                    : self.containerMenu == self.inventoryMenu ? ItemStack.EMPTY : self.inventoryMenu.getCarried();
            CustomData data = stack.isEmpty() ? null : stack.get(DataComponents.CUSTOM_DATA);
            if (checked[i] != data) {
                checked[i] = data;
                otherIds[i] = data == null ? null : RuneBindings.uuid(data.copyTag());
            }
        }
    }

    private boolean elsewhere(String key) {
        // The three keys have different prefixes, but the canonical UUID is always the final 36 characters.
        for (String id : otherIds) if (id != null && key.endsWith(id)) return true;
        return false;
    }

    static class Slot {
        final LocalArmor armor;
        final RuneSlot live;
        private final EquipmentSlot slot;
        private final RunePart part;
        ItemStack observed = ItemStack.EMPTY;
        private ItemStack confirmed = ItemStack.EMPTY, displaced;
        private CustomData displacedData;
        String key = "", original = "", reason = "initial";
        private String equipmentId = "";
        boolean bridged;
        private boolean runed;
        int lastIdentified, generation;
        SkyBlockRunes.BootUpdate source = SkyBlockRunes.BootUpdate.LOCAL;

        Slot(LocalArmor armor, EquipmentSlot slot, RunePart part) {
            this.armor = armor;
            this.slot = slot;
            this.part = part;
            live = new RuneSlot(slot);
        }

        void clear() { clear("cleared"); }

        private void clear(String why) {
            reason = why;
            breakPath();
            key = equipmentId = original = "";
            runed = bridged = false;
            observed = confirmed = ItemStack.EMPTY;
            displaced = null;
            displacedData = null;
            source = SkyBlockRunes.BootUpdate.LOCAL;
        }

        void breakPath() { generation++; }

        void inventory(Player self, SkyBlockRunes.BootUpdate source) {
            observe(self, self.getItemBySlot(slot), source);
        }

        void checkMove() {
            if (!key.isEmpty() && armor.elsewhere(key)) invalidate(observed, "moved");
        }

        RuneClip.ArmorSlotState diagnostics(top.iencand.translex.client.config.ModConfig.RuneSettings settings) {
            return new RuneClip.ArmorSlotState(source, !live.key().isEmpty(), !key.isEmpty(), bridged,
                    settings.hidesOwn(key), RuneEffect.named(original) == null ? "" : original, reason);
        }

        ItemStack current(Player self) {
            ItemStack raw = self.getItemBySlot(slot);
            return observe(self, raw, raw == observed ? source : SkyBlockRunes.BootUpdate.LOCAL);
        }

        private void invalidate(ItemStack raw, String why) {
            clear(why);
            displaced = raw;
            displacedData = raw.get(DataComponents.CUSTOM_DATA);
        }

        boolean displaced(ItemStack raw) {
            return raw == displaced && raw.get(DataComponents.CUSTOM_DATA) == displacedData;
        }

        // Only a real, unambiguous equipped item can establish an identity. Movement and visual
        // packets never establish, extend, suspend or expire it. The editor still reads the raw slot.
        private ItemStack observe(Player self, ItemStack raw, SkyBlockRunes.BootUpdate update) {
            live.read(raw);
            if (displaced(raw)) return ItemStack.EMPTY;
            displaced = null;
            displacedData = null;
            String incoming = live.key();
            boolean changed = !incoming.isEmpty() && !incoming.equals(key);
            if (changed) clear("uuid_change");
            String candidate = changed ? incoming : key;
            boolean wrongId = !equipmentId.isEmpty() && !live.equipmentId().isEmpty()
                    && !equipmentId.equals(live.equipmentId());
            if (!candidate.isEmpty()) {
                if (raw.isEmpty() || live.invalidUuid() || live.part() != part || wrongId) {
                    invalidate(raw, raw.isEmpty() ? "empty" : "conflict");
                    return ItemStack.EMPTY;
                }
                if (changed) armor.scan(self);
                if ((changed || raw != observed) && armor.elsewhere(candidate)) {
                    // During a normal equip the equipment slot can precede removal of the same item from
                    // the bag. Allow that fresh UUID once the duplicate has actually gone.
                    if (changed) return ItemStack.EMPTY;
                    invalidate(raw, "moved");
                    return ItemStack.EMPTY;
                }
                if (!incoming.isEmpty()) {
                    key = incoming;
                    lastIdentified = armor.clock;
                    if (!live.equipmentId().isEmpty()) equipmentId = live.equipmentId();
                    // A partial refresh can include the same UUID and omit just the original rune.
                    // An explicitly different rune on that UUID replaces its old signature.
                    // A direct local replacement is a fresh stack, even if it has the
                    // same UUID. Only compatible server refreshes or in-place loss of
                    // components can reuse the previously confirmed original rune.
                    bridged = runed && !live.runed()
                            && (update != SkyBlockRunes.BootUpdate.LOCAL || raw == observed);
                    if (!bridged) {
                        if (!changed && !original.equals(live.runeId())) breakPath();
                        original = live.runeId();
                        runed = live.runed();
                        if (confirmed.isEmpty() || raw.getItem() != confirmed.getItem()
                                || raw.get(DataComponents.CUSTOM_DATA) != confirmed.get(DataComponents.CUSTOM_DATA)
                                || raw.get(DataComponents.LORE) != confirmed.get(DataComponents.LORE)) confirmed = raw.copy();
                    }
                    reason = bridged ? "rune_missing" : "identified";
                } else if (update == SkyBlockRunes.BootUpdate.LOCAL && raw != observed) {
                    clear("local_swap");
                } else if (live.runed() && (original.isEmpty() || !original.equals(live.runeId()))) {
                    clear("conflict");
                } else {
                    // A newly visible equipment ID can veto a later conflicting write. It is
                    // never used as a positive identifier or a way to create a binding.
                    if (!live.equipmentId().isEmpty()) equipmentId = live.equipmentId();
                    bridged = true;
                    reason = "bridged";
                }
            }
            observed = raw;
            source = update;
            return bridged ? confirmed : raw;
        }
    }
}
