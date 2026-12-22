package top.iencand.translex.client.rune;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.screen.floating.RoundButton;
import top.iencand.translex.runelab.RuneGameTest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static top.iencand.translex.runelab.RuneGameTest.runRuneCommand;

/** Only synthetic files under the isolated client's game directory. The user's clipboard is untouched. */
public final class RuneStudioLab {
    private RuneStudioLab() {}

    public static void run(ClientGameTestContext game) {
        game.runOnClient(RuneStudioLab::check);
        game.runOnClient(mc -> require(runRuneCommand(mc, "look studio") == 1, "studio command outside SkyBlock"));
        game.waitFor(mc -> mc.gui.screen() instanceof RuneStudioScreen, 60);
        game.waitTicks(12);
        game.takeScreenshot("studio-start");
        var examples = Path.of(System.getProperty("translex.lab.designs"));
        var originalItems = game.computeOnClient(mc -> Map.copyOf(ModConfig.runeSettings().items()));
        for (String entry : List.of("boots.FrostStep", "weapon.Nova", "chest.Orbit")) {
            var file = examples.resolve("saved." + entry + ".effect.json");
            require(Files.isRegularFile(file), "example missing " + entry);
            game.runOnClient(mc -> mc.gui.screen().onFilesDrop(List.of(file)));
            game.waitFor(mc -> field(mc.gui.screen(), "preview") instanceof RuneDesign d
                    && entry.endsWith("." + d.name()), 100);
            game.waitTicks(8);
            String name = entry.substring(entry.indexOf('.') + 1);
            game.takeScreenshot("studio-" + name);
            if (Integer.getInteger("translex.lab.frames", 0) >= 30) capture(game, name);
        }
        game.runOnClient(mc -> {
            var screen = mc.gui.screen();
            var scene = (WardrobeScene)field(screen, "scene");
            int frame = scene.frame();
            ((RoundButton)field(screen, "step")).onPress(null);
            require(scene.paused && scene.frame() == frame + 1, "real step control");
            var prior = field(screen, "preview");
            editor(screen).setValue(RuneDesigns.EXAMPLE.replace("#52F5E5", "oops"));
            apply(screen);
            require(prior == field(screen, "preview") && !((RoundButton)field(screen,"save")).active,
                    "bad edit retained preview and disabled save");
        });
        game.waitTicks(3);
        game.takeScreenshot("studio-error");
        game.runOnClient(mc -> {
            editor(mc.gui.screen()).setValue(RuneDesigns.EXAMPLE);
            apply(mc.gui.screen());
            ((RoundButton)field(mc.gui.screen(), "save")).onPress(null);
        });
        String id = "saved.chest.orbit";
        game.waitFor(mc -> id.equals(field(mc.gui.screen(), "editingId")) && !(boolean)field(mc.gui.screen(), "saving"), 120);
        game.runOnClient(mc -> {
            require(originalItems.equals(ModConfig.runeSettings().items()), "save cannot change equipment");
            mc.gui.setScreen(null);
            require(runRuneCommand(mc, "look studio edit " + id) == 1, "edit command");
        });
        game.waitFor(mc -> mc.gui.screen() instanceof RuneStudioScreen, 100);
        game.runOnClient(mc -> {
            var screen = mc.gui.screen();
            require(id.equals(field(screen, "editingId")), "loaded design ID");
            editor(screen).setValue(RuneDesigns.EXAMPLE.replace("\"duration\": 60", "\"duration\": 48"));
            apply(screen);
            ((RoundButton)field(screen, "save")).onPress(null);
        });
        game.waitFor(mc -> !(boolean)field(mc.gui.screen(), "saving") && RuneLibrary.ready(id).duration() == 48, 120);
        game.runOnClient(mc -> {
            mc.gui.setScreen(null);
            RuneGameTest.simulate = true;
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(40);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            mc.player.setXRot(18);
            var armor = new ItemStack(Items.DIAMOND_CHESTPLATE);
            var tag = new CompoundTag();
            tag.putString("uuid", new java.util.UUID(78, 42).toString());
            armor.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            mc.player.setItemSlot(EquipmentSlot.CHEST, armor);
            require(runRuneCommand(mc, "look set chest " + id) == 1, "bind saved design");
        });
        game.waitTicks(15);
        game.takeScreenshot("world-before");
        var bound = game.computeOnClient(mc -> Map.copyOf(ModConfig.runeSettings().items()));
        var entry = RuneLibrary.entries().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
        try {
            require(entry.file().toAbsolutePath().normalize().startsWith(FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize()),
                    "isolated library");
            String next = RuneDesigns.EXAMPLE.replace("\"duration\": 60", "\"duration\": 36")
                    .replace("#52F5E5", "#FFB51B").replace("#967AFF", "#FF4564")
                    .replace("\"count\": 8", "\"count\": 16").replace("\"every\": 2", "\"every\": 1");
            Files.writeString(entry.file(), next);
            game.runOnClient(mc -> require(runRuneCommand(mc, "look studio reload " + id) == 1, "reload command"));
            game.waitFor(mc -> RuneLibrary.ready(id) != null && RuneLibrary.ready(id).duration() == 36, 120);
            game.waitTicks(20);
            game.runOnClient(mc -> {
                require(bound.equals(ModConfig.runeSettings().items()), "hot reload preserves UUID");
                require(emitted() >= 16, "replaced emitter is running on actual equipment");
            });
            game.takeScreenshot("world-after");
            var previous = RuneLibrary.ready(id);
            Files.writeString(entry.file(), next.replace("#FFB51B", "#BAD"));
            try {
                RuneLibrary.reloadDesign(id);
                throw new AssertionError("invalid external edit was accepted");
            } catch (IllegalArgumentException expected) {
                require(RuneLibrary.ready(id) == previous, "failed reload discarded active effect");
            }
            game.waitTicks(3);
            game.runOnClient(mc -> require(emitted() >= 16, "last valid emitter still running after error"));
            Files.writeString(entry.file(), next);
            game.runOnClient(mc -> require(runRuneCommand(mc, "debug reload") == 1, "full library rescan"));
            game.waitFor(mc -> SkyBlockRunes.active() && RuneLibrary.ready(id) != null && emitted() >= 16, 120);
        } catch (java.io.IOException e) { throw new AssertionError(e); }
        System.out.println("RuneStudio passed: command, three file drops, save, edit, actual equipment, reload, invalid fallback, rescan");
    }

    private static int emitted() {
        try {
            var session = SkyBlockRunes.class.getDeclaredField("session");
            session.setAccessible(true);
            return ((LocalRunes)field(session.get(null), "local")).emitted();
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void capture(ClientGameTestContext game, String name) {
        int frames = Integer.getInteger("translex.lab.frames", 0);
        int start = game.computeOnClient(mc -> {
            ((RoundButton)field(mc.gui.screen(), "replay")).onPress(null);
            return mc.player.tickCount;
        });
        var times = new java.util.ArrayList<Integer>();
        for (int i = 0; i < frames; ++i) {
            int tick = game.computeOnClient(mc -> mc.player.tickCount - start);
            if (!times.isEmpty() && tick <= times.getLast()) {
                game.waitTicks(1);
                tick = game.computeOnClient(mc -> mc.player.tickCount - start);
            }
            times.add(tick);
            game.takeScreenshot(name + "-" + i);
        }
        try {
            Files.writeString(FabricLoader.getInstance().getGameDir().resolve(name + "-times.json"), times.toString());
        } catch (java.io.IOException e) { throw new AssertionError(e); }
    }

    private static MultiLineEditBox editor(net.minecraft.client.gui.screens.Screen screen) {
        return screen.children().stream().filter(MultiLineEditBox.class::isInstance)
                .map(MultiLineEditBox.class::cast).findFirst().orElseThrow();
    }

    private static void apply(net.minecraft.client.gui.screens.Screen screen) {
        require(screen.keyPressed(new KeyEvent(InputConstants.KEY_RETURN, 0, InputConstants.MOD_CONTROL)), "Ctrl+Enter");
    }

    public static void check(Minecraft mc) {
        require(mc.gui.screen() == null, "start with closed menus");
        var saved = RuneLibrary.entries();
        var origin = mc.player.position();
        var screen = new RuneStudioScreen(mc, RuneDesigns.EXAMPLE);
        try {
            mc.gui.setScreen(screen);
            var editor = screen.children().stream().filter(MultiLineEditBox.class::isInstance)
                    .map(MultiLineEditBox.class::cast).findFirst().orElseThrow();
            var apply = new KeyEvent(InputConstants.KEY_RETURN, 0, InputConstants.MOD_CONTROL);
            var scene = (WardrobeScene) field(screen, "scene");
            var save = (RoundButton) field(screen, "save");
            var original = field(screen, "preview");
            require(original instanceof RuneDesign && save.active && scene.frame() == 0, "initial design");
            screen.tick();
            require(scene.frame() == 1, "playing");
            scene.stepOnce();
            screen.tick();
            require(scene.paused && scene.frame() == 2, "single tick while paused");
            editor.setValue(RuneDesigns.EXAMPLE.replace("#52F5E5", "invalid"));
            require(!save.active && screen.keyPressed(apply), "dirty design or shortcut");
            require(!save.active && field(screen, "preview") == original
                    && field(screen, "notice").toString().contains(".color"), "retain last valid preview on error");
            for (var part : RunePart.values()) {
                editor.setValue(RuneDesigns.EXAMPLE.replace("\"chest\"", "\"" + part.options.key() + "\""));
                screen.keyPressed(apply);
                var design = (RuneDesign) field(screen, "preview");
                require(save.active && design.part() == part && scene.frame() == 0, "apply " + part);
                scene.paused = false;
                for (int i = 0; i < 35; i++) screen.tick();
                require(scene.frame() == 35, "preview ticks for " + part);
            }
            for (String slot : List.of("weapon", "farming")) {
                editor.setValue("{\"format\":\"translex:effect/1\",\"name\":\"Late\",\"duration\":400,\"slot\":\""
                        + slot + "\",\"emitters\":[{\"particle\":\"minecraft:end_rod\",\"shape\":\"point\",\"start\":399}]}");
                screen.keyPressed(apply);
                var dots = (java.util.Collection<?>)field(field(scene, "particles"), "dots");
                for (int i = 0; i < 398; i++) screen.tick();
                require(dots.isEmpty() && scene.frame() == 398, "late event stayed quiet " + slot);
                screen.tick();
                require(dots.size() == 1, "last frame of long " + slot);
            }
            require(RuneLibrary.entries().equals(saved) && mc.player.position().equals(origin), "draft isolation");
            System.out.println("RuneStudioLab passed: live editor, invalid color, pause, step, all seven slots");
        } finally {
            if (mc.gui.screen() == screen) mc.gui.setScreen(null);
        }
    }

    private static Object field(Object target, String name) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void require(boolean condition, String context) {
        if (!condition) throw new AssertionError("RuneStudioLab " + context);
    }
}
