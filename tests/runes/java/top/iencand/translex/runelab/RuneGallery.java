package top.iencand.translex.runelab;

import com.google.gson.Gson;
import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.rune.RuneCommands;
import top.iencand.translex.client.rune.RunePart;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Opt-in gallery of the real client command and its renderer. Only runs in a disposable test world. */
final class RuneGallery {
    private RuneGallery() {}
    private record Frame(String file, int tick) {}
    private record Entry(String slot, RunePart.Choice choice, ArrayList<Frame> frames, ArrayList<Frame> top) {}

    static void capture(ClientGameTestContext game, Consumer<String> server, String selection) {
        var styles = Set.of(selection.split(","));
        int count = Math.clamp(Integer.getInteger("translex.lab.frames", 6), 1, 12);
        var dispatcher = new CommandDispatcher<FabricClientCommandSource>();
        dispatcher.register(RuneCommands.tree());
        var source = (FabricClientCommandSource) Proxy.newProxyInstance(RuneGallery.class.getClassLoader(),
                new Class<?>[]{FabricClientCommandSource.class}, (proxy, method, args) -> {
                    if ("sendError".equals(method.getName())) throw new AssertionError("Preview failed " + args[0]);
                    return null;
                });
        var entries = new ArrayList<Entry>();
        // Matte backdrop and tiled floor keep small particles legible. Never run commands on a remote server.
        server.accept("execute at @p run fill ~-22 ~-1 ~-14 ~22 ~-1 ~18 minecraft:cyan_terracotta");
        server.accept("execute at @p run fill ~-22 ~ ~10 ~22 ~15 ~10 minecraft:gray_concrete");
        server.accept("execute at @p run fill ~-22 ~ ~10 ~22 ~ ~10 minecraft:deepslate_tiles");
        server.accept("execute at @p run fill ~-22 ~1 ~10 ~22 ~1 ~10 minecraft:polished_deepslate");
        for (int side : new int[]{-7, 7}) {
            server.accept("execute at @p run fill ~" + side + " ~ ~9 ~" + side + " ~14 ~9 minecraft:polished_basalt");
            server.accept("execute at @p run fill ~" + side + " ~-1 ~-10 ~" + side + " ~-1 ~9 minecraft:polished_deepslate");
        }
        server.accept("execute at @p run fill ~-22 ~-1 ~7 ~22 ~-1 ~7 minecraft:polished_deepslate");
        game.runOnClient(mc -> {
            ModConfig.get().localRunes.clear();
            ModConfig.get().hideOwnSkyBlockRunes = false;
            ModConfig.get().hideOtherSkyBlockRunes = false;
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            mc.player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            mc.player.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
        });
        game.waitTicks(16);
        for (var part : RunePart.values()) {
            for (var choice : part.choices()) {
                String look = choice.value();
                if ("off".equals(look) || !(styles.contains("all") || styles.contains(look) || styles.contains(part.options.key()))) continue;
                String command = "runes look preview " + part.options.key() + " " + look;
                game.runOnClient(mc -> {
                    execute(dispatcher, source, "runes look preview off");
                    pose(mc, part, look);
                });
                game.waitTicks(3);
                int start = game.computeOnClient(mc -> {
                    mc.particleEngine.clearParticles();
                    execute(dispatcher, source, command);
                    return mc.player.tickCount;
                });
                int[] timings = timings(part, look);
                var entry = new Entry(part.options.key(), part.choice(look), new ArrayList<>(), new ArrayList<>());
                if (look.equals("snowrider")) {
                    snowrider(game, entry, start);
                    snowriderTop(game, entry, dispatcher, source);
                } else {
                    for (int i = 0; i < count; i++) {
                        int target = timings[count == 1 ? 6 : Math.round(i * (timings.length - 1f) / (count - 1))];
                        frame(game, entry, start, target);
                    }
                }
                entries.add(entry);
                System.out.println("Captured " + look + " " + entry.frames.stream().map(Frame::tick).toList());
                game.runOnClient(mc -> {
                    if (!ModConfig.runeSettings().local().isEmpty()) throw new AssertionError("Preview saved a setting");
                });
            }
        }
        int expected = RunePart.palette().stream().mapToInt(p -> p.choices().size() - 1).sum();
        if (entries.isEmpty() || (styles.contains("all") && entries.size() != expected)) throw new AssertionError("Incomplete gallery");
        try {
            Files.writeString(Path.of("gallery.json"), new Gson().toJson(Map.of("slots", RunePart.palette(), "entries", entries)));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        System.out.println("RuneGallery passed (" + entries.size() + " styles, "
                + entries.stream().mapToInt(e -> e.frames.size()).sum() + " frames)");
    }

    private static void frame(ClientGameTestContext game, Entry entry, int start, int target) {
        int current = game.computeOnClient(mc -> mc.player.tickCount - start);
        if (current < target) game.waitTicks(target - current);
        int actual = game.computeOnClient(mc -> mc.player.tickCount - start);
        var file = game.takeScreenshot(entry.slot + "-" + entry.choice.value() + "-" + entry.frames.size());
        entry.frames.add(new Frame(file.getFileName().toString(), actual));
    }

    private static void snowrider(ClientGameTestContext game, Entry entry, int start) {
        // Actual player movement, inside the disposable single-player lab only. The production preview never sends input.
        var right = game.computeOnClient(mc -> mc.options.keyRight);
        var left = game.computeOnClient(mc -> mc.options.keyLeft);
        var from = game.computeOnClient(mc -> mc.player.position());
        // Walk away after different stationary holds. Short, medium and long holds release different sizes.
        try {
            for (int t = 2; t <= 126; t += 2) {
                frame(game, entry, start, t);
                if (t == 6 || t == 84) game.getInput().holdKey(right);
                if (t == 14 || t == 92) game.getInput().releaseKey(right);
                if (t == 36) game.getInput().holdKey(left);
                if (t == 44) game.getInput().releaseKey(left);
            }
        } finally {
            game.getInput().releaseKey(left);
            game.getInput().releaseKey(right);
        }
        if (game.computeOnClient(mc -> mc.player.position().distanceToSqr(from)) < .8)
            throw new AssertionError("Snowrider did not leave its launch point");
    }

    private static void snowriderTop(ClientGameTestContext game, Entry entry,
                                    CommandDispatcher<FabricClientCommandSource> dispatcher, FabricClientCommandSource source) {
        int start = game.computeOnClient(mc -> {
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.options.fov().set(75);
            mc.player.setXRot(90);
            mc.player.setYRot(0);
            mc.player.setOldPosAndRot();
            execute(dispatcher, source, "runes look preview chest snowrider");
            return mc.player.tickCount;
        });
        for (int i = 0; i < 3; i++) {
            int target = new int[]{5, 16, 31}[i];
            int current = game.computeOnClient(mc -> {
                mc.particleEngine.clearParticles();
                return mc.player.tickCount - start;
            });
            game.waitTicks(target - current);
            Path file = game.takeScreenshot("top-snowrider-" + i);
            entry.top.addFirst(new Frame(file.getFileName().toString(), target));
        }
    }

    private static void execute(CommandDispatcher<FabricClientCommandSource> dispatcher,
                                FabricClientCommandSource source, String command) {
        try {
            if (dispatcher.execute(command, source) != 1) throw new AssertionError(command);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new AssertionError(e);
        }
    }

    private static int[] timings(RunePart part, String look) {
        return switch (part) {
            case HELMET, CHEST -> new int[]{9, 12, 15, 18, 21, 24, 27, 30, 33, 36, 39, 42};
            case BOOTS -> new int[]{5, 7, 9, 11, 13, 15, 17, 19, 21, 23, 25, 26};
            case BOW, AXE -> new int[]{3, 5, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
            case WEAPON -> switch (look) {
                case "spirit", "soultwist", "heartsplosion", "explosifall" -> new int[]{2, 3, 5, 6, 8, 9, 10, 12, 13, 14, 16, 18};
                default -> new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12};
            };
            case FARMING -> new int[]{3, 5, 7, 9, 10, 11, 12, 14, 15, 16, 18, 20};
        };
    }

    private static void pose(Minecraft mc, RunePart part, String look) {
        boolean centered = part == RunePart.HELMET || part == RunePart.CHEST || look.equals("soultwist");
        mc.options.setCameraType(centered ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON);
        int fov = switch (part) {
            case HELMET -> look.equals("rainy_day") ? 55 : 43;
            case CHEST -> look.equals("super_pumpkin") ? 64 : look.equals("snowrider") ? 61 : 54;
            case BOOTS -> 50;
            case BOW, AXE -> 47;
            case WEAPON -> look.equals("lightning") ? 58 : look.equals("soultwist") ? 51 : 43;
            case FARMING -> 43;
        };
        int pitch = switch (part) {
            case HELMET -> -2;
            case CHEST -> look.equals("snowrider") ? 28 : 17;
            case BOOTS -> 22;
            case BOW, AXE -> 5;
            case WEAPON -> look.equals("lightning") || look.equals("spirit") ? -1 : look.equals("soultwist") ? 15 : 7;
            case FARMING -> 14;
        };
        mc.options.fov().set(fov);
        mc.player.setYRot(0);
        mc.player.setXRot(pitch);
        mc.player.setYHeadRot(0);
        mc.player.setOldPosAndRot();
    }
}
