package top.iencand.translex.runelab;

import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.UUID;
import top.iencand.translex.client.rune.SkyBlockRunes;
import top.iencand.translex.client.rune.RuneBindings;
import top.iencand.translex.client.rune.RunePart;
import top.iencand.translex.client.rune.OtherRuneFilter;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import static net.minecraft.core.particles.ParticleTypes.*;

/** Exercises bound self armor filtering while vanilla inventory packets omit item metadata. */
public final class ArmorContinuityLab {
    private static final String H = new UUID(101, 1).toString();
    private static final String C = new UUID(101, 2).toString();
    private static final String B = new UUID(101, 3).toString();
    private static final String OTHER = new UUID(101, 4).toString();
    private static int nextDisplayId = 1_900_001;

    private ArmorContinuityLab() {}

    /** Real client rendering, synthetic server particles at known poses, and the local model renderer. */
    static void demo(ClientGameTestContext game) {
        var forward = game.computeOnClient(mc -> {
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
            mc.options.fov().set(64);
            mc.options.fovEffectScale().set(0.0);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            mc.player.setXRot(-26);
            put(mc, EquipmentSlot.HEAD, RuneGameTest.tagged(Items.DIAMOND_HELMET, H, "CROWNED"));
            put(mc, EquipmentSlot.CHEST, RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, C, "SNOWRIDER"));
            put(mc, EquipmentSlot.FEET, RuneGameTest.tagged(Items.DIAMOND_BOOTS, B, "FLOWERY_CARPET"));
            for (var command : java.util.List.of("look set helmet rainy_day", "look set chest grand_gardening", "look set boots flowing_fall"))
                check(RuneGameTest.runRuneCommand(mc, command) == 1, command);
            return mc.options.keyUp;
        });
        game.waitTicks(4);
        game.runOnClient(mc -> {
            put(mc, EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            put(mc, EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            put(mc, EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
        });
        for (boolean hide : new boolean[]{false, true}) {
            game.runOnClient(mc -> check(RuneGameTest.runRuneCommand(mc, hide ? "filter self bound" : "filter self show") == 1, "mode"));
            game.waitTicks(8);
            var plate = game.computeOnClient(mc -> {
                mc.particleEngine.clearParticles();
                var d = display(mc, mc.player.position().add(0, .08, 0), "snowflake_large1");
                d.setOldPosAndRot();
                mc.level.addEntity(d);
                return d;
            });
            String name = hide ? "replaced" : "original";
            int start = game.computeOnClient(mc -> mc.player.tickCount);
            var times = new java.util.ArrayList<Integer>();
            var path = new java.util.ArrayList<Vec3>();
            try {
                for (int i = 0; i < 48; ++i) {
                    if (i == 9) game.getInput().holdKey(forward);
                    if (i == 40) game.getInput().releaseKey(forward);
                    int elapsed = game.computeOnClient(mc -> mc.player.tickCount - start);
                    if (!times.isEmpty() && elapsed <= times.getLast()) {
                        game.waitTicks(1);
                        elapsed = game.computeOnClient(mc -> mc.player.tickCount - start);
                    }
                    times.add(elapsed);
                    int frame = i;
                    game.runOnClient(mc -> {
                        Vec3 pos = mc.player.position();
                        path.add(pos);
                        Vec3 foot = path.get(Math.max(0, frame - 4));
                        plate.setPos(foot.add(0, .08, 0));
                        plate.setOldPosAndRot();
                        check(SkyBlockRunes.hideEntity(plate) == hide, "snow model frame " + frame);
                        long before = SkyBlockRunes.hiddenPackets();
                        for (int j = 0; j < 16; j++) {
                            double t = j * Math.PI / 8;
                            var dust = new DustParticleOptions(j % 4 == 0 ? 0x3399ff : 0xffbb22, .68f);
                            emit(mc, dust, pos.add(.4 * Math.cos(t), j % 4 == 0 ? 2.36 : 2.23, .4 * Math.sin(t)));
                        }
                        emit(mc, SNOWFLAKE, foot.add(.63, .2, 0));
                        for (int j = -4; j <= 4; j++) {
                            var at = foot.add(j * .13, .13, 0);
                            if (Math.abs(j) == 4) emit(mc, HAPPY_VILLAGER, at);
                            else emit(mc, new DustParticleOptions((j + frame) % 5 == 0 ? 0xff68ab : 0x13b83e, .75f), at);
                        }
                        check(SkyBlockRunes.hiddenPackets() - before == (hide ? 26 : 0), "armor packet frame " + frame);
                    });
                    game.takeScreenshot(name + "-" + frame);
                }
                java.nio.file.Files.writeString(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir()
                        .resolve(name + "-times.json"), times.toString());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            } finally {
                game.getInput().releaseKey(forward);
                game.runOnClient(mc -> mc.level.removeEntity(plate.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED));
            }
            System.out.println("ArmorDemo " + name + " checked 1248 packets and 48 model decisions");
        }
    }

    private static void emit(Minecraft mc, net.minecraft.core.particles.ParticleOptions type, Vec3 at) {
        mc.getConnection().handleParticleEvent(new ClientboundLevelParticlesPacket(
                type, false, true, at.x, at.y, at.z, 0, 0, 0, 0, 1));
    }

    static void run(ClientGameTestContext game) {
        game.runOnClient(mc -> {
            check(RuneGameTest.runRuneCommand(mc, "filter self bound") == 1, "selective bound mode");
            mc.player.setItemSlot(EquipmentSlot.HEAD, RuneGameTest.tagged(Items.DIAMOND_HELMET, H, "CROWNED"));
            mc.player.setItemSlot(EquipmentSlot.CHEST, RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, C, "SNOWRIDER"));
            mc.player.setYRot(0);
            mc.player.setItemSlot(EquipmentSlot.FEET, RuneGameTest.tagged(Items.DIAMOND_BOOTS, B, "FLOWERY_CARPET"));
            check(RuneGameTest.runRuneCommand(mc, "look set helmet rainy_day") == 1, "bind helmet replacement");
            check(RuneGameTest.runRuneCommand(mc, "look set chest grand_gardening") == 1, "bind chest replacement");
            check(RuneGameTest.runRuneCommand(mc, "look set boots flowing_fall") == 1, "bind boots replacement");
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            var p = mc.player.position();
            var snow = display(mc, p.add(0, .08, 0), "snowflake_large2");
            mc.level.addEntity(snow);
            var crown = new ClientboundLevelParticlesPacket(new DustParticleOptions(0xffcc22, 1), false, true,
                    p.x, p.y + 2.1, p.z, 0, 0, 0, 0, 1);
            var snowP = new ClientboundLevelParticlesPacket(SNOWFLAKE, false, true,
                    p.x, p.y + .12, p.z, 0, 0, 0, 0, 1);
            var flower = new ClientboundLevelParticlesPacket(HAPPY_VILLAGER, false, true,
                    p.x, p.y + .1, p.z, 0, 0, 0, 0, 1);
            var carpet = new ClientboundLevelParticlesPacket(new DustParticleOptions(0xff55dd, 1), false, true,
                    p.x, p.y + .1, p.z, 0, 0, 0, 0, 1);
            boolean[] full = checks(mc, crown, snowP, flower, carpet, snow);
            System.out.println("Armor continuity complete UUID: crown=" + full[0] + " snow=" + full[1]
                    + " flower=" + full[2] + " dust=" + full[3] + " model=" + full[4]);
            check(full[0] && full[1] && full[2] && full[3] && full[4], "full identity filters all three bound runes");

            check(!SkyBlockRunes.hideParticle(mc.level, new ClientboundLevelParticlesPacket(
                    CRIT, false, true, p.x, p.y + 2.1, p.z, 0, 0, 0, 0, 1)), "ordinary particle stays visible");
            mc.level.removeEntity(snow.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.FEET})
                mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(
                        slot.getIndex(Inventory.INVENTORY_SIZE), new ItemStack(switch (slot) {
                    case HEAD -> Items.DIAMOND_HELMET;
                    case CHEST -> Items.DIAMOND_CHESTPLATE;
                    default -> Items.DIAMOND_BOOTS;
                })));
            var next = display(mc, p, "snowflake_large1");
            var now = checks(mc, crown, snowP, flower, carpet, next);
            next.discard();
            System.out.println("Armor immediate masked " + java.util.Arrays.toString(now));
            for (boolean hidden : now) check(hidden, "same tick as anonymous update");
        });
        game.waitTicks(130);
        game.runOnClient(mc -> {
            var p = mc.player.position();
            var snow = display(mc, p.add(0, .08, 0), "snowflake_large2");
            mc.level.addEntity(snow);
            boolean[] anon = checks(mc,
                    new ClientboundLevelParticlesPacket(new DustParticleOptions(0xffcc22, 1), false, true, p.x, p.y + 2.1, p.z, 0, 0, 0, 0, 1),
                    new ClientboundLevelParticlesPacket(SNOWFLAKE, false, true, p.x, p.y + .12, p.z, 0, 0, 0, 0, 1),
                    new ClientboundLevelParticlesPacket(HAPPY_VILLAGER, false, true, p.x, p.y + .1, p.z, 0, 0, 0, 0, 1),
                    new ClientboundLevelParticlesPacket(new DustParticleOptions(0xff55dd, 1), false, true, p.x, p.y + .1, p.z, 0, 0, 0, 0, 1), snow);
            System.out.println("Armor continuity anonymous after 130 ticks: crown=" + anon[0] + " snow=" + anon[1]
                    + " flower=" + anon[2] + " dust=" + anon[3] + " model=" + anon[4]);
            check(anon[0] && anon[1] && anon[2] && anon[3] && anon[4], "anonymous refresh continuity");
            var current = RuneBindings.current();
            for (String part : java.util.List.of("helmet", "chest", "boots"))
                check(!current.get(part).bindable(), "editing must require a live UUID " + part);
            mc.level.removeEntity(snow.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            check(RuneGameTest.runRuneCommand(mc, "filter self show") == 1, "show originals");
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            check(!testPoint(mc, EquipmentSlot.HEAD, "CROWNED") && !testPoint(mc, EquipmentSlot.CHEST, "SNOWRIDER")
                    && !testPoint(mc, EquipmentSlot.FEET, "FLOWER_CARPET"), "show originals while masked");
            check(RuneGameTest.runRuneCommand(mc, "filter self bound") == 1, "restore replacements");
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            check(testPoint(mc, EquipmentSlot.HEAD, "CROWNED") && testPoint(mc, EquipmentSlot.CHEST, "SNOWRIDER")
                    && testPoint(mc, EquipmentSlot.FEET, "FLOWER_CARPET"), "restore three independent bindings");
            var conn = mc.getConnection();
            var old = mc.player.getInventory().getItem(12);
            conn.handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(12,
                    RuneGameTest.tagged(Items.DIAMOND_HELMET, H, "CROWNED")));
            conn.handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(12, old));
            check(!testPoint(mc, EquipmentSlot.HEAD, "CROWNED") && testPoint(mc, EquipmentSlot.CHEST, "SNOWRIDER"),
                    "transient bag move revokes only helmet");
            var carried = mc.player.containerMenu.getCarried().copy();
            conn.handleSetCursorItem(new ClientboundSetCursorItemPacket(
                    RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, C, "SNOWRIDER")));
            conn.handleSetCursorItem(new ClientboundSetCursorItemPacket(carried));
            var fresh = display(mc, mc.player.position(), "snowflake_large3");
            check(!testPoint(mc, EquipmentSlot.CHEST, "SNOWRIDER")
                    && !SkyBlockRunes.hideEntity(fresh)
                    && testPoint(mc, EquipmentSlot.FEET, "FLOWER_CARPET"), "chest move and first render before refresh");
            fresh.discard();
            put(mc, EquipmentSlot.FEET, ItemStack.EMPTY);
            check(!testPoint(mc, EquipmentSlot.FEET, "FLOWER_CARPET"), "unequip restores flowers");
            for (var slot : java.util.List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.FEET))
                put(mc, slot, ItemStack.EMPTY);
        });
        game.waitTicks(2);
        allArmor(game);
    }

    private static void put(Minecraft mc, EquipmentSlot slot, ItemStack stack) {
        mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(
                slot.getIndex(Inventory.INVENTORY_SIZE), stack));
    }

    private static boolean testPoint(Minecraft mc, EquipmentSlot slot, String id) {
        var at = mc.player.position();
        double height = slot == EquipmentSlot.HEAD ? 2.1 : slot == EquipmentSlot.FEET ? .2 : id.equals("SNOWRIDER") ? .15 : 1.1;
        boolean edge = id.equals("RAINBOW_CARPET");
        var packet = new ClientboundLevelParticlesPacket(RuneGameTest.representative(id), false, true,
                at.x + (slot == EquipmentSlot.FEET ? .5 : 0), at.y + height, at.z, 0, 0, 0, edge ? 1 : 0, edge ? 0 : 1);
        long before = SkyBlockRunes.hiddenPackets();
        mc.getConnection().handleParticleEvent(packet);
        return SkyBlockRunes.hiddenPackets() == before + 1;
    }

    private static void allArmor(ClientGameTestContext game) {
        int count = 0;
        for (var group : OtherRuneFilter.catalog().groups()) {
            var part = RunePart.forKey(group.key());
            if (part != RunePart.HELMET && part != RunePart.CHEST && part != RunePart.BOOTS) continue;
            var slot = part == RunePart.HELMET ? EquipmentSlot.HEAD : part == RunePart.CHEST ? EquipmentSlot.CHEST : EquipmentSlot.FEET;
            var item = slot == EquipmentSlot.HEAD ? Items.DIAMOND_HELMET : slot == EquipmentSlot.CHEST ? Items.DIAMOND_CHESTPLATE : Items.DIAMOND_BOOTS;
            var uuid = slot == EquipmentSlot.HEAD ? H : slot == EquipmentSlot.CHEST ? C : B;
            int index = slot == EquipmentSlot.HEAD ? 5 : slot == EquipmentSlot.CHEST ? 6 : 8;
            for (var choice : group.choices()) {
                String id = choice.value();
                game.runOnClient(mc -> put(mc, slot, RuneGameTest.tagged(item, uuid, id)));
                game.waitTicks(2);
                game.runOnClient(mc -> {
                    check(testPoint(mc, slot, id), "bound " + id);
                    put(mc, slot, RuneGameTest.tagged(item, uuid, null));
                    check(testPoint(mc, slot, id), "missing rune with same UUID " + id);
                    mc.getConnection().handleContainerSetSlot(new ClientboundContainerSetSlotPacket(0, 1, index, new ItemStack(item)));
                    check(testPoint(mc, slot, id), "masked menu " + id);
                    mc.getConnection().handleSetEquipment(new ClientboundSetEquipmentPacket(mc.player.getId(),
                            java.util.List.of(com.mojang.datafixers.util.Pair.of(slot, new ItemStack(item)))));
                });
                game.waitTicks(2);
                game.runOnClient(mc -> {
                    check(testPoint(mc, slot, id), "masked equipment " + id);
                    put(mc, slot, RuneGameTest.tagged(item, OTHER, id));
                    check(!testPoint(mc, slot, id), "same name spare inherited the binding " + id);
                });
                game.waitTicks(1);
                game.runOnClient(mc -> {
                    check(!testPoint(mc, slot, id), "spare after sampling " + id);
                    put(mc, slot, ItemStack.EMPTY);
                });
                count++;
            }
            System.out.println("Masked armor " + group.key() + " passed=" + group.choices().size());
        }
        check(count == 37, "all built-in armor effects " + count);
        System.out.println("Masked armor passed: " + count + " effects, original, missing rune, menu, equipment and different UUID");
    }

    private static boolean[] checks(Minecraft mc, ClientboundLevelParticlesPacket crown,
                                    ClientboundLevelParticlesPacket snow, ClientboundLevelParticlesPacket flower,
                                    ClientboundLevelParticlesPacket dust, Display.ItemDisplay model) {
        return new boolean[]{SkyBlockRunes.hideParticle(mc.level, crown), SkyBlockRunes.hideParticle(mc.level, snow),
                SkyBlockRunes.hideParticle(mc.level, flower), SkyBlockRunes.hideParticle(mc.level, dust),
                SkyBlockRunes.hideEntity(model)};
    }

    private static Display.ItemDisplay display(Minecraft mc, Vec3 at, String name) {
        var d = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, mc.level);
        d.setId(nextDisplayId++);
        d.setPos(at);
        var stack = new ItemStack(Items.PAPER);
        stack.set(net.minecraft.core.component.DataComponents.ITEM_MODEL,
                net.minecraft.resources.Identifier.parse("hypixel_skyblock:item/cosmetic/taylor/winter26/" + name));
        d.getSlot(0).set(stack);
        return d;
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
