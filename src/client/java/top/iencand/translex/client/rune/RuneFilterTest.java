package top.iencand.translex.client.rune;

import net.minecraft.SharedConstants;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.TrailParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket.RandomizationType;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.config.ModConfig.RuneSettings;

import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;

import static net.minecraft.core.particles.ParticleTypes.*;

public final class RuneFilterTest {
    private static final String WINTER = "hypixel_skyblock:item/cosmetic/taylor/winter26/";

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // A standalone JVM has no world data pack binding item defaults. Only the fixture
        // stacks need component maps here. The Fabric lab also runs against the real bindings.
        for (var item : List.of(Items.DIAMOND_CHESTPLATE, Items.DIAMOND_BOOTS, Items.PLAYER_HEAD, Items.BOW,
                Items.STICK, Items.VILLAGER_SPAWN_EGG)) {
            var holder = item.builtInRegistryHolder();
            if (!holder.areComponentsBound()) holder.bindComponents(DataComponentMap.EMPTY);
        }
        detection();
        equipment();
        itemBindings();
        wardrobeBounds();
        matching();
        carpet();
        delayedEffects();
        for (String file : args) checkCarpetRecording(RuneLibrary.read(java.nio.file.Path.of(file)));
        models();
        otherFilters();
        extensions();
        recording();
        motionTracks();
        crosshair();
        savedLooks();
        RuneDesignTest.check();
        layerBudget();
        motion();
        snowrider();
        int styles = localStyles();
        check(styles == RuneEffect.values().length, "local catalogue and filter count");
        System.out.println("RuneFilterTest passed (" + styles + " local appearances, " + RuneEffect.values().length
                + " built-in rune IDs)");
    }

    private static void detection() {
        check(SkyBlockRunes.inSkyBlock("mc.hypixel.net:25565", null, "§e§lSKYBLOCK"), "colored sidebar");
        check(SkyBlockRunes.inSkyBlock("HYPIXEL.NET.", null, "SKYBLOCK CO-OP"), "co-op");
        check(SkyBlockRunes.inSkyBlock("proxy.test", "Hypixel BungeeCord", "SkyBlock"), "proxy brand");
        check(!SkyBlockRunes.inSkyBlock("mc.hypixel.net", "Hypixel", "BED WARS"), "other game");
        check(!SkyBlockRunes.inSkyBlock("nothypixel.net", null, "SKYBLOCK"), "domain boundary");
        check(!SkyBlockRunes.inSkyBlock("hypixel.net.example", "Fake Hypixel", "SKYBLOCK"), "domain suffix");
        check(!SkyBlockRunes.inSkyBlock("mc.hypixel.net", null, null), "no sidebar");
        check(!SkyBlockRunes.inSkyBlock(null, null, "SKYBLOCK"), "unknown server");
    }

    private static void crosshair() {
        check(!RuneFocus.clearLead(0.0, 0.55), "overlapping players reject even centred particles");
        check(!RuneFocus.clearLead(0.7, 0.95), "ambiguous origin is skipped");
        check(RuneFocus.clearLead(0.3, 1.4), "isolated wearer");
        check(RuneFocus.bodyDistance(Vec3.ZERO, 0, 1.8, 0) == 0, "distance to the whole body");
        check(RuneFocus.inEnvelope(RunePart.HELMET, 2.2, 1.4)
                && !RuneFocus.inEnvelope(RunePart.HELMET, 0.1, 0.2), "separate halo from boots");
        check(RuneFocus.inEnvelope(RunePart.BOOTS, 0.1, 0.2)
                && !RuneFocus.inEnvelope(RunePart.BOOTS, 1.9, 0.2), "separate boots from halo");
        check(!RuneFocus.inEnvelope(null, 1, 3), "wide sample excluded");
        check(RuneFocus.inModelEnvelope(RunePart.CHEST, 0.5, 3.2)
                && !RuneFocus.inModelEnvelope(RunePart.CHEST, 0.5, 4.2), "known orbiting chest models allowed up to 3.8 blocks");
        check(RuneFocus.inModelEnvelope(RunePart.HELMET, 2.2, 2.2)
                && !RuneFocus.inModelEnvelope(RunePart.HELMET, 0.2, 0.2), "model envelope preserves helmet vertical bounds");
        for (int count : new int[]{0, 1}) {
            var packet = new ClientboundLevelParticlesPacket(END_ROD, false, false, 0, 1, 0, 2, 0, 0, 1, count);
            check(RuneFocus.narrow(packet) == (count == 0), "directed movement is not a wide particle cloud");
        }
    }

    private static CompoundTag applied(String key, int level) {
        var data = new CompoundTag();
        var runes = new CompoundTag();
        runes.putInt(key, level);
        data.put("runes", runes);
        return data;
    }

    private static void itemBindings() {
        String first = "cc262925-66d2-491c-bcdb-8967851e4a4a";
        String second = "db709259-05ff-455e-94df-4df975397b06";
        String a = "chest_" + first, b = "chest_" + second;
        var fallback = java.util.Map.of("chest", "harmony");
        var items = new java.util.LinkedHashMap<String, String>();
        RuneBindings.set(items, a, "snowrider+lobby_ice_wings");
        RuneBindings.set(items, b, "grand_searing");
        var visible = new RuneSettings(false, true, fallback, items, false);
        var replace = new RuneSettings(true, false, fallback, items);
        var bound = new RuneSettings(false, false, fallback, items, true);
        check(bound.hidesOwn(a) && !bound.hides(false, a, "SNOWRIDER"), "my UUID binding does not mute someone else");
        check(!bound.hidesOwn("helmet_" + first) && !bound.hidesOwn(""), "no slot-wide or missing UUID match");
        check(!RuneBindings.playable("saved.chest.missing") && RuneBindings.playable("saved.chest.missing+snowrider"),
                "a missing recording by itself must not hide the original rune");
        check(new RuneSettings(false, false, java.util.Map.of(), items).enabled(), "binding alone starts the session");
        var stack = new ItemStack(Items.DIAMOND_CHESTPLATE);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Identical armor"));
        var slot = new RuneSlot(EquipmentSlot.CHEST);
        var data = new CompoundTag();
        data.putString("uuid", first.toUpperCase(java.util.Locale.ROOT).replace("-", ""));
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        slot.read(stack);
        check(slot.key().equals(a) && slot.look(RunePart.CHEST, visible).equals(items.get(a)), "normalize dashless UUID");
        var other = stack.copy();
        var old = new CompoundTag();
        var attrs = new CompoundTag();
        attrs.putString("uuid", second);
        old.put("ExtraAttributes", attrs);
        other.set(DataComponents.CUSTOM_DATA, CustomData.of(old));
        slot.read(other);
        check(slot.key().equals(b) && slot.look(RunePart.CHEST, visible).equals("grand_searing"), "same name, legacy UUID");
        RuneBindings.set(items, b, "off");
        check(!bound.hidesOwn(b) && bound.hidesOwn(a), "disabled individual item keeps its real rune");
        check(slot.look(RunePart.CHEST, visible).equals("off"), "explicit off overrides a default");
        items.remove(b);
        check(slot.look(RunePart.CHEST, visible).equals("harmony"), "unbind restores the slot default");
        slot.read(ItemStack.EMPTY);
        check(slot.key().isEmpty() && slot.look(RunePart.CHEST, replace).equals("off"), "traded away");
        var returned = stack.copy();
        returned.set(DataComponents.CUSTOM_NAME, Component.literal("Renamed"));
        var real = applied("SNOWRIDER", 3);
        real.putIntArray("uuid", UUIDUtil.uuidToIntArray(java.util.UUID.fromString(first)));
        returned.set(DataComponents.CUSTOM_DATA, CustomData.of(real));
        check(slot.read(returned) == RuneEffect.SNOWRIDER && slot.key().equals(a), "same item back with new NBT and name");
        check(slot.look(RunePart.CHEST, visible).equals("off"), "hiding other players does not override our own rune");
        check(slot.look(RunePart.CHEST, replace).equals(items.get(a)), "replace a hidden server rune");
        check(slot.look(RunePart.CHEST, bound).equals(items.get(a)), "single-item replacement with both broad switches off");
        String savedA = items.remove(a);
        check(slot.look(RunePart.CHEST, bound).equals("off") && !bound.hidesOwn(a),
                "slot default alone never hides real gear in selective mode");
        items.put(a, savedA);
        check(slot.look(RunePart.CHEST, visible).equals("off") && items.containsKey(a), "revealing the server rune keeps bindings");
        for (var bad : List.of("", "1-2-3-4-5", "00000000-0000-0000-0000-000000000000", "Same name", first + "_")) {
            var invalid = new CompoundTag();
            invalid.putString("uuid", bad);
            check(RuneBindings.uuid(invalid) == null, "reject invalid identity");
            try {
                RuneBindings.set(items, "chest_" + bad, "snowrider");
                throw new AssertionError("invalid binding key was accepted");
            } catch (IllegalArgumentException expected) { }
        }
        old.putString("uuid", first);
        check(RuneBindings.uuid(old) == null, "conflicting root and legacy identities");
        var missing = new CompoundTag();
        missing.putString("id", "SAME_ITEM_TYPE");
        missing.putString("owner", first);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(missing));
        slot.read(stack);
        check(slot.key().isEmpty() && slot.look(RunePart.CHEST, visible).equals("harmony"), "no guessing by item ID, owner, or name");
        try {
            RuneBindings.set(items, a, "crowned");
            throw new AssertionError("wrong item slot");
        } catch (IllegalArgumentException expected) { }
        var bow = new ItemStack(Items.BOW);
        var bowTag = applied("FIRE_SPIRAL", 3);
        bowTag.putString("uuid", second);
        bow.set(DataComponents.CUSTOM_DATA, CustomData.of(bowTag));
        RuneBindings.set(items, "bow_" + second, "ice");
        var hand = new RuneSlot(EquipmentSlot.MAINHAND);
        check(hand.read(bow) == RuneEffect.FIRE_SPIRAL && hand.look(RunePart.BOW, replace).equals("ice")
                && hand.look(RunePart.WEAPON, replace).equals("off"), "runed bow remains a bow when filtered");
        RuneBindings.set(items, "weapon_" + second, "explosifall");
        check(hand.look(RunePart.WEAPON, visible).equals("explosifall") && hand.look(RunePart.BOW, visible).equals("off")
                && hand.look(RunePart.BOW, bound).equals("ice"), "arrow and kill layers use independent UUID keys");
        for (var id : List.of("MIDAS_STAFF", "SPIRIT_SCEPTRE", "INK_WAND", "FROZEN_SCYTHE", "BONEMERANG")) {
            var spell = new ItemStack(Items.STICK);
            var extra = new CompoundTag();
            extra.putString("id", id);
            extra.putString("uuid", second);
            var root = new CompoundTag();
            root.put("ExtraAttributes", extra);
            spell.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
            hand.read(spell);
            check(hand.part() == RunePart.WEAPON && hand.look(RunePart.WEAPON, bound).equals("explosifall"),
                    "magic item recognized from server ID " + id);
            spell.set(DataComponents.CUSTOM_NAME, Component.literal(id));
            spell.remove(DataComponents.CUSTOM_DATA);
            hand.read(spell);
            check(!hand.combatWeapon() && hand.weaponKey().isEmpty(), "display name alone is never a weapon binding");
        }
        RuneBindings.validate(items);
    }

    private static void wardrobeBounds() {
        var size = top.iencand.translex.client.screen.floating.WindowSize.LARGE;
        for (int w : new int[]{240, 320, 427, 640, 854, 960, 1920}) {
            for (int h : new int[]{164, 180, 200, 240, 360, 480, 540, 1080}) {
                var pane = size.create(w, h).bounds(w, h);
                var layout = WardrobeLayout.of(pane);
                check(layout.stage().width() > 10 && layout.stage().height() > 5, "usable preview size");
                for (var r : List.of(layout.stage(), layout.transport(), layout.tabs(), layout.search(),
                        layout.catalogue(), layout.footer(), layout.card(layout.rows() * layout.columns() - 1))) {
                    check(pane.contains(r.x(), r.y()) && pane.contains(r.x() + r.width() - 1, r.y() + r.height() - 1),
                            "wardrobe scaling " + w + " x " + h + " " + r);
                }
                check(layout.stage().x() + layout.stage().width() < layout.catalogue().x(), "separate viewport and controls");
                check(layout.thumbY(layout.maxRow(503), 503) + layout.thumbHeight(503) ==
                        layout.catalogue().y() + layout.catalogue().height(), "scroll all saved items");
            }
        }
    }

    private static void equipment() {
        var chest = new RuneSlot(EquipmentSlot.CHEST);
        var stack = new ItemStack(Items.DIAMOND_CHESTPLATE);
        check(chest.read(stack) == null && chest.available(RunePart.CHEST), "plain chestplate");
        chest.read(ItemStack.EMPTY);
        check(!chest.available(RunePart.CHEST), "no ghost appearance on empty slot");
        check(chest.read(stack) == null && chest.available(RunePart.CHEST), "re-equip same plain item");
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(applied("SNOWRIDER", 3)));
        check(chest.read(stack) == RuneEffect.SNOWRIDER && !chest.available(RunePart.CHEST), "new rune");
        var old = new CompoundTag();
        old.put("ExtraAttributes", applied("GRAND_SEARING", 3));
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(old));
        check(chest.read(stack) == RuneEffect.GRAND_SEARING, "legacy data and in-place change");
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(applied("FUTURE_RUNE", 3)));
        check(chest.read(stack) == null && !chest.available(RunePart.CHEST), "do not overlay unknown future rune");
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(applied("SNOWRIDER", 0)));
        check(chest.read(stack) == null, "invalid tier");
        stack.remove(DataComponents.CUSTOM_DATA);
        stack.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("§6◆ Snowrider Rune III"))));
        check(chest.read(stack) == RuneEffect.SNOWRIDER, "lore-only item");
        stack.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("◆ Grand ").append("Leaf-ing Rune 3"))));
        check(chest.read(stack) == RuneEffect.GRAND_LEAFING, "formatted numeric tier and alias");
        stack.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("Apply a Snowrider Rune III"))));
        check(chest.read(stack) == null && chest.available(RunePart.CHEST), "ignore incidental text");
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(applied("RAINBOW", 3)));
        check(chest.read(stack) == null, "reject wrong slot");
        var carpet = new RuneSlot(EquipmentSlot.FEET);
        var shoes = new ItemStack(Items.DIAMOND_BOOTS);
        shoes.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("§6◆ Flowery Carpet Rune III"))));
        check(carpet.read(shoes) == RuneEffect.FLOWER_CARPET && carpet.key().isEmpty(), "flower carpet lore without binding");
        shoes.remove(DataComponents.LORE);
        for (String name : List.of("FLOWERY_CARPET", "FLOWER_CARPET")) {
            shoes.set(DataComponents.CUSTOM_DATA, CustomData.of(applied(name, 3)));
            check(carpet.read(shoes) == RuneEffect.FLOWER_CARPET, "server flower carpet alias " + name);
        }
        var weapon = new RuneSlot(EquipmentSlot.MAINHAND);
        var bow = new ItemStack(Items.BOW);
        check(weapon.read(bow) == null && weapon.available(RunePart.BOW) && !weapon.available(RunePart.WEAPON),
                "a clean bow only takes a bow appearance");
        bow.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("◆ End Rune 2"))));
        check(weapon.read(bow) == RuneEffect.DRAGON && !weapon.available(RunePart.BOW), "bow alias");
        var loose = new ItemStack(Items.PLAYER_HEAD);
        loose.set(DataComponents.CUSTOM_DATA, CustomData.of(applied("HEARTS", 3)));
        check(weapon.read(loose) == null && !weapon.available(RunePart.WEAPON), "loose rune in hand");
    }

    private static ClientboundLevelParticlesPacket packet(ParticleOptions type, double x, double y, int count) {
        return new ClientboundLevelParticlesPacket(type, false, false, x, y, 0, 0, 0, 0, 0, count);
    }

    private static void matching() {
        var origin = Vec3.ZERO;
        var emitters = new java.util.IdentityHashMap<net.minecraft.core.particles.ParticleType<?>, Integer>();
        for (var type : net.minecraft.core.registries.BuiltInRegistries.PARTICLE_TYPE)
            for (var rule : RuneEffect.values()) if (rule.emits(type)) emitters.merge(type, 1, Integer::sum);
        System.out.println("RuneAudit types=" + emitters.size() + " shared="
                + emitters.values().stream().filter(n -> n > 1).count() + " dust=" + emitters.get(DUST)
                + " transitions=" + emitters.get(DUST_COLOR_TRANSITION) + " whiteEnd=" + emitters.get(END_ROD));
        var crown = packet(DustParticleOptions.REDSTONE, 0.3, 2.2, 0);
        check(RuneGeometry.armor(RuneEffect.CROWNED, origin, origin, crown), "gem crown above helmet");
        check(!RuneEffect.CROWNED.matches(new DustParticleOptions(0x00ff00, 1)), "leave green markers");
        check(!RuneEffect.SNOWRIDER.matches(DustParticleOptions.REDSTONE)
                && RuneEffect.SNOWRIDER.matches(new DustParticleOptions(0x459ae0, 1)), "snow dust preserves red warnings");
        check(!RuneGeometry.armor(RuneEffect.REDSTONE, origin, origin, crown), "no head particles from boots");
        check(RuneGeometry.armor(RuneEffect.SNOWRIDER, origin, origin, packet(SNOWFLAKE, 0.6, 0.01, 1)),
                "chestplate emits at feet");
        check(!RuneGeometry.armor(RuneEffect.SNOWRIDER, origin, origin, packet(SNOWFLAKE, 0, 3.4, 1)),
                "leave snow above player");
        check(!RuneGeometry.armor(RuneEffect.CROWNED, new Vec3(40, 0, 0), origin, crown), "no teleport bridge");
        check(!RuneGeometry.smallEffect(packet(FLAME, 0, 1, 250)), "large bursts remain visible");
        check(RuneGeometry.nearTrail(origin, new Vec3(5, 0, 0), 2.5, 0.2, 0), "mid-tick arrow trail");
        check(!RuneGeometry.nearTrail(origin, new Vec3(5, 0, 0), 2.5, 1.5, 0), "off the trail");
        check(!RuneGeometry.nearTrail(origin, origin, 0, 0, 0), "grounded arrow");
        check(RuneGeometry.nearKill(origin, 0, 0.8, 0) && !RuneGeometry.nearKill(origin, 3, 0, 0), "kill radius");
        check(RuneGeometry.modelOwner(0.04, 0.09) == null, "indistinguishable snowflakes stay visible");
        check(RuneGeometry.modelOwner(0.04, 1.4) && !RuneGeometry.modelOwner(1.4, 0.04), "nearby distinct owners");
        check(RuneGeometry.modelOwner(7, 9) == null, "no distant ownership guess");
        check(RuneEffect.MUSIC.matchesSound("block.note_block.harp")
                && !RuneEffect.MUSIC.matchesSound("entity.experience_orb.pickup"), "kill sounds");
        check(RuneEffect.BLOOD_2.matches(new BlockParticleOption(BLOCK, Blocks.REDSTONE_BLOCK.defaultBlockState()))
                && !RuneEffect.BLOOD_2.matches(new BlockParticleOption(BLOCK, Blocks.STONE.defaultBlockState())),
                "specific blood material");
        for (RuneEffect rune : RuneEffect.values()) {
            for (var indicator : List.of(CRIT, DAMAGE_INDICATOR, SWEEP_ATTACK, EXPLOSION, FISHING)) {
                check(!rune.matches(indicator), rune + " must preserve " + indicator);
            }
        }
        // 核对 Wiki 补齐的粒子类型、胸甲贴地边界与材质索引一致性
        check(RuneEffect.PRIMAL_FEAR.matches(FIREWORK) && RuneEffect.SPELLBOUND.matches(FIREWORK), "firework coverage");
        check(RuneEffect.GRAND_FREEZING.matches(WHITE_SMOKE) && RuneEffect.GRAND_FREEZING.matches(SMOKE), "freezing smoke");
        check(RuneEffect.ZOMBIE_SLAYER.matches(UNDERWATER), "pestilence void underwater");
        var transition = new DustColorTransitionOptions(0xffaa00, 0xffee55, 1);
        for (var r : List.of(RuneEffect.FLOWER_CARPET, RuneEffect.GOLDEN_CARPET, RuneEffect.TURKEY,
                RuneEffect.GRAND_GARDENING, RuneEffect.ORNAMENTAL, RuneEffect.BLAZING_SUN,
                RuneEffect.ANTLERS, RuneEffect.HEARTSPLOSION)) {
            check(r.matches(transition), r + " accepts dust color transition");
        }
        var groundLeaf = new ClientboundLevelParticlesPacket(CHERRY_LEAVES, false, true, 0.3, -0.05, 0.2, 0, 0, 0, 0, 1);
        var tooLowLeaf = new ClientboundLevelParticlesPacket(CHERRY_LEAVES, false, true, 0.3, -0.35, 0.2, 0, 0, 0, 0, 1);
        check(RuneGeometry.armor(RuneEffect.GRAND_LEAFING, origin, origin, groundLeaf), "chest ground-level leafing");
        check(!RuneGeometry.armor(RuneEffect.GRAND_LEAFING, origin, origin, tooLowLeaf), "chest below ground rejected");
        var leafTrail = new ArmorTrail(RuneEffect.GRAND_LEAFING, "chest_1");
        leafTrail.remember(origin);
        check(leafTrail.matches(groundLeaf, true) && !leafTrail.matches(tooLowLeaf, true), "chest trail ground bound");
        check(RuneEffect.SUPER_PUMPKIN.hasMaterial() && RuneEffect.PEAFOWL.hasMaterial()
                && RuneEffect.AXE_SHATTER.usesBlockCarrier() && RuneEffect.isSkullItem(Items.PLAYER_HEAD), "material flags");
    }

    private static void models() {
        for (int i = 1; i <= 3; i++) {
            check(RuneModels.identify(Identifier.parse(WINTER + "snowflake_large" + i)) == RuneEffect.SNOWRIDER, "winter26 " + i);
        }
        for (String id : List.of(WINTER + "snowflake_large4", WINTER + "gift_square3",
                "minecraft:item/cosmetic/taylor/winter26/snowflake_large1", "hypixel_skyblock:item/snowflake_large2")) {
            check(RuneModels.identify(Identifier.parse(id)) == null, "unrelated model " + id);
        }
        check(RuneModels.identify(Identifier.parse("hypixel_skyblock:item/cosmetic/taylor/fall26/flower_petal_8_tintable"))
                == RuneEffect.EXPLOSIFALL, "autumn petals");
    }

    private static void carpet() {
        var trail = new ArmorTrail(RuneEffect.RAINBOW_CARPET, "boots");
        for (int i = 0; i < 9; i++) trail.remember(new Vec3(i * .84, 0, 0));
        var edge = new ClientboundLevelParticlesPacket(END_ROD, false, true, 0, .2, .5, 0, 0, 0, 1, 0);
        var band = new ClientboundLevelParticlesPacket(new DustColorTransitionOptions(0xff0000, 0xff7f00, 1),
                false, true, 0, .2, -.3, 0, 0, 0, 1, 1);
        check(trail.matches(edge, true) && trail.matches(band, true), "late carpet packets follow the footstep, not current distance");
        check(!trail.matches(new ClientboundLevelParticlesPacket(END_ROD, false, true, 0, .2, 0, 0, 0, 0, 1, 0), true),
                "ordinary sparkles away from stripe edges");
        check(!trail.matches(new ClientboundLevelParticlesPacket(CLOUD, false, true, 0, .2, .5, 0, -1, 0, .2f, 0), true),
                "ambient clouds survive");
        check(!trail.matches(new ClientboundLevelParticlesPacket(new DustColorTransitionOptions(0xff0000, 0xff0001, 1),
                false, true, 0, .2, -.3, 0, 0, 0, 1, 1), true), "unrelated color transition survives");
        trail.remember(new Vec3(30, 5, 0));
        check(!trail.matches(edge, true) && !trail.matches(band, true), "no footprints across teleports");
        trail.remember(Vec3.ZERO);
        for (int t = 1; t <= 17; t++) trail.remember(new Vec3(0, 0, t));
        check(!trail.matches(band, true), "old footsteps expire");
        for (int t = 0; t < 48; t++) trail.remember(Vec3.ZERO);
        trail.remember(new Vec3(2, 0, 0));
        check(trail.matches(edge, true), "standing still does not lose the most recent footstep");
        for (int t = 1; t < 16; t++) trail.remember(new Vec3(2, 0, 0));
        check(!trail.matches(edge, true), "stationary samples expire earlier footprints");
        var line = new java.util.ArrayList<Vec3>();
        var emitter = new LocalRuneParticles((particle, x, y, z, vx, vy, vz) -> {
            if (particle == END_ROD) check(vx == 0 && vy == 0 && vz == 0, "fixed stripe endpoints");
            else check(particle instanceof DustColorTransitionOptions dust && RainbowCarpet.signature(
                    new ClientboundLevelParticlesPacket(dust, false, true, x, y, z, 0, 0, 0, 1, 1)), "stripe palette");
            line.add(new Vec3(x, y, z));
        });
        emitter.boots("rainbow_carpet", Vec3.ZERO, new Vec3(.25, 0, 0), 0);
        check(line.size() == 12 && line.get(10).equals(line.getLast()), "last gradient meets edge");
        for (int i = 0; i < line.size(); i++)
            check(line.get(i).distanceToSqr(Math.min(i, 10) * .1 - .5, .2, 0) < 1e-12, "stripe respects facing while strafing");
        check(RainbowCarpet.onLine(edge, Vec3.ZERO, 0, 1) && !RainbowCarpet.onLine(edge, Vec3.ZERO, 1, 0),
                "white edge must follow the historical facing");
        check(RainbowCarpet.onLine(band, Vec3.ZERO, 0, 1) && !RainbowCarpet.onLine(band, Vec3.ZERO, 1, 0),
                "a nearby gradient off the historical line is not evidence of a masked boot");
        stripeProofs();
    }

    private static void stripeProofs() {
        var stream = new java.util.ArrayList<ClientboundLevelParticlesPacket>();
        var out = new LocalRuneParticles((p,x,y,z,vx,vy,vz) -> stream.add(
                new ClientboundLevelParticlesPacket(p, false, true, x, y, z, 0, 0, 0, 1, p == END_ROD ? 0 : 1)));
        Vec3[] path = {Vec3.ZERO, new Vec3(0, 0, .3)};
        double[] cos = {1,1}, sin = {0,0};
        for (int phase = 0; phase < 14; phase++) {
            stream.clear();
            out.begin(phase);
            RainbowCarpet.emit(out, Vec3.ZERO, new Vec3(1,0,0), phase);
            check(stream.size() == 12, "full group emitted");
            for (int scenario = 0; scenario < 8; scenario++) {
                var row = new CarpetStripe();
                boolean verified = false;
                for (int i = 0; i < 12; i++) {
                    var p = stream.get(i);
                    if (i == 5 && scenario == 1) continue;
                    if (i == 5 && scenario == 2) p = stream.get(4);
                    if (i == 5 && scenario == 3) row.reset();
                    if (i == 5 && scenario == 4) row.overwrite(0);
                    if (i == 5 && scenario == 5) p = new ClientboundLevelParticlesPacket(
                            p.particle(), false, true, p.x(), p.y(), .3, 0,0,0,1,1);
                    if (i == 5 && scenario == 6) p = new ClientboundLevelParticlesPacket(
                            stream.get(1).particle(), false, true, p.x(), p.y(), p.z(), 0,0,0,1,1);
                    int t = i < 6 ? 0 : scenario == 7 ? 2 : 1;
                    check(row.match(p, t, path, cos, sin, 3L) != 0, "valid isolated shape");
                    if (row.accept(p,t)) {
                        check(i == 11, "must wait for the last white end");
                        verified = true;
                    }
                }
                check(verified == (scenario == 0), "phase or continuity error " + phase + "/" + scenario);
            }
        }
        stream.clear();
        out.begin(0);
        for (int i = 0; i < LocalRuneParticles.LIMIT - 11; i++) out.emit(CRIT, Vec3.ZERO, 0, 0, 0);
        RainbowCarpet.emit(out, Vec3.ZERO, new Vec3(1,0,0), 0);
        check(out.remaining() == 11, "never emit a partial local stripe when layers saturate the budget");
        System.out.println("RuneStripeProofs passed: 14 phases x 8 cases plus layer pressure");
    }

    /** Optional local captures passed via runRuneFilterTest --args. No recordings are included in the build. */
    private static void checkCarpetRecording(RuneClip clip) {
        check(clip.motion.size() == clip.ticks, "expected a motion trace");
        var trail = new ArmorTrail(RuneEffect.RAINBOW_CARPET, "test");
        Vec3 at = Vec3.ZERO;
        Vec3[] steps = new Vec3[16];
        double[] yaw = new double[steps.length];
        int cursor = 0, edges = 0, bands = 0, kept = 0, directed = 0, nearArmor = 0;
        var loose = new ArmorTrail(RuneEffect.FLOWING_FALL, "control");
        for (int t = 0; t < clip.ticks; t++) {
            trail.remember(at);
            loose.remember(at);
            steps[t % steps.length] = at;
            yaw[t % steps.length] = Math.toRadians(clip.facing.get(Math.max(0, t - 1)));
            while (cursor < clip.particles.size() && clip.particles.get(cursor).tick == t) {
                var p = clip.particles.get(cursor++);
                ParticleOptions type = switch (p.type) {
                    case "minecraft:dust_color_transition" -> new DustColorTransitionOptions(
                            p.data.getAsJsonObject().get("from_color").getAsInt(),
                            p.data.getAsJsonObject().get("to_color").getAsInt(), p.data.getAsJsonObject().get("scale").getAsFloat());
                    case "minecraft:end_rod" -> END_ROD;
                    case "minecraft:dust" -> new DustParticleOptions(p.data.getAsJsonObject().get("color").getAsInt(), 1);
                    case "minecraft:cloud" -> CLOUD;
                    case "minecraft:block" -> new BlockParticleOption(BLOCK, Blocks.DIRT.defaultBlockState());
                    default -> throw new AssertionError("Unclassified sample type " + p.type);
                };
                Vec3 pos = at.add(p.offset);
                var packet = new ClientboundLevelParticlesPacket(type, p.overrideLimiter, p.alwaysShow,
                        pos.x, pos.y, pos.z, p.xDist, p.yDist, p.zDist, p.xMaxSpeed, p.yMaxSpeed, p.zMaxSpeed,
                        p.count, p.randomization);
                boolean expected = type == END_ROD || type instanceof DustColorTransitionOptions;
                if (type instanceof DustParticleOptions) {
                    directed++;
                    check(RuneGeometry.ambiguousDust(packet), "unclassified directed dust in the four known controls");
                    Vec3 previous = t > 0 ? steps[(t - 1) % steps.length] : at;
                    if (RuneGeometry.armor(RuneEffect.FLOWING_FALL, at, previous, packet) || loose.matches(packet, true))
                        nearArmor++;
                }
                check(trail.matches(packet, true) == expected, "carpet replay at tick " + t + " type " + p.type);
                boolean exact = false;
                if (RainbowCarpet.signature(packet)) for (int j = 0; j < steps.length && steps[j] != null; j++) {
                    if (RainbowCarpet.onLine(packet, steps[j], Math.cos(yaw[j]), Math.sin(yaw[j]))) {
                        exact = true;
                        break;
                    }
                }
                check(exact == expected, "directed carpet match at tick " + t + " type " + p.type);
                if (type == END_ROD) edges++;
                else if (expected) bands++;
                else kept++;
            }
            at = at.add(clip.motion.get(t).delta());
        }
        check(bands > 0 && bands == edges * 5 && cursor == clip.particles.size(), "every stripe has ten colors and two edges");
        System.out.println("Carpet replay passed: " + bands + " gradients, " + edges + " ends, " + kept + " preserved");
        System.out.println("RuneAudit directed=" + directed + " within Flowing Fall proximity/history=" + nearArmor);
    }

    private static void delayedEffects() {
        var foot = ArmorTrail.update(null, RuneEffect.HOT, "boot1", Vec3.ZERO);
        for (int i = 1; i <= 8; i++) foot = ArmorTrail.update(foot, RuneEffect.HOT, "boot1", new Vec3(i, i / 3.0, 0));
        var lava = new ClientboundLevelParticlesPacket(DRIPPING_LAVA, false, true, 0, .25, .15, 0, 0, 0, 0, 1);
        check(foot.matches(lava, true), "delayed foot trail on a slope");
        check(!foot.matches(new ClientboundLevelParticlesPacket(DRIPPING_LAVA, false, true, 0, 1.25, 0, 0, 0, 0, 0, 1), true),
                "leave particles high above a past footstep visible");
        check(!foot.matches(new ClientboundLevelParticlesPacket(DRIPPING_LAVA, false, true, 0, .25, .15, 0, 0, 0, 0, 24), true),
                "exclude large area emissions from the history");
        foot = ArmorTrail.update(foot, RuneEffect.HOT, "boot2", new Vec3(8, 3, 0));
        check(!foot.matches(lava, true), "never transfer an old footprint to a different UUID");
        var flight = new ProjectileTrail();
        flight.sample(Vec3.ZERO, new Vec3(0, 0, 4), 1);
        check(flight.recent(8, .3, 0, 2) && !flight.recent(8, 1, 0, 2), "late projectile within a narrow tube");
        check(!flight.recent(11, .3, 0, 2), "projectile history expires");
        flight.sample(Vec3.ZERO, new Vec3(0, 0, 50), 12);
        check(!flight.recent(12, .1, 0, 30), "no matching across a projectile teleport");
    }

    private static void otherFilters() {
        var catalog = OtherRuneFilter.catalog();
        var seen = new HashSet<String>();
        check(catalog.groups().size() == RunePart.values().length, "all server trigger categories available");
        for (var group : catalog.groups()) {
            var part = RunePart.forKey(group.key());
            check(group.choices().size() == part.values.size() - 1, "no off, recorded or lobby entries in " + group.key());
            for (var choice : group.choices()) {
                String id = choice.value();
                var effect = RuneEffect.named(id);
                check(effect != null && id.equals(effect.id()) && seen.add(id), "unique canonical filter ID " + id);
                var alias = choice.en().toUpperCase(java.util.Locale.ROOT).replace(' ', '_');
                check(OtherRuneFilter.normalize(alias).equals(id), "filter and gear agree on " + alias);
                var settings = new RuneSettings(false, true, java.util.Map.of(), java.util.Map.of(), true, true, java.util.Set.of(id));
                for (var candidate : RuneEffect.values()) {
                    check(settings.hides(false, "", candidate.id()) == (candidate == effect), "isolated " + id + "/" + candidate);
                    check(!settings.hides(true, "", candidate.id()), "never hide my rune for " + id);
                }
            }
        }
        check(seen.equals(catalog.ids()) && seen.size() == RuneEffect.values().length, "every recognized built-in is selectable");
        var empty = new RuneSettings(false, true, java.util.Map.of(), java.util.Map.of(), true, true, java.util.Set.of());
        check(!empty.filtering() && !empty.enabled() && !empty.hidesOther("SNOW"), "empty selected list hides nothing");
        var all = new RuneSettings(false, true, java.util.Map.of());
        check(all.hidesOther("SNOWRIDER") && all.hidesOther("FUTURE_ID"), "legacy all includes future rules");
        var mine = new RuneSettings(true, true, java.util.Map.of(), java.util.Map.of(), true, true, java.util.Set.of("HEARTS"));
        check(mine.hidesOwn("") && !mine.hidesOther("HEARTSPLOSION") && mine.hidesOther("HEARTS"), "same particle, independent filters");
    }

    private static void extensions() throws Exception {
        var path = Files.createTempFile("translex-rune-rules", ".json");
        try {
            Files.writeString(path, """
                    {"FROST_STAR":{"slot":"helmet","particles":["minecraft:snowflake"],
                    "models":["hypixel_skyblock:item/cosmetic/future/star"]}}
                    """);
            check(RuneRules.load(path) == 1, "load rule");
            var extra = RuneRules.named("FROST_STAR");
            check(extra.id().equals("FROST_STAR") && OtherRuneFilter.catalog().groups().get(RunePart.HELMET.ordinal())
                    .choices().getLast().value().equals(extra.id()), "new rules are selectable in their own category");
            var settings = new RuneSettings(false, true, java.util.Map.of(), java.util.Map.of(), true, true, java.util.Set.of(extra.id()));
            check(settings.hidesOther(extra.id()) && !settings.hidesOther("SNOWRIDER"), "separate custom snow rule");
            check(extra.matches(SNOWFLAKE) && !extra.matches(FLAME) && extra.trigger() == RuneEffect.Trigger.HEAD,
                    "custom emitter scoped to its particle");
            check(RuneModels.identify(Identifier.parse("hypixel_skyblock:item/cosmetic/future/star")) == extra,
                    "custom model");
            for (String invalid : List.of(
                    "{\"FROST_STAR\":{\"slot\":\"helmet\",\"particles\":[\"minecraft:missing\"]}}",
                    "{\"FROST_STAR\":{\"slot\":\"boots\",\"models\":[\"minecraft:item/paper\"]}}",
                    "{\"SNOWRIDER\":{\"slot\":\"helmet\",\"particles\":[\"minecraft:snowflake\"]}}",
                    "{\"FROST_STAR\":{\"slot\":\"wrong\"}}", "[]", "{")) {
                Files.writeString(path, invalid);
                try {
                    RuneRules.load(path);
                    throw new AssertionError("accepted invalid extension " + invalid);
                } catch (RuntimeException expected) {
                    check(RuneRules.named("FROST_STAR") == extra, "failed reload retains prior rules");
                    check(OtherRuneFilter.catalog().ids().contains("FROST_STAR"), "bad reload retains prior options");
                }
            }
        } finally {
            Files.deleteIfExists(path);
            RuneRules.load(path);
        }
        check(RuneRules.named("FROST_STAR") == null, "removed rules unload");
        check(!OtherRuneFilter.catalog().ids().contains("FROST_STAR"), "unloaded rules leave the catalogue");
    }

    private static void motionTracks() {
        var idle = new RuneMotion.Sample(0, 0, 0, true, false, false, 0, 0);
        var crouch = new RuneMotion.Sample(0, 0, 0, true, true, false, 23, 14);
        var sneak = new RuneMotion.Sample(.05f, 0, 0, true, true, false, 18, 12);
        var walk = new RuneMotion.Sample(.18f, 0, 0, true, false, false, 0, 0);
        var run = new RuneMotion.Sample(.28f, 0, 0, true, false, true, 0, 0);
        var up = new RuneMotion.Sample(0, .42f, 0, false, false, false, 0, 0);
        var down = new RuneMotion.Sample(0, -.42f, 0, false, false, false, 0, 0);
        var jump = new RuneMotion.Sample(.27f, .42f, 0, false, false, true, 0, 0);
        var drop = new RuneMotion.Sample(.27f, -.42f, 0, false, false, true, 0, 0);
        var samples = List.of(idle, crouch, sneak, walk, run, up, down, idle, jump, drop, idle);
        var expected = List.of("IDLE","CROUCH","SNEAK","WALK","SPRINT","RISE","FALL","LAND","SPRINT_RISE","SPRINT_FALL","LAND");
        var clip = new RuneClip(true);
        var origin = new Vec3(987654.25, 122, 963852.45);
        for (int i = 0; i < samples.size(); i++) {
            clip.facing.add(0f);
            clip.motion.add(samples.get(i));
            if (i != 1) clip.particle(50L * i, origin, new ClientboundLevelParticlesPacket(
                    i == 7 || i == 10 ? HEART : i == 5 ? FLAME : i == 4 ? END_ROD : CLOUD,
                    false, false, origin.x + .25, origin.y + .1, origin.z, 0, 0, 0, 0, 1));
            clip.ticks++;
        }
        String json = clip.json();
        check(!json.contains("987654") && !json.contains("963852"), "relative motion only");
        var restored = RuneClip.decode(json);
        check(restored.motion.equals(samples), "motion and head angles round-trip");
        var pattern = new RunePattern(RunePart.BOOTS, restored);
        check(pattern.motion.maxLift == .42f, "recorded jump height");
        var clock = new RuneMotion.Clock();
        var emitted = new java.util.ArrayList<ParticleOptions>();
        var fx = new LocalRuneParticles((p, x, y, z, vx, vy, vz) -> emitted.add(p));
        var models = new LocalRuneModels();
        var rng = new java.util.Random(42);
        // The wearer runs before crouching, in a different order from the capture.
        for (int i : new int[]{4, 1, 3, 2, 5, 6, 7, 8, 9, 10, 0}) {
            clock.advance(samples.get(i));
            check(clock.action.name().equals(expected.get(i)), "detect " + expected.get(i));
            fx.begin(i);
            emitted.clear();
            pattern.wear(1, clock, -1, Vec3.ZERO, 0, fx, models, rng);
            if (i == 1) check(emitted.isEmpty(), "silent crouch stays silent");
            else check(emitted.equals(List.of(i == 7 || i == 10 ? HEART : i == 5 ? FLAME : i == 4 ? END_ROD : CLOUD)),
                    "only the action's captured visuals " + expected.get(i));
        }
        emitted.clear();
        pattern.wear(0, clock, 5, Vec3.ZERO, 0, fx, models, rng);
        check(emitted.equals(List.of(FLAME)), "original motion playback follows clip time rather than current action");
        check(new RunePattern(RunePart.WEAPON, restored).motion == null, "wearer movement never replaces kill timing");
        var corrupt = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        corrupt.getAsJsonArray("motion").get(0).getAsJsonObject().addProperty("dy", 500);
        try { RuneClip.decode(corrupt.toString()); throw new AssertionError("unbounded displacement"); }
        catch (RuntimeException expectedFailure) { /* invalid sample */ }
        corrupt.getAsJsonArray("motion").remove(0);
        try { RuneClip.decode(corrupt.toString()); throw new AssertionError("partial track"); }
        catch (IllegalArgumentException expectedFailure) { /* partial motion is not a valid clip */ }
        corrupt.remove("motion");
        var legacy = new RunePattern(RunePart.BOOTS, RuneClip.decode(corrupt.toString()));
        check(legacy.motion == null, "old recordings still load without fake actions");
    }

    private static void recording() {
        var clip = new RuneClip(false);
        var origin = new Vec3(876543.25, 245, -951234.75);
        var to = new Vec3(2, 1.5, -1);
        var directed = new ClientboundLevelParticlesPacket(new DustParticleOptions(0x349ce1, 0.72f), true, false,
                origin.x + 1, origin.y + 2, origin.z, .25f, 1, -.5f, 4, 2, 6, 0, RandomizationType.DEFAULT);
        clip.particle(7, origin, directed);
        var dot = clip.particles.getFirst();
        check(dot.data == null && dot.playable(), "high-rate dust can play without encoding JSON on receipt");
        check(dot.millis == 7 && dot.tick == 0 && dot.offset.equals(new Vec3(1, 2, 0)), "time and translation");
        var random = new java.util.Random(123L);
        var locations = new java.util.ArrayList<Vec3>();
        var velocities = new java.util.ArrayList<Vec3>();
        var fx = new LocalRuneParticles((particle, x, y, z, vx, vy, vz) -> {
            locations.add(new Vec3(x, y, z));
            velocities.add(new Vec3(vx, vy, vz));
        });
        dot.play(to, random, fx);
        check(locations.equals(List.of(to.add(1, 2, 0))) && velocities.equals(List.of(new Vec3(1, 2, -3))),
                "zero count is one directed particle with independent axes");
        for (var mode : RandomizationType.values()) {
            clip.ticks++;
            clip.particle(50L * clip.ticks, origin, new ClientboundLevelParticlesPacket(FLAME, false, true,
                    origin.x, origin.y, origin.z, 1, 2, 3, 4, 5, 6, 8, mode));
            locations.clear();
            velocities.clear();
            clip.particles.getLast().play(to, random, fx);
            check(locations.size() == 8 && velocities.size() == 8, "count " + mode);
            if (mode.isAlternative()) {
                for (int i = 0; i < locations.size(); i++) {
                    Vec3 delta = locations.get(i).subtract(to), speed = velocities.get(i);
                    check(delta.x >= 0 && delta.x < 1 && delta.y >= 0 && delta.y < 2 && delta.z >= 0 && delta.z < 3,
                            "uniform distribution " + mode);
                    if (mode == RandomizationType.ALTERNATIVE) check(speed.equals(new Vec3(4, 5, 6)), "constant velocity");
                    else check(speed.x >= 0 && speed.x < 4 && speed.y >= 0 && speed.y < 5 && speed.z >= 0 && speed.z < 6,
                            "random speed range");
                }
            }
        }
        var secret = new CompoundTag();
        secret.putString("unrelated", "IGNORE_PRIVATE_SAMPLE");
        var template = new ItemStackTemplate(Items.PLAYER_HEAD, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_DATA, CustomData.of(secret))
                .set(DataComponents.ITEM_MODEL, Identifier.parse(WINTER + "snowflake_large3")).build());
        for (ParticleOptions opt : List.of(new ItemParticleOption(ITEM, template),
                new DustColorTransitionOptions(0x00ff00, 0x11ee77, 1.1f), new TrailParticleOption(origin.add(1, 2, 3), 0x1256ef, 8))) {
            clip.particle(150, origin, new ClientboundLevelParticlesPacket(opt, false, false,
                    origin.x, origin.y, origin.z, 0, 0, 0, 0, 1));
        }
        String json = clip.json();
        check(dot.data != null && dot.data.getAsJsonObject().get("color").getAsInt() == 0x349ce1
                && dot.data.getAsJsonObject().get("scale").getAsFloat() == .72f, "deferred dust colour and size");
        check(json.equals(clip.json()), "raw and library exports agree");
        check(!json.contains("IGNORE_PRIVATE") && !json.contains("876543") && !json.contains("951234")
                && json.contains("snowflake_large3") && json.contains("ALTERNATIVE_WITH_SPEED"), "safe recording export");
        var batch = clip.particles.get(1);
        clip.point(batch, origin, origin.x + .5, origin.y + 1, origin.z + 2, 0.01, -0.02, 0.03);
        locations.clear();
        velocities.clear();
        batch.play(to, random, fx);
        check(locations.equals(List.of(to.add(.5, 1, 2))) && velocities.equals(List.of(new Vec3(0.01, -0.02, 0.03))),
                "prefer actual vanilla points over re-randomizing the packet");
        check(clip.sampled == 1 && !clip.json().contains("876543"), "resolved points are also relative");
        for (float angle : new float[]{.73f, -1.8f, (float)Math.PI}) {
            locations.clear();
            velocities.clear();
            batch.play(to, random, fx, angle);
            check(locations.equals(List.of(to.add(new Vec3(.5, 1, 2).yRot(angle))))
                            && velocities.equals(List.of(new Vec3(.01, -.02, .03).yRot(angle))),
                    "batched replay uses vanilla yaw for both the point and the velocity");
            var note = new RuneClip.Emission(0, 0, Vec3.ZERO, new ClientboundLevelParticlesPacket(
                    NOTE, true, false, 1, 0, 0, .25f, 0, 0, 1, 0));
            note.play(to, random, fx, angle);
            check(locations.getLast().equals(to.add(new Vec3(1, 0, 0).yRot(angle)))
                            && velocities.getLast().equals(new Vec3(.25, 0, 0)),
                    "notes rotate their position, never their pitch");
        }
        clip.particle(200, origin, packet(SMOKE, 0, 0, 1));
        check(clip.skipped == 1, "distant packet rejected");
        fx.begin(10);
        clip.particle(200, origin, new ClientboundLevelParticlesPacket(FLAME, false, false,
                origin.x, origin.y, origin.z, 0, 0, 0, 0, Integer.MAX_VALUE));
        clip.particles.getLast().play(to, random, fx);
        check(fx.remaining() == 0, "replay shares the particle budget");
    }

    private static void savedLooks() throws Exception {
        var clip = new RuneClip(true);
        var at = new Vec3(42, 55, 76);
        clip.particle(0, at, new ClientboundLevelParticlesPacket(new DustParticleOptions(0x319ef4, .57f),
                false, false, 43, 56, 76, 0, 0, 0, 0, 1));
        clip.particle(1, at, new ClientboundLevelParticlesPacket(SMOKE, false, false, 48, 56, 76, 0, 0, 0, 0, 1));
        clip.facing.add(0f);
        clip.ticks = 1;
        var directory = Files.createTempDirectory("translex-rune-library");
        RuneLibrary.scan(directory);
        var saved = RuneLibrary.save(RunePart.CHEST, "蓝翼", clip);
        try {
            check(RuneLibrary.has(RunePart.CHEST, "saved.chest.蓝翼"), "unicode saved name");
            check(!RuneLibrary.has(RunePart.HELMET, "saved.chest.蓝翼"), "saved choice limited to slot");
            check(!RuneLibrary.validName("../escape") && !RuneLibrary.validName("a+b")
                    && !RuneLibrary.validName("a:b"), "file name boundaries");
            var original = Files.readString(saved.file());
            try {
                RuneLibrary.save(RunePart.CHEST, "蓝翼", clip);
                throw new AssertionError("overwrote an existing recording");
            } catch (java.nio.file.FileAlreadyExistsException expected) {
                check(original.equals(Files.readString(saved.file())), "name collision preserves first clip");
            }
            RuneLibrary.scan(directory);
            var style = RuneLibrary.load(saved.id()).get(5, java.util.concurrent.TimeUnit.SECONDS);
            var cloud = new java.util.ArrayList<Vec3>();
            var particles = new LocalRuneParticles((p, x, y, z, vx, vy, vz) -> cloud.add(new Vec3(x, y, z)));
            style.render(0, Vec3.ZERO, 90, particles, new LocalRuneModels(), new java.util.Random(1));
            check(cloud.size() == 1 && cloud.getFirst().distanceToSqr(new Vec3(0, 1, 1)) < 1e-6,
                    "recenter, face wearer and exclude unrelated distant particles " + cloud);
            var old = com.google.gson.JsonParser.parseString(original).getAsJsonObject();
            old.remove("facing");
            old.remove("cues");
            var imported = RuneClip.decode(old.toString());
            check(imported.particles.size() == 2 && imported.facing.isEmpty(), "legacy format 1 recording");
            imported.cues.add(new RuneClip.Cue(0, "weapon", new Vec3(1, 1, 0)));
            var weapon = new RunePattern(RunePart.WEAPON, imported);
            var target = new Vec3(6, 8, 9);
            cloud.clear();
            weapon.render(0, target, 0, particles, new LocalRuneModels(), new java.util.Random(1));
            check(cloud.equals(List.of(target)), "recorded impact moves to a fresh kill");
            old.addProperty("ticks", 999);
            try {
                RuneClip.decode(old.toString());
                throw new AssertionError("unbounded recording");
            } catch (IllegalArgumentException expected) { /* rejected before allocation */ }
            try {
                RuneLibrary.readRecording("../saved.chest.蓝翼.json");
                throw new AssertionError("read outside recording folder");
            } catch (IllegalArgumentException expected) { /* exact recording names only */ }
        } finally {
            Files.deleteIfExists(saved.file());
            Files.deleteIfExists(directory.resolve("rune-library"));
            RuneLibrary.scan(directory);
            Files.deleteIfExists(directory);
        }
    }

    private static void layerBudget() {
        var shown = new HashSet<net.minecraft.core.particles.ParticleType<?>>();
        int[] total = {0};
        var out = new LocalRuneParticles((p, x, y, z, vx, vy, vz) -> {
            shown.add(p.getType());
            total[0]++;
        });
        int pending = 4;
        for (var item : List.of("lightning", "heartsplosion", "snow", "music")) {
            int held = out.reserve(--pending);
            out.kill(item, Vec3.ZERO);
            out.release(held);
        }
        check(total[0] <= LocalRuneParticles.LIMIT && shown.containsAll(List.of(ELECTRIC_SPARK, HEART, ITEM_SNOWBALL, NOTE)),
                "all four effects get a share of the budget " + shown);
        for (var part : RunePart.values()) for (var choice : LobbyLooks.choices(part)) {
            int before = total[0];
            for (int i = 0; i < 5; i++) {
                out.begin(i);
                LobbyLooks.draw(choice.value(), out, Vec3.ZERO, 0, i);
            }
            check(total[0] > before, "lobby effect " + choice.value());
        }
    }

    private static void motion() {
        var points = new java.util.ArrayList<Vec3>();
        var types = new HashSet<net.minecraft.core.particles.ParticleType<?>>();
        var fx = new LocalRuneParticles((p, x, y, z, dx, dy, dz) -> {
            points.add(new Vec3(x, y, z));
            types.add(p.getType());
        });
        var start = new Vec3(8, 1, 0);
        for (int i = 1; i <= 17; i++) {
            fx.begin(i);
            fx.afterKill("soultwist", start, Vec3.ZERO, i);
        }
        check(points.getFirst().distanceToSqr(start) < 3 && points.getLast().lengthSqr() < 0.05,
                "souls return to the wearer");
        check(types.contains(SMOKE) && types.contains(WITCH), "two-part soul trail");
        points.clear();
        types.clear();
        fx.arrow("bite", Vec3.ZERO, new Vec3(2, 0, 0));
        check(types.contains(HAPPY_VILLAGER) && types.contains(DRIPPING_LAVA)
                && points.getFirst().y * points.get(1).y < 0, "separate bite trails");
        for (String axe : RunePart.AXE.values) {
            points.clear();
            fx.begin(2);
            fx.axe(axe, Vec3.ZERO, new Vec3(4, 0, 0));
            check(axe.equals("off") == points.isEmpty(), "axe in flight " + axe);
        }
        check(SkyBlockRunes.isCrop(Blocks.MELON.defaultBlockState()) && SkyBlockRunes.isCrop(Blocks.SUGAR_CANE.defaultBlockState())
                && !SkyBlockRunes.isCrop(Blocks.GRASS_BLOCK.defaultBlockState()), "nonstandard garden crops");
    }

    private static void snowrider() {
        var animation = new SnowriderMotion();
        var walked = new Vec3(2.5, 0, 0);
        for (int variant = 0; variant < 3; variant++) {
            animation.clear();
            int hold = new int[]{40, 16, 4}[variant];
            animation.update(0, Vec3.ZERO, Vec3.ZERO, false, 0);
            animation.update(hold, Vec3.ZERO, Vec3.ZERO, false, 0);
            var pose = animation.poses(Vec3.ZERO, 0).getFirst();
            check(pose.variant() == variant && pose.diameter() == (31 - 8 * variant) / 16f, "native size from stationary duration");
            animation.update(hold + 1, walked, walked, false, 0);
            animation.update(hold + 5, walked, Vec3.ZERO, false, 0);
            var both = animation.poses(walked, 0);
            check(both.size() == 2 && both.getFirst().variant() == 2 && both.getLast().variant() == variant,
                    "new small flake and prior launch keep independent sizes");
            check(both.getLast().center().distanceToSqr(Vec3.ZERO) < .1, "leave the old flake at the launch point");
            animation.update(hold + 21, walked, Vec3.ZERO, false, 0);
            var up = animation.poses(walked, .5f).getLast();
            check(up.center().y > 1.1 && Math.abs(up.tilt()) >= 45 && up.scale() > .9, "lift and bank");
            animation.update(hold + 35, walked, Vec3.ZERO, false, 0);
            check(animation.poses(walked, 0).size() == 1 && animation.poses(walked, 0).getFirst().variant() == 0,
                    "the standing flake grows while the departing one expires");
        }
        animation.clear();
        animation.update(150, Vec3.ZERO, Vec3.ZERO, true, 0);
        animation.update(189, Vec3.ZERO, Vec3.ZERO, true, 0);
        animation.update(209, Vec3.ZERO, Vec3.ZERO, true, 0);
        check(animation.poses(Vec3.ZERO, 0).getLast().center().y > 1, "stationary preview shows takeoff");
        animation.update(210, walked.scale(50), walked.scale(50), true, 0);
        check(animation.poses(walked.scale(50), 0).getFirst().center().distanceToSqr(walked.scale(50)) < .1, "teleport resets launch");
        check(RuneGeometry.risingSnowflake(Vec3.ZERO, new Vec3(.23, 2.8, -.15)), "rising carrier ownership");
        check(!RuneGeometry.risingSnowflake(Vec3.ZERO, new Vec3(1.6, .1, 0)), "reused display resets ownership");
        check(RuneGeometry.nearDeathEffect(RuneEffect.SOULTWIST, Vec3.ZERO, new Vec3(6, 1, 0), 3, 1.25, 0),
                "follow soultwist towards killer");
        check(!RuneGeometry.nearDeathEffect(RuneEffect.HEARTS, Vec3.ZERO, new Vec3(6, 1, 0), 3, 1.25, 0),
                "ordinary kill effects stay local");
    }

    private static int localStyles() {
        int[] count = {0};
        LocalRuneParticles fx = new LocalRuneParticles((particle, x, y, z, vx, vy, vz) -> {
            check(particle != null && Double.isFinite(x + y + z + vx + vy + vz), "finite particle");
            count[0]++;
        });
        int checked = 0;
        for (RunePart part : RunePart.values()) {
            check(new HashSet<>(part.values).size() == part.values.size(), "duplicate choice " + part);
            for (String style : part.values) {
                count[0] = 0;
                fx.begin(0);
                Vec3 motion = new Vec3(0.2, 0, 0.3);
                switch (part) {
                    case HELMET -> fx.helmet(style, Vec3.ZERO, 90);
                    case CHEST -> {
                        if ("snowrider".equals(style)) fx.snow(new SnowriderMotion.Pose(0, Vec3.ZERO, 45, 0, 1));
                        else fx.chest(style, Vec3.ZERO, 45);
                    }
                    case BOOTS -> fx.boots(style, Vec3.ZERO, motion, 0);
                    case BOW -> fx.arrow(style, Vec3.ZERO, new Vec3(0, 4, 0));
                    case WEAPON -> fx.kill(style, Vec3.ZERO);
                    case AXE, FARMING -> fx.tool(style, Vec3.ZERO);
                }
                if (style.equals("off")) check(count[0] == 0, "off " + part);
                else {
                    check(count[0] > 0, "empty appearance " + part + "/" + style);
                    var displayId = part.choice(style).en().toUpperCase(java.util.Locale.ROOT).replace(' ', '_');
                    check(RuneEffect.named(displayId) != null, "display alias " + displayId);
                    check(count[0] <= LocalRuneParticles.LIMIT, "particle budget " + style);
                    checked++;
                }
            }
        }
        count[0] = 0;
        fx.begin(1);
        for (int i = 0; i < 100; i++) fx.arrow("bite", Vec3.ZERO, new Vec3(3, 0, 0));
        check(count[0] == LocalRuneParticles.LIMIT, "bounded simultaneous arrows");
        fx.begin(2);
        fx.boots("rainbow", Vec3.ZERO, Vec3.ZERO, 0);
        fx.boots("rainbow", Vec3.ZERO, new Vec3(60, 0, 0), 0);
        check(count[0] == LocalRuneParticles.LIMIT, "stationary and teleported players have no boot trail");
        return checked;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
