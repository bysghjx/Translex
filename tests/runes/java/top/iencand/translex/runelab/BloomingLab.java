package top.iencand.translex.runelab;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.rune.SkyBlockRunes;

import java.util.UUID;

import static net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER;

/** Regression for owner and trajectory matching of Blooming's moving flower displays. */
public final class BloomingLab {
    private static int nextId = 1_950_000;

    private BloomingLab() {}

    public static void run(ClientGameTestContext game) {
        UUID chestId = UUID.fromString("b1001a00-0000-4000-8000-000000000001");
        game.runOnClient(mc -> {
            var chest = RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, chestId.toString(), "BLOOMING");
            mc.player.setItemSlot(EquipmentSlot.CHEST, chest);
            check(RuneGameTest.runRuneCommand(mc, "look set chest off") == 1, "disable local chest effect");
            check(RuneGameTest.runRuneCommand(mc, "filter self all") == 1, "hide own rune");
        });
        game.waitTicks(8);

        game.runOnClient(mc -> {
            Vec3 base = mc.player.position();
            // Seed the real wearer trace with a small move, as Blooming follows actual steps.
            mc.player.setPos(base.add(.42, 0, 0));
            mc.player.setOldPosAndRot();
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            Vec3 at = mc.player.position();
            boolean[] hits = new boolean[3];
            var types = new net.minecraft.world.item.Item[]{Items.AZURE_BLUET, Items.LILY_OF_THE_VALLEY, Items.POPPY};
            for (int i = 0; i < types.length; i++) {
                var display = display(mc, at.add(0, 2.5, 0), types[i]);
                display.setOldPosAndRot();
                display.setPos(at.add(.02, 2.5, 0)); // moving display, not static scenery
                hits[i] = SkyBlockRunes.hideEntity(display);
            }
            boolean ordinaryFlowerParticle = packet(mc,
                    new ItemParticleOption(net.minecraft.core.particles.ParticleTypes.ITEM,
                            new net.minecraft.world.item.ItemStackTemplate(Items.AZURE_BLUET,
                                    net.minecraft.core.component.DataComponentPatch.EMPTY)),
                    at.add(0, 2.5, 0));
            boolean footstep = packet(mc, HAPPY_VILLAGER, at.add(0, .1, 0));
            System.out.println("BloomingLab display hits=" + java.util.Arrays.toString(hits)
                    + ", ordinaryItemParticle=" + ordinaryFlowerParticle + ", footstep=" + footstep);
            check(hits[0] && hits[1] && hits[2], "all Blooming flower display variants hidden");
            check(ordinaryFlowerParticle && footstep, "Blooming item particle and green sparkles");
            check(packet(mc, HAPPY_VILLAGER, at), "sparkles exactly on the ground");
            check(!packet(mc, net.minecraft.core.particles.ParticleTypes.CRIT, at), "unrelated particle");
            transformed(mc, at);

            var staticDisplay = display(mc, at.add(0, 2.5, 0), Items.POPPY);
            check(!SkyBlockRunes.hideEntity(staticDisplay), "static flower display visible");
            var loot = new ItemEntity(mc.level, at.x, at.y + 2.5, at.z, new ItemStack(Items.POPPY));
            loot.setOldPosAndRot(); loot.setPos(at.add(.03, 2.5, 0));
            check(!SkyBlockRunes.hideEntity(loot), "ground flower item remains visible");
            loot.setDefaultPickUpDelay();
            check(!SkyBlockRunes.hideEntity(loot), "ordinary thrown loot with pickup delay");
            loot.setNoGravity(true);
            loot.setNeverPickUp();
            check(SkyBlockRunes.hideEntity(loot), "nonphysical flower");
            loot.setOnGround(true);
            check(!SkyBlockRunes.hideEntity(loot), "landed item visible even if nonphysical");
            var multi = display(mc, at.add(0, 2.5, 0), Items.POPPY);
            multi.getSlot(0).set(new ItemStack(Items.POPPY, 2));
            multi.setOldPosAndRot(); multi.setPos(at.add(.02, 2.5, 0));
            check(!SkyBlockRunes.hideEntity(multi), "multi-item display remains visible");
            check(!SkyBlockRunes.hideEntity(moving(mc, at.add(5, 2.5, 0), Items.POPPY)), "distant flower remains visible");
            var peer = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "BloomingLabPeer"));
            peer.setId(nextId++);
            peer.setPos(at.add(8, 0, 0));
            peer.setOldPosAndRot();
            peer.setItemSlot(EquipmentSlot.CHEST,
                    RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, UUID.randomUUID().toString(), "BLOOMING"));
            mc.level.addEntity(peer);
            try {
                check(!SkyBlockRunes.hideEntity(moving(mc, peer.position().add(.02, 2.5, 0), Items.POPPY)),
                        "other player's flower remains visible");
                peer.setPos(at);
                check(!SkyBlockRunes.hideEntity(moving(mc, at.add(.02, 2.5, 0), Items.POPPY)),
                        "competing wearer at same position");
                var attached = display(mc, at.add(0, 1, 0), Items.POPPY);
                attached.startRiding(peer, true, false);
                check(attached.getVehicle() == peer && !SkyBlockRunes.hideEntity(attached), "foreign passenger");
                attached.stopRiding();
            } finally {
                mc.level.removeEntity(peer.getId(), Entity.RemovalReason.DISCARDED);
            }

            var original = mc.player.getItemBySlot(EquipmentSlot.CHEST);
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            check(!SkyBlockRunes.hideEntity(moving(mc, at.add(.02, 2.5, 0), Items.POPPY)), "unequipping chest invalidates match");
            mc.player.setItemSlot(EquipmentSlot.CHEST, original);
            check(RuneGameTest.runRuneCommand(mc, "filter self show") == 1, "disable hiding");
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            check(!SkyBlockRunes.hideEntity(moving(mc, mc.player.position().add(.02, 2.5, 0), Items.POPPY)), "show self restores flower");
            check(RuneGameTest.runRuneCommand(mc, "filter self all") == 1, "restore hiding");
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            check(SkyBlockRunes.hideEntity(moving(mc, mc.player.position().add(.02, 2.5, 0), Items.POPPY)),
                    "reenabling restores filter");
            System.out.println("Blooming controls passed: changed display transform, block flower, pickups, static, stack, peer, mount, swap and toggle");
        });
        demo(game);
    }

    private static void transformed(Minecraft mc, Vec3 at) {
        try {
            var model = display(mc, at.add(.1, 2.2, 0), Items.LILY_OF_THE_VALLEY);
            model.tick();
            check(!SkyBlockRunes.hideEntity(model), "unchanged matrix");
            var change = Display.class.getDeclaredMethod("setTransformation", com.mojang.math.Transformation.class);
            change.setAccessible(true);
            change.invoke(model, new com.mojang.math.Transformation(new org.joml.Matrix4f().translation(0, .4f, 0)));
            model.tick();
            check(SkyBlockRunes.hideEntity(model), "flower moved only by display matrix");
            var block = new Display.BlockDisplay(EntityTypes.BLOCK_DISPLAY, mc.level);
            var state = Display.BlockDisplay.class.getDeclaredMethod("setBlockState",
                    net.minecraft.world.level.block.state.BlockState.class);
            state.setAccessible(true);
            state.invoke(block, net.minecraft.world.level.block.Blocks.AZURE_BLUET.defaultBlockState());
            block.tick();
            block.setPos(at.add(.1, 2.4, 0));
            block.setOldPosAndRot();
            block.setPos(at.add(.1, 2.5, 0));
            check(SkyBlockRunes.hideEntity(block), "ascending flower block display");
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void demo(ClientGameTestContext game) {
        game.runOnClient(mc -> {
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
            mc.options.fov().set(52);
            mc.player.setYRot(0);
            mc.player.setXRot(-11);
            mc.player.setYHeadRot(0);
            check(RuneGameTest.runRuneCommand(mc, "filter self show") == 1, "show for comparison");
        });
        game.waitTicks(4);
        var flowers = new java.util.ArrayList<Display.ItemDisplay>();
        game.runOnClient(mc -> {
            var origin = mc.player.position();
            for (int i = 0; i < 7; i++) {
                var flower = display(mc, origin.add(.25, 1.45, 0), switch (i % 3) {
                    case 0 -> Items.POPPY;
                    case 1 -> Items.AZURE_BLUET;
                    default -> Items.LILY_OF_THE_VALLEY;
                });
                mc.level.addEntity(flower);
                flowers.add(flower);
            }
            var prop = display(mc, origin.add(1.48, .38, .1), Items.POPPY);
            mc.level.addEntity(prop);
            flowers.add(prop);
            check(RuneGameTest.runRuneCommand(mc, "record self") == 1, "start diagnostics");
        });
        for (int mode = 0; mode < 2; mode++) {
            if (mode == 1) {
                game.runOnClient(mc -> check(RuneGameTest.runRuneCommand(mc, "filter self all") == 1, "enable filter"));
                game.waitTicks(3);
            }
            final boolean hide = mode == 1;
            game.runOnClient(mc -> mc.particleEngine.clearParticles());
            String name = hide ? "hidden" : "visible";
            var times = new java.util.ArrayList<Integer>();
            int start = game.computeOnClient(mc -> mc.player.tickCount);
            for (int i = 0; i < 18; i++) {
                int time = game.computeOnClient(mc -> mc.player.tickCount - start);
                if (!times.isEmpty() && time <= times.getLast()) {
                    game.waitTicks(1);
                    time = game.computeOnClient(mc -> mc.player.tickCount - start);
                }
                times.add(time);
                double phase = i * .1;
                game.runOnClient(mc -> {
                    var origin = mc.player.position();
                    for (int j = 0; j < 7; ++j) {
                        var flower = flowers.get(j);
                        double angle = j * Math.PI * 2 / 7 + phase;
                        double height = 1.5 + .95 * Math.sin(phase * 1.5 + 1.2 * j);
                        flower.setOldPosAndRot();
                        flower.setPos(origin.add(1.12 * Math.cos(angle), height, .7 * Math.sin(angle)));
                        check(SkyBlockRunes.hideEntity(flower) == hide, "display switch " + j + " at age " + flower.tickCount);
                        check(packet(mc, HAPPY_VILLAGER, origin.add(.72 * Math.sin(angle), .02, .7 * Math.cos(angle))) == hide,
                                "green point switch");
                    }
                    check(!SkyBlockRunes.hideEntity(flowers.getLast()), "static control display");
                });
                game.takeScreenshot(name + "-" + i);
            }
            try {
                java.nio.file.Files.writeString(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir()
                        .resolve(name + "-times.json"), times.toString());
            } catch (java.io.IOException e) { throw new AssertionError(e); }
            System.out.println("Blooming demo " + name + " modelChecks=126 stars=126 staticKept=18");
            if (mode == 0) game.runOnClient(mc -> {
                // A new burst after the toggle, independent of the lifetime of the previous one.
                for (int j = 0; j < 7; ++j) {
                    var old = flowers.get(j);
                    var next = display(mc, mc.player.position().add(.25, 1.45, 0), old.getSlot(0).get().getItem());
                    mc.level.removeEntity(old.getId(), Entity.RemovalReason.DISCARDED);
                    mc.level.addEntity(next);
                    flowers.set(j, next);
                }
            });
        }
        game.runOnClient(mc -> {
            check(RuneGameTest.runRuneCommand(mc, "record stop") == 1, "save diagnostics");
            for (var flower : flowers) mc.level.removeEntity(flower.getId(), Entity.RemovalReason.DISCARDED);
        });
        game.waitTicks(6);
    }

    private static Display.ItemDisplay moving(Minecraft mc, Vec3 at, net.minecraft.world.item.Item item) {
        var display = display(mc, at.add(0, -.08, 0), item);
        display.setPos(at);
        return display;
    }

    private static Display.ItemDisplay display(Minecraft mc, Vec3 at, net.minecraft.world.item.Item item) {
        var display = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, mc.level);
        display.setId(nextId++);
        display.setPos(at);
        display.setOldPosAndRot();
        display.getSlot(0).set(new ItemStack(item));
        return display;
    }

    private static boolean packet(Minecraft mc, net.minecraft.core.particles.ParticleOptions particle, Vec3 at) {
        long before = SkyBlockRunes.hiddenPackets();
        mc.getConnection().handleParticleEvent(new ClientboundLevelParticlesPacket(particle, false, false,
                at.x, at.y, at.z, 0, 0, 0, 0, 1));
        return SkyBlockRunes.hiddenPackets() != before;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
