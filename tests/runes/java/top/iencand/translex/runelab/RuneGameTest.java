package top.iencand.translex.runelab;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.CommandDispatcher;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.event.client.player.ClientPlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.item.MissingItemModel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.keybinding.ModKeybindings;
import top.iencand.translex.client.rune.RuneCommands;
import top.iencand.translex.client.rune.RuneBindings;
import top.iencand.translex.client.rune.RunePart;
import top.iencand.translex.client.rune.SkyBlockRunes;
import top.iencand.translex.client.screen.ConfigScreen;
import top.iencand.translex.client.web.WebServer;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

import static net.minecraft.core.particles.ParticleTypes.*;

public final class RuneGameTest implements FabricClientGameTest {
    public static boolean simulate;
    public static boolean lobby;
    private static final String WINTER = "hypixel_skyblock:item/cosmetic/taylor/winter26/";
    private static final String ARMOR_A = "fea003f5-8004-413d-b775-0101aaaabbbb";
    private static final String ARMOR_B = "fea003f5-8004-413d-b775-0101ccccdddd";
    private static final String HAT = "fea003f5-8004-413d-b775-010111112222";
    private static final String SWORD_A = "fea003f5-8004-413d-b775-010133334444";
    private static final String SWORD_B = "fea003f5-8004-413d-b775-010155556666";
    private static final String BOW_A = "fea003f5-8004-413d-b775-010177778888";
    private static final String TOOL_A = "fea003f5-8004-413d-b775-010199990000";
    private static int nextId = 1_800_000;
    private RemotePlayer other;
    private Display.ItemDisplay ownSnow;
    private Display.ItemDisplay otherSnow;

    @Override public void runTest(ClientGameTestContext game) {
        String release = System.getProperty("translex.lab.release");
        if (release != null) {
            var paths = FabricLoader.getInstance().getModContainer("translex").orElseThrow().getOrigin().getPaths();
            check(paths.size() == 1 && paths.getFirst().toAbsolutePath().normalize().equals(Path.of(release).normalize()),
                    "expected packaged Translex, got " + paths);
        }
        boolean restart = Boolean.getBoolean("translex.lab.restart");
        if (!restart) checkWebSettings();
        try (var world = game.worldBuilder().create()) {
            world.getConnection().waitForChunksDownload();
            game.waitTicks(5);
            String pack = System.getProperty("translex.lab.runePack");
            if (pack != null) {
                var loaded = game.computeOnClient(mc -> {
                    mc.getLanguageManager().setSelected("zh_cn");
                    var packs = mc.getDownloadedPackSource();
                    UUID id = UUID.randomUUID();
                    packs.allowServerPacks();
                    var feedback = packs.waitForPackFeedback(id);
                    packs.pushLocalPack(id, Path.of(pack));
                    return feedback;
                });
                game.waitFor(mc -> loaded.isDone(), 600);
                loaded.join();
                game.waitFor(mc -> mc.gui.overlay() == null, 600);
                game.runOnClient(mc -> check(!(mc.getModelManager().getItemModel(
                        Identifier.parse(WINTER + "snowflake_large1")) instanceof MissingItemModel), "pack model loaded"));
            }
            world.getServer().runCommand("time set noon");
            if (restart) {
                simulate = true;
                testRestart(game);
                return;
            }
            String gallery = System.getProperty("translex.lab.gallery");
            if ("studio".equals(gallery)) {
                top.iencand.translex.client.rune.RuneStudioLab.run(game);
                return;
            }
            if ("blooming".equals(gallery)) {
                simulate = true;
                game.waitTicks(4);
                BloomingLab.run(game);
                return;
            }
            if ("decorations".equals(gallery)) {
                simulate = true;
                game.waitTicks(4);
                DecorationLab.run(game);
                return;
            }
            if ("armorDemo".equals(gallery)) {
                simulate = true;
                var server = world.getServer();
                server.runCommand("execute at @p run fill ~-10 ~-1 ~-10 ~10 ~-1 ~65 minecraft:cyan_terracotta");
                for (int side : new int[]{-4, 4}) {
                    server.runCommand("execute at @p run fill ~" + side + " ~-1 ~-10 ~" + side + " ~-1 ~65 minecraft:polished_deepslate");
                    for (int z = -5; z <= 60; z += 5)
                        server.runCommand("execute at @p run setblock ~" + side + " ~ ~" + z + " minecraft:flowering_azalea");
                }
                game.waitTicks(6);
                ArmorContinuityLab.demo(game);
                return;
            }
            if ("armor".equals(gallery)) {
                simulate = true;
                game.waitTicks(4);
                ArmorContinuityLab.run(game);
                return;
            }
            if ("shaft".equals(gallery)) {
                simulate = true;
                var server = world.getServer();
                server.runCommand("execute at @p run fill ~-7 ~-1 ~-8 ~7 ~-1 ~70 minecraft:polished_deepslate");
                for (int side : new int[]{-4, 4}) {
                    server.runCommand("execute at @p run fill ~" + side + " ~ ~-8 ~" + side + " ~4 ~70 minecraft:tuff");
                    for (int z = -4; z <= 65; z += 4) {
                        server.runCommand("execute at @p run setblock ~" + side + " ~1 ~" + z + " minecraft:diamond_ore");
                        server.runCommand("execute at @p run setblock ~" + side + " ~3 ~" + z + " minecraft:sea_lantern");
                    }
                }
                game.waitTicks(4);
                ShaftBootLab.run(game);
                return;
            }
            if ("teleport".equals(gallery) || "teleportGap".equals(gallery)) {
                simulate = true;
                var server = world.getServer();
                server.runCommand("execute at @p run fill ~-10 ~-1 ~-10 ~10 ~-1 ~110 minecraft:cyan_terracotta");
                for (int side : new int[]{-4, 4}) {
                    server.runCommand("execute at @p run fill ~" + side + " ~-1 ~-10 ~" + side + " ~-1 ~110 minecraft:polished_deepslate");
                    for (int z = 0; z < 95; z += 5) {
                        server.runCommand("execute at @p run setblock ~" + side + " ~ ~" + z + " minecraft:flowering_azalea");
                        server.runCommand("execute at @p run fill ~-3 ~-1 ~" + z + " ~3 ~-1 ~" + z + " minecraft:polished_andesite");
                    }
                }
                server.runCommand("attribute @p minecraft:movement_speed base set 0.18");
                game.waitTicks(6);
                testTeleport(game, () -> server.runCommand("execute at @p run tp @p ~ ~ ~8"));
                return;
            }
            if ("impact".equals(gallery) || "combat".equals(gallery) || "weaponPerf".equals(gallery)) {
                simulate = true;
                var server = world.getServer();
                server.runCommand("execute at @p run fill ~-10 ~-1 ~-10 ~10 ~-1 ~14 minecraft:cyan_terracotta");
                server.runCommand("execute at @p run fill ~-10 ~ ~10 ~10 ~4 ~10 minecraft:polished_deepslate");
                server.runCommand("execute at @p run fill ~-10 ~ ~9 ~10 ~ ~9 minecraft:azalea_leaves[persistent=true]");
                game.waitTicks(5);
                if ("weaponPerf".equals(gallery)) {
                    game.runOnClient(mc -> {
                        mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, null));
                        check(runRuneCommand(mc, "look set weapon explosifall") == 1, "performance fixture");
                    });
                    game.waitTicks(3);
                    WeaponBench.run(game);
                } else if ("combat".equals(gallery)) WeaponLab.run(game);
                else testImpact(game);
                return;
            }
            if ("bootStyles".equals(gallery)) {
                simulate = true;
                world.getServer().runCommand("execute at @p run fill ~-8 ~-1 ~-10 ~8 ~-1 ~125 minecraft:cyan_terracotta");
                world.getServer().runCommand("attribute @p minecraft:movement_speed base set 0.074");
                game.waitTicks(5);
                showBootStyles(game);
                return;
            }
            if ("walk".equals(gallery)) {
                simulate = true;
                var server = world.getServer();
                server.runCommand("execute at @p run fill ~-4 ~-1 ~-8 ~4 ~-1 ~36 minecraft:cyan_terracotta");
                server.runCommand("execute at @p run fill ~-4 ~ ~5 ~4 ~ ~5 minecraft:polished_andesite_slab");
                server.runCommand("execute at @p run fill ~-4 ~ ~6 ~4 ~ ~36 minecraft:polished_andesite");
                server.runCommand("execute at @p run fill ~-4 ~1 ~7 ~4 ~1 ~7 minecraft:polished_andesite_slab");
                server.runCommand("execute at @p run fill ~-4 ~1 ~8 ~4 ~1 ~36 minecraft:cyan_terracotta");
                for (int side : new int[]{-4,4}) {
                    server.runCommand("execute at @p run fill ~" + side + " ~-1 ~-8 ~" + side + " ~-1 ~4 minecraft:polished_deepslate");
                    server.runCommand("execute at @p run fill ~" + side + " ~1 ~8 ~" + side + " ~1 ~36 minecraft:polished_deepslate");
                    server.runCommand("execute at @p run fill ~" + side + " ~2 ~8 ~" + side + " ~2 ~36 minecraft:azalea_leaves[persistent=true]");
                }
                server.runCommand("attribute @p minecraft:movement_speed base set 0.10");
                game.waitTicks(6);
                testWalkFlowers(game);
                return;
            }
            if ("rapid".equals(gallery)) {
                simulate = true;
                world.getServer().runCommand("execute at @p run fill ~-38 ~-1 ~-18 ~38 ~-1 ~50 minecraft:cyan_terracotta");
                world.getServer().runCommand("attribute @p minecraft:movement_speed base set 0.34");
                game.waitTicks(5);
                game.runOnClient(top.iencand.translex.client.rune.RuneFootLab::check);
                testRapidFlowers(game);
                testWhiteEndpoints(game);
                return;
            }
            if ("layers".equals(gallery)) {
                simulate = true;
                world.getServer().runCommand("execute at @p run fill ~-17 ~-1 ~-12 ~17 ~-1 ~26 minecraft:cyan_terracotta");
                world.getServer().runCommand("execute at @p run fill ~-17 ~ ~23 ~17 ~18 ~23 minecraft:gray_concrete");
                world.getServer().runCommand("execute at @p run fill ~-17 ~ ~22 ~17 ~ ~22 minecraft:polished_deepslate");
                for (int side : new int[]{-6, 6}) {
                    world.getServer().runCommand("execute at @p run fill ~" + side + " ~-1 ~-12 ~" + side
                            + " ~-1 ~22 minecraft:polished_deepslate");
                }
                testLayers(game);
                return;
            }
            if ("perf".equals(gallery)) {
                simulate = true;
                RunePerformance.run(game);
                return;
            }
            if ("coverage".equals(gallery)) {
                simulate = true;
                game.runOnClient(this::equip);
                testAllServerRunes(game);
                return;
            }
            if ("trails".equals(gallery) || "continuity".equals(gallery)) {
                simulate = true;
                world.getServer().runCommand("execute at @p run fill ~-12 ~-1 ~-15 ~12 ~-1 ~20 minecraft:grass_block");
                testBoots(game);
                return;
            }
            if ("settings".equals(gallery)) {
                simulate = true;
                testHeldSettings(game);
                return;
            }
            if ("motion".equals(gallery)) {
                simulate = true;
                game.runOnClient(this::equip);
                game.waitTicks(3);
                testMotionCapture(game);
                return;
            }
            if ("others".equals(gallery)) {
                simulate = true;
                game.runOnClient(this::equip);
                game.waitTicks(3);
                testNewRune(game);
                testOtherFilters(game);
                return;
            }
            if ("wardrobe".equals(gallery)) {
                simulate = true;
                testWardrobe(game);
                return;
            }
            if (gallery != null) {
                simulate = true;
                RuneGallery.capture(game, world.getServer()::runCommand, gallery);
                return;
            }
            game.runOnClient(mc -> {
                check(!SkyBlockRunes.active(), "disabled in singleplayer");
                check(ModConfig.runeSettings().own() && !ModConfig.runeSettings().others(), "Web to client");
                ModConfig.get().localRunes.clear();
                equip(mc);
                if (pack != null) {
                    mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                    mc.options.fov().set(55);
                    if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                    mc.player.setXRot(45);
                    mc.player.setYRot(0);
                    ownSnow.setPos(mc.player.position().add(0, 0.04, 0));
                    ownSnow.setOldPosAndRot();
                    mc.level.addEntity(ownSnow);
                }
            });
            game.waitTicks(3);
            if (pack != null) game.takeScreenshot("snowflake-visible");
            game.runOnClient(mc -> {
                check(!SkyBlockRunes.active(), "singleplayer gate even with a setting enabled");
                check(render(mc, ownSnow), "vanilla display baseline");
                simulate = true;
            });
            game.waitTicks(3);
            if (pack != null) game.takeScreenshot("snowflake-hidden");
            testFlight(game);
            game.runOnClient(mc -> {
                check(SkyBlockRunes.active() && SkyBlockRunes.wearers() >= 2, "both real client player types tracked");
                check(!render(mc, ownSnow) && render(mc, otherSnow), "hide only my model");
                packet(mc, DustParticleOptions.REDSTONE, mc.player.position().add(0, 2.15, 0), true);
                packet(mc, DustParticleOptions.REDSTONE, other.position().add(0, 2.15, 0), false);
                packet(mc, CRIT, mc.player.position().add(0, 2.15, 0), false);
                packet(mc, SNOWFLAKE, mc.player.position().add(0.4, 0.05, 0), true);
                packet(mc, SNOWFLAKE, mc.player.position().add(0.4, 4, 0), false);
                testCrowd(mc);
                testArrow(mc);
                testKill(mc);
                ModConfig.get().hideOwnSkyBlockRunes = false;
                ModConfig.get().hideOtherSkyBlockRunes = true;
            });
            game.waitTicks(3);
            game.runOnClient(mc -> {
                check(render(mc, ownSnow) && !render(mc, otherSnow), "hide only other player's model");
                packet(mc, DustParticleOptions.REDSTONE, mc.player.position().add(0, 2.1, 0), false);
                packet(mc, DustParticleOptions.REDSTONE, other.position().add(0, 2.1, 0), true);
                ModConfig.get().hideOwnSkyBlockRunes = true;
            });
            game.waitTicks(3);
            game.runOnClient(mc -> {
                check(!render(mc, ownSnow) && !render(mc, otherSnow), "hide both");
                check(SkyBlockRunes.hiddenModels() >= 2, "display diagnostics");
                check(render(mc, model(mc, mc.player.position(), "gift_square1")), "leave unrelated winter models");
                check(SkyBlockRunes.hideEntity(model(mc, mc.player.position().add(24, 0, 0), "snowflake_large3")),
                        "exact model without equipment");
                check(!ownSnow.isRemoved() && !otherSnow.isRemoved(), "filter did not destroy carriers");
                ModConfig.get().localRunes.put("chest", "snowrider");
                ModConfig.get().localRunes.put("helmet", "crowned");
            });
            game.waitTicks(3);
            game.runOnClient(mc -> {
                check(snowflake(mc) && !render(mc, ownSnow), "show local appearance while hiding a real rune");
                ModConfig.get().hideOwnSkyBlockRunes = false;
            });
            game.waitTicks(3);
            game.runOnClient(mc -> {
                check(!snowflake(mc) && render(mc, ownSnow), "showing server runes suspends local replacements");
                ModConfig.get().hideOwnSkyBlockRunes = true;
                mc.player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
                mc.player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                mc.options.fov().set(55);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                mc.particleEngine.clearParticles();
                mc.player.setXRot(45);
                mc.player.setYRot(0);
            });
            game.waitTicks(12);
            game.runOnClient(mc -> {
                check(snowflake(mc), "local model enabled on plain chestplate");
                check(mc.player.getItemBySlot(EquipmentSlot.CHEST).get(DataComponents.CUSTOM_DATA) == null,
                        "no NBT written to equipment");
                packet(mc, HEART, mc.player.position().add(0, 1, 2), false);
            });
            game.takeScreenshot("local-runes");
            game.runOnClient(mc -> {
                ModConfig.get().localRunes.put("chest", "grand_searing");
                ModConfig.get().localRunes.put("helmet", "smitten");
                mc.particleEngine.clearParticles();
                mc.player.setXRot(19);
            });
            game.waitTicks(24);
            game.takeScreenshot("local-fire-heart");
            if (pack != null) {
                game.runOnClient(mc -> {
                    ModConfig.get().localRunes.put("chest", "prancing_pumpkin");
                    ModConfig.get().localRunes.put("helmet", "spellbound");
                    mc.particleEngine.clearParticles();
                    mc.player.setXRot(25);
                });
                game.waitTicks(12);
                game.takeScreenshot("local-pumpkins");
            }
            game.runOnClient(mc -> {
                mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, null));
                mc.player.setItemSlot(EquipmentSlot.HEAD, tagged(Items.DIAMOND_HELMET, HAT, null));
                mc.gui.setScreen(ConfigScreen.runeSettings(null));
            });
            game.waitTicks(4);
            game.takeScreenshot("rune-controls");
            game.runOnClient(mc -> {
                var screen = mc.gui.screen();
                var chest = screen.children().stream().filter(w -> w instanceof net.minecraft.client.gui.components.Button b
                        && b.getMessage().getString().contains("(21)")).findFirst().orElseThrow();
                check(((net.minecraft.client.gui.components.Button) chest).getMessage().getString().contains("aaaabbbb"),
                        "in-game editor identifies the item by UUID suffix");
                ((net.minecraft.client.gui.components.Button) chest).onPress(null);
                check(screen.children().stream().anyMatch(w -> w instanceof net.minecraft.client.gui.components.Button b
                        && b.getMessage().getString().contains("Grand Leaf-ing")), "multi-choice picker");
            });
            game.waitTicks(3);
            game.takeScreenshot("rune-picker");
            game.runOnClient(mc -> {
                String first = "chest_" + ARMOR_A;
                String previous = ModConfig.runeSettings().local().get("chest");
                press(mc, "translex.runes.item_pin");
                check(!ModConfig.runeSettings().items().containsKey(first), "unsaved pin stays in the screen draft");
                mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_B, null));
                press(mc, "translex.config.button.save");
                check(previous.equals(ModConfig.runeSettings().items().get(first))
                        && !ModConfig.runeSettings().items().containsKey("chest_" + ARMOR_B), "screen pins its displayed UUID");
                press(mc, "translex.runes.item_unbind");
                press(mc, "translex.config.button.save");
                check(ModConfig.runeSettings().items().isEmpty(), "in-game unbind keeps defaults");
                press(mc, "translex.config.button.reload");
                check(mc.gui.screen().children().stream().anyMatch(w -> w instanceof net.minecraft.client.gui.components.Button b
                        && b.getMessage().getString().contains("ccccdddd")), "reload rescans the current equipment");
                mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, null));
                mc.gui.setScreen(null);
            });
            testNewRune(game);
            testRecording(game);
            testCollection(game);
            testAim(game);
            testSelective(game);
            testItemBindings(game);
            testEventBindings(game);
            testOtherFilters(game);
            testMotionCapture(game);
            testHeldSettings(game);
            testBoots(game);
            game.runOnClient(mc -> {
                ModConfig.get().localRunes.put("chest", "snowrider");
                mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            });
            game.waitTicks(2);
            game.runOnClient(mc -> {
                check(!snowflake(mc), "unequipping stops local model");
                simulate = false;
            });
            game.waitTicks(2);
            game.runOnClient(mc -> {
                check(!SkyBlockRunes.active() && SkyBlockRunes.hiddenModels() == 0, "clear on context loss");
                check(render(mc, ownSnow), "vanilla rendering restored");
            });
            System.out.println("RuneGameTest passed");
        } finally {
            simulate = false;
            lobby = false;
        }
    }

    private void testRestart(ClientGameTestContext game) {
        game.runOnClient(mc -> {
            var filters = ModConfig.runeSettings();
            check(filters.otherMode() == ModConfig.OtherRuneMode.SELECTED && filters.hidesOther("CROWNED")
                    && filters.hidesOther("HEARTS") && !filters.hidesOther("SNOWRIDER"), "saved other-player types in a fresh client");
            var looks = ModConfig.runeSettings().items();
            check("snowrider+lobby_ice_wings+saved.chest.冰翼".equals(looks.get("chest_" + ARMOR_A)), "load persisted layers on launch");
            check("saved.chest.准星".equals(looks.get("chest_" + ARMOR_B)), "independent look for same name");
            check("saved.helmet.金冠".equals(looks.get("helmet_" + HAT)), "saved helmet in a fresh client");
            mc.player.setItemSlot(EquipmentSlot.HEAD, tagged(Items.DIAMOND_HELMET, HAT, null));
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, null));
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(58);
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.player.setXRot(25);
            mc.player.setYRot(0);
        });
        game.waitFor(mc -> snowflake(mc) && localCount("placed", true) == 1, 240);
        game.waitTicks(12);
        game.takeScreenshot("restored-layers");
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_B, null));
        });
        game.waitFor(mc -> !snowflake(mc) && localCount("placed", true) > 0, 240);
        game.runOnClient(mc -> {
            String restored = localField("placed", true).toString();
            check(restored.contains("snowflake_large2") && !restored.contains("snowflake_large3")
                    && !restored.contains("foreign_mount"), "reloaded only the selected player's model");
        });
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        });
        game.waitTicks(3);
        game.runOnClient(mc -> check(!snowflake(mc) && localCount("placed", true) == 0, "no effects on empty slots"));
        game.runOnClient(mc -> check(runRuneCommand(mc, "look wardrobe chest") == 1, "open wardrobe after restart"));
        game.waitTicks(4);
        game.runOnClient(mc -> chooseLook(mc, RunePart.CHEST, "saved.chest.风步", true));
        game.waitFor(mc -> "RECORDED".equals(field(field(mc.gui.screen(), "scene"), "motion").toString()), 100);
        game.runOnClient(mc -> {
            var scene = field(mc.gui.screen(), "scene");
            check((float)field(field(scene, "track"), "maxLift") > 1, "persisted jump height in fresh client");
            mc.gui.setScreen(null);
        });
        System.out.println("RuneRestart passed: item UUIDs, selected player, saved movement and other-player filter in a clean client");
    }

    private void testAim(ClientGameTestContext game) {
        var commands = new CommandDispatcher<FabricClientCommandSource>();
        commands.register(RuneCommands.tree());
        var messages = new StringBuilder();
        var errors = new StringBuilder();
        var source = (FabricClientCommandSource) Proxy.newProxyInstance(RuneGameTest.class.getClassLoader(),
                new Class<?>[]{FabricClientCommandSource.class}, (proxy, method, args) -> {
                    if (method.getName().equals("sendFeedback")) messages.append(((Component) args[0]).getString());
                    if (method.getName().equals("sendError")) errors.append(((Component) args[0]).getString());
                    return null;
                });
        var file = FabricLoader.getInstance().getConfigDir().resolve("translex/rune-library/saved.chest.准星.json");
        try {
            var origin = game.computeOnClient(mc -> mc.player.position());
            Vec3 at = origin.add(0, 0, 5.5);
            var decoy = game.computeOnClient(mc -> {
                simulate = false;
                lobby = true;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.player.setYRot(0);
                mc.player.setXRot(0);
                mc.player.setOldPosAndRot();
                other.setPos(at);
                other.setOldPosAndRot();
                RemotePlayer closer = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "CloserBystander"));
                closer.setId(nextId++);
                closer.setPos(origin.add(1.45, 0, 1.45));
                closer.setOldPosAndRot();
                closer.setNoGravity(true);
                mc.level.addEntity(closer);
                return closer;
            });
            game.waitTicks(3);
            var crowd = game.computeOnClient(mc -> {
                var people = new java.util.ArrayList<RemotePlayer>();
                for (int i = 0; i < 24; i++) {
                    var person = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "Passing" + i));
                    person.setId(nextId++);
                    person.setNoGravity(true);
                    person.setPos(at.add((i % 2 == 0 ? -1 : 1) * (2.5 + (i / 2) % 3), 0, i / 6 - 2));
                    person.setOldPosAndRot();
                    mc.level.addEntity(person);
                    people.add(person);
                }
                return people;
            });
            game.runOnClient(mc -> {
                check(!SkyBlockRunes.active(), "lobby capture never activates SkyBlock filters");
                mc.player.setYRot(90);
                check(commands.execute("runes record target", source) == 0, "no nearest fallback on a miss");
                mc.player.setYRot(0);
                BlockPos wall = BlockPos.containing(mc.player.getEyePosition().add(0, 0, 2.5));
                var original = mc.level.getBlockState(wall);
                try {
                    mc.level.setBlock(wall, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS, 0);
                    check(commands.execute("runes record target", source) == 0, "solid wall blocks crosshair");
                } finally {
                    mc.level.setBlock(wall, original, Block.UPDATE_CLIENTS, 0);
                }
                other.setInvisible(true);
                check(commands.execute("runes record target", source) == 0, "ignore invisible players");
                other.setInvisible(false);
                errors.setLength(0);
                // Another player occupies the camera itself. A ray starting inside them cannot
                // deliberately target their visible body.
                decoy.setPos(origin);
                decoy.setOldPosAndRot();
                check(commands.execute("runes record capture target chest 准星", source) == 1, "capture crosshair wearer " + errors);
                check(messages.toString().contains("RuneLabPeer") && !messages.toString().contains("CloserBystander"),
                        "choose aimed player, not nearest");
                mc.player.setYRot(-90);
                decoy.setPos(at.add(.55, 0, 0));
                decoy.setOldPosAndRot();
            });
            game.waitTicks(2);
            game.runOnClient(mc -> {
                packet(mc, SOUL, at.add(0, 1.1, 0), false);
                for (var person : crowd) packet(mc, CLOUD, person.position().add(0, 1.3, 0), false);
                decoy.setPos(at.add(1.6, 0, 0));
                decoy.setOldPosAndRot();
            });
            var barrier = BlockPos.containing(origin.add(0, 1.6, 2.5));
            var before = game.computeOnClient(mc -> mc.level.getBlockState(barrier));
            game.runOnClient(mc -> mc.level.setBlock(barrier, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS, 0));
            game.waitTicks(2);
            game.runOnClient(mc -> {
                packet(mc, WITCH, at.add(0, 1, 0), false);
                mc.level.setBlock(barrier, before, Block.UPDATE_CLIENTS, 0);
            });
            game.waitTicks(2);
            var displays = game.computeOnClient(mc -> {
                Vec3 mine = at.add(0, 1.1, 0);
                Vec3 theirs = decoy.position().add(0, 1.1, 0);
                packet(mc, new DustParticleOptions(0x5aeeab, 0.6f), mine, false);
                packet(mc, HEART, theirs, false);
                packet(mc, WITCH, mine.lerp(theirs, .5), false);
                packet(mc, NOTE, origin.add(0, 1.8, 0), false);
                // Two vanilla spread points from one target-centred packet fall on opposite players.
                for (var kind : java.util.List.of(FLAME, SMOKE)) {
                    var p = new ClientboundLevelParticlesPacket(kind, false, false, mine.x, mine.y, mine.z,
                            .65f, .12f, .22f, .02f, 2);
                    check(!SkyBlockRunes.hideParticle(mc.level, p), "sampling leaves vanilla handling enabled");
                    if (kind == FLAME) SkyBlockRunes.observeParticlePoint(p, mine.x, mine.y, mine.z, 0, .01, 0);
                    SkyBlockRunes.observeParticlePoint(p, theirs.x, theirs.y, theirs.z, 0, 0, 0);
                }
                var targetModel = model(mc, at.add(0, .04, 0), "snowflake_large2");
                var foreign = model(mc, decoy.position().add(0, .04, 0), "snowflake_large3");
                var conflict = model(mc, at.add(.8, .06, 0), "ambiguous");
                var mounted = model(mc, at.add(.1, .2, 0), "foreign_mount");
                for (var display : java.util.List.of(targetModel, foreign, conflict, mounted)) mc.level.addEntity(display);
                check(mounted.startRiding(decoy, true, false), "fixture attached to bystander");
                mounted.setPos(at.add(.1, .2, 0));
                return java.util.List.of(targetModel, foreign, conflict, mounted);
            });
            game.waitTicks(3);
            game.runOnClient(mc -> {
                // Switch who is under the crosshair. The original player remains the recording anchor.
                other.setPos(decoy.position());
                other.setOldPosAndRot();
                decoy.setPos(at);
                decoy.setOldPosAndRot();
                mc.player.setYRot(0);
                displays.getFirst().setPos(at.add(.1, 1.6, 0));
                // The wrong flake is now directly on the selected player's body. Both flakes
                // must retain the assignment they received when they were still on the ground.
                displays.get(1).setPos(other.position().add(0, 1.5, 0));
            });
            game.waitTicks(2);
            game.runOnClient(mc -> {
                packet(mc, END_ROD, other.position().add(0, 1, 0), false);
                packet(mc, SPLASH, at.add(0, 1, 0), false);
                other.setPos(origin.add(0, 0, 18));
                other.setOldPosAndRot();
            });
            game.waitFor(mc -> Files.isRegularFile(file) || !errors.isEmpty(), 200);
            check(errors.isEmpty(), "aim capture saved " + errors);
            String json = Files.readString(file);
            var data = JsonParser.parseString(json).getAsJsonObject();
            check(data.get("targeted").getAsBoolean() && !json.contains("RuneLabPeer") && !json.contains("CloserBystander")
                    && !json.contains(other.getUUID().toString()), "no recorded player identity");
            var packets = data.getAsJsonArray("particles");
            check(packets.size() == 3 && packets.get(0).getAsJsonObject().get("type").getAsString().equals("minecraft:dust")
                    && packets.get(1).getAsJsonObject().getAsJsonArray("points").size() == 1
                    && packets.get(2).getAsJsonObject().get("type").getAsString().equals("minecraft:end_rod"),
                    "kept the target and one point, rejected bystander and fully rejected batch " + packets);
            check(!data.getAsJsonArray("models").isEmpty() && json.contains("snowflake_large2")
                    && !json.contains("ambiguous") && !json.contains("foreign_mount")
                    && !json.contains("snowflake_large3") && !json.contains("snowflake_large1"),
                    "only the aimed wearer's cosmetic survived");
            boolean rising = false;
            for (var item : data.getAsJsonArray("models")) {
                if (item.getAsJsonObject().getAsJsonObject("offset").get("y").getAsDouble() > 1) rising = true;
            }
            check(rising, "retained the target's airborne flake after separation");
            game.runOnClient(mc -> {
                check(commands.execute("runes record stop", source) == 0, "recording ended on target leaving");
                errors.setLength(0);
                for (var display : displays) mc.level.removeEntity(display.getId(), Entity.RemovalReason.DISCARDED);
                for (var person : crowd) mc.level.removeEntity(person.getId(), Entity.RemovalReason.DISCARDED);
                mc.level.removeEntity(decoy.getId(), Entity.RemovalReason.DISCARDED);
                other.setPos(at);
                other.setOldPosAndRot();
                lobby = false;
                simulate = true;
            });
            game.waitTicks(3);
            game.runOnClient(mc -> {
                check(commands.execute("runes record target", source) == 1, "SkyBlock targeted raw recording");
                check(commands.execute("runes record cancel", source) == 1, "cancel targeted recording");
                check(errors.isEmpty(), "no crosshair errors " + errors);
                lobby = true;
                simulate = false;
            });
            game.waitTicks(3);
            // Use Fabric's real client command source and key mapping, not just the command stub.
            var folder = FabricLoader.getInstance().getConfigDir().resolve("translex/rune-recordings");
            var existing = recordings(folder);
            var key = ModKeybindings.RECORD_RUNE_TARGET;
            var button = InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_F9);
            try {
                game.runOnClient(mc -> {
                    check(key.isUnbound(), "crosshair shortcut starts unbound");
                    key.setKey(button);
                    KeyMapping.resetMapping();
                    KeyMapping.click(button);
                });
                game.waitTicks(3);
                game.runOnClient(mc -> {
                    check(commands.execute("runes record self", source) == 0, "key started a lobby recording");
                    errors.setLength(0);
                    mc.player.setYRot(90);
                    packet(mc, END_ROD, other.position().add(0, 1, 0), false);
                    KeyMapping.click(button);
                });
                game.waitTicks(3);
                game.runOnClient(mc -> check(commands.execute("runes record stop", source) == 0, "key stopped recording"));
                game.waitFor(mc -> recordings(folder).stream().anyMatch(p -> !existing.contains(p)), 200);
                var fresh = recordings(folder).stream().filter(p -> !existing.contains(p)).toList();
                check(fresh.size() == 1, "one raw file from the shortcut");
                String raw = Files.readString(fresh.getFirst());
                check(JsonParser.parseString(raw).getAsJsonObject().get("targeted").getAsBoolean()
                        && raw.contains("minecraft:end_rod") && !raw.contains("RuneLabPeer"), "shortcut saved target only");
            } finally {
                game.runOnClient(mc -> {
                    key.setKey(key.getDefaultKey());
                    KeyMapping.resetMapping();
                    lobby = false;
                    simulate = true;
                    mc.player.setYRot(0);
                });
            }
            // 验证：排除 Hypixel UUID v2 NPC、大厅自动切换、按玩家名锁定与旋舞南瓜宽半径专属模型放行。
            var npcAndPumpkin = game.computeOnClient(mc -> {
                lobby = true;
                simulate = false;
                mc.player.setYRot(0);
                mc.player.setXRot(0);
                mc.player.setOldPosAndRot();
                var npcId = new UUID(0x1122334455662777L, 0x8899aabbccddeeffL);
                check(npcId.version() == 2, "UUID v2 NPC fixture");
                var npc = new RemotePlayer(mc.level, new GameProfile(npcId, "HubNpcFake"));
                npc.setId(nextId++);
                npc.setNoGravity(true);
                npc.setPos(origin.add(0, 0, 1.5));
                npc.setOldPosAndRot();
                mc.level.addEntity(npc);

                // record others 在非 SkyBlock 大厅自动切 lobby 模式，跳过更近的 UUID v2 NPC 锁定真实玩家并显示其名。
                messages.setLength(0);
                errors.setLength(0);
                check(commands.execute("runes record others", source) == 1, "record others skips NPC in lobby " + errors);
                check(messages.toString().contains("RuneLabPeer") && !messages.toString().contains("HubNpcFake"),
                        "record others locks real player and reports name: " + messages);
                check(commands.execute("runes record cancel", source) == 1, "cancel others recording");

                // record player <name> 支持忽略大小写按名锁定，且拒绝 NPC 与不存在的名字。
                messages.setLength(0);
                errors.setLength(0);
                check(commands.execute("runes record player HubNpcFake", source) == 0, "record player rejects UUID v2 NPC");
                check(commands.execute("runes record player NobodyHere", source) == 0, "record player rejects unknown name");
                errors.setLength(0);
                check(commands.execute("runes record player runelabpeer", source) == 1, "record player locks by name " + errors);
                check(messages.toString().contains("RuneLabPeer"), "record player feedback names wearer: " + messages);
                check(commands.execute("runes record cancel", source) == 1, "cancel player recording");

                // 将 NPC 放在目标身旁 0.5 格处，并生成距目标 2.8 格的已知旋舞南瓜模型；NPC 不应把目标特效当竞争误拦。
                npc.setPos(at.add(0.5, 0, 0));
                npc.setOldPosAndRot();
                var pumpkin = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, mc.level);
                pumpkin.setId(nextId++);
                pumpkin.setPos(at.add(2.8, 0.3, 0));
                pumpkin.setOldPosAndRot();
                var stack = new ItemStack(Items.PAPER);
                stack.set(DataComponents.ITEM_MODEL, Identifier.parse("hypixel_skyblock:item/cosmetic/bundles/halloween26/pumpkin_1_tintable"));
                check(pumpkin.getSlot(0).set(stack), "install pumpkin model");
                mc.level.addEntity(pumpkin);
                return java.util.List.<Entity>of(npc, pumpkin);
            });
            var beforePumpkin = recordings(folder);
            try {
                game.waitTicks(2);
                game.runOnClient(mc -> {
                    errors.setLength(0);
                    check(commands.execute("runes record target", source) == 1, "target lock ignores nearby NPC " + errors);
                });
                game.waitTicks(2);
                game.runOnClient(mc -> {
                    packet(mc, new DustParticleOptions(0xDB911B, 1.0f), at.add(0, 0.8, 0), false);
                });
                game.waitTicks(2);
                game.runOnClient(mc -> check(commands.execute("runes record stop", source) == 1, "save pumpkin target clip"));
                game.waitFor(mc -> recordings(folder).stream().anyMatch(p -> !beforePumpkin.contains(p)), 200);
                var saved = recordings(folder).stream().filter(p -> !beforePumpkin.contains(p)).toList();
                check(saved.size() == 1, "saved one pumpkin target clip");
                String raw = Files.readString(saved.getFirst());
                check(raw.contains("pumpkin_1_tintable") && raw.contains("minecraft:dust"),
                        "NPC beside target did not veto particle and wide known pumpkin model survived");
            } finally {
                game.runOnClient(mc -> {
                    for (var entity : npcAndPumpkin) mc.level.removeEntity(entity.getId(), Entity.RemovalReason.DISCARDED);
                    lobby = false;
                    simulate = true;
                    mc.player.setYRot(0);
                });
            }
            System.out.println("RuneFocus passed: aim lock, miss, wall, invisible, bystander, spread, detachment, loss, shortcut, NPC filter, player lock and wide cosmetic models");
        } catch (Exception e) {
            throw new AssertionError("Crosshair capture " + errors, e);
        }
    }

    private static java.util.List<Path> recordings(Path folder) {
        try (var files = Files.list(folder)) {
            return files.filter(path -> path.toString().endsWith(".json") && path.toFile().length() > 0).toList();
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private void testCollection(ClientGameTestContext game) {
        var commands = new CommandDispatcher<FabricClientCommandSource>();
        commands.register(RuneCommands.tree());
        var messages = new StringBuilder();
        var errors = new StringBuilder();
        var source = (FabricClientCommandSource) Proxy.newProxyInstance(RuneGameTest.class.getClassLoader(),
                new Class<?>[]{FabricClientCommandSource.class}, (proxy, method, args) -> {
                    if (method.getName().equals("sendFeedback")) messages.append(((Component) args[0]).getString());
                    if (method.getName().equals("sendError")) errors.append(((Component) args[0]).getString());
                    return null;
                });
        var config = FabricLoader.getInstance().getConfigDir().resolve("translex");
        try {
            String previous;
            try (var recordings = Files.list(config.resolve("rune-recordings"))) {
                previous = recordings.findFirst().orElseThrow().getFileName().toString();
            }
            game.runOnClient(mc -> {
                mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, null));
                mc.player.setItemSlot(EquipmentSlot.HEAD, tagged(Items.DIAMOND_HELMET, HAT, null));
                check(commands.execute("runes look off", source) == 1, "reset prior test selections");
                check(commands.execute("runes look set chest snowrider", source) == 1, "select original look");
                check(commands.execute("runes look add chest lobby_ice_wings", source) == 1, "add local lobby wings");
                check(commands.execute("runes look add chest lobby_ice_wings", source) == 1, "look add is idempotent");
                check(ModConfig.runeSettings().items().get("chest_" + ARMOR_A).equals("snowrider+lobby_ice_wings"), "two layers");
                lobby = true;
                simulate = false;
            });
            game.waitTicks(3);
            var display = game.computeOnClient(mc -> {
                check(!SkyBlockRunes.active(), "lobby does not run the SkyBlock filters or local gear");
                check(commands.execute("runes record", source) == 1, "clickable lobby recording menu");
                check(commands.execute("runes record capture others chest 冰翼", source) == 1, "capture and equip");
                var flake = model(mc, other.position().add(0, .06, 0), "snowflake_large2");
                mc.level.addEntity(flake);
                return flake;
            });
            for (int i = 0; i < 12; i++) {
                int n = i;
                game.runOnClient(mc -> {
                    packet(mc, new DustParticleOptions(0x56edff, 0.72f),
                            other.position().add(.6 * Math.sin(n), 1.5, .6 * Math.cos(n)), false);
                    display.setYRot(8 * n);
                });
                game.waitTick();
            }
            game.runOnClient(mc -> {
                check(commands.execute("runes record stop", source) == 1, "commit capture");
                mc.level.removeEntity(display.getId(), Entity.RemovalReason.DISCARDED);
            });
            var file = config.resolve("rune-library/saved.chest.冰翼.json");
            String expected = "snowrider+lobby_ice_wings+saved.chest.冰翼";
            game.waitFor(mc -> errors.length() > 0 || RunePart.CHEST.selectable("saved.chest.冰翼"), 200);
            check(errors.isEmpty() && Files.isRegularFile(file), "persisted lobby capture " + errors);
            check(Files.readString(file).contains("snowflake_large2"), "model included in saved clip");
            game.runOnClient(mc -> {
                check(commands.execute("runes look library", source) == 1 && messages.toString().contains("冰翼"), "collection menu");
                check(commands.execute("runes record save", source) == 1, "save last sample menu");
                check(commands.execute("runes debug reload", source) == 1 && ModConfig.reload(), "cold library and TOML reload");
                check("snowrider+lobby_ice_wings".equals(ModConfig.runeSettings().items().get("chest_" + ARMOR_A))
                        && ModConfig.runeSettings().local().isEmpty(), "lobby recording stored without touching equipment or defaults");
                lobby = false;
                simulate = true;
                mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, null));
                mc.player.setItemSlot(EquipmentSlot.HEAD, tagged(Items.DIAMOND_HELMET, HAT, null));
                check(commands.execute("runes look add chest 冰翼", source) == 1, "apply a lobby clip to the chosen chestplate");
                check(ModConfig.reload() && expected.equals(ModConfig.runeSettings().items().get("chest_" + ARMOR_A)), "layer order round trip");
                check(commands.execute("runes record import helmet " + previous + " 金冠", source) == 1, "import old raw file");
                mc.particleEngine.clearParticles();
                mc.player.setXRot(20);
            });
            game.waitFor(mc -> errors.length() > 0 || "saved.helmet.金冠".equals(ModConfig.runeSettings().items().get("helmet_" + HAT)), 200);
            check(errors.isEmpty(), "imported head clip " + errors);
            game.waitFor(mc -> snowflake(mc) && localCount("placed", true) > 0, 120);
            game.waitTicks(9);
            game.takeScreenshot("layered-look");
            game.runOnClient(mc -> {
                check(localCount("placed", true) == 1, "keep the near recording and exclude the unrelated 6-block model");
                check(commands.execute("runes filter self show", source) == 1, "turn off replacement");
                mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, "FUTURE_RUNE"));
            });
            game.waitTicks(2);
            game.runOnClient(mc -> {
                check(!snowflake(mc) && localCount("placed", true) == 0, "future rune suspends every chest layer");
                check(commands.execute("runes look remove chest 冰翼", source) == 1, "remove only saved look");
                check(ModConfig.runeSettings().items().get("chest_" + ARMOR_A).equals("snowrider+lobby_ice_wings"), "retained other layers");
                check(commands.execute("runes look add chest 冰翼", source) == 1, "restore saved look by its name");
                check(commands.execute("runes record save chest 冰翼", source) == 0, "duplicate does not overwrite");
                check(!errors.isEmpty(), "duplicate feedback");
                errors.setLength(0);
                check(commands.execute("runes look off", source) == 1, "disable appearances without deleting saved clips");
                check(Files.isRegularFile(file), "recording still available");
                mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, null));
                check(commands.execute("runes look set weapon spirit", source) == 1, "weapon style");
                check(commands.execute("runes look add weapon lightning", source) == 1, "second kill style");
            });
            game.waitTicks(3);
            game.runOnClient(mc -> {
                mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, null));
                var mob = new Zombie(mc.level);
                mob.setId(nextId++);
                mob.setPos(mc.player.position().add(0, 0, 3));
                mc.level.addEntity(mob);
                mc.getConnection().handleDamageEvent(new ClientboundDamageEventPacket(mob,
                        mc.level.damageSources().playerAttack(mc.player)));
                mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                mc.getConnection().handleEntityEvent(new ClientboundEntityEventPacket(mob, EntityEvent.DEATH));
                SkyBlockRunes.onDeath(mc.level, mob);
                check(localCount("bursts", false) == 2, "two kill bursts, captured weapon at impact, no duplicate");
                mc.level.removeEntity(mob.getId(), Entity.RemovalReason.DISCARDED);
                var contested = new Zombie(mc.level);
                contested.setId(nextId++);
                contested.setPos(mc.player.position().add(0, 0, 3));
                mc.level.addEntity(contested);
                mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, null));
                mc.getConnection().handleDamageEvent(new ClientboundDamageEventPacket(contested,
                        mc.level.damageSources().playerAttack(mc.player)));
                mc.getConnection().handleDamageEvent(new ClientboundDamageEventPacket(contested,
                        mc.level.damageSources().playerAttack(other)));
                mc.getConnection().handleEntityEvent(new ClientboundEntityEventPacket(contested, EntityEvent.DEATH));
                check(localCount("bursts", false) == 2, "another player delivered the finishing blow");
                mc.level.removeEntity(contested.getId(), Entity.RemovalReason.DISCARDED);
            });
            game.waitTicks(20);
            Vec3 firstKill = game.computeOnClient(mc -> mc.player.position().add(0, 0, 4.5));
            var effect = game.computeOnClient(mc -> {
                check(commands.execute("runes record capture self weapon 冰爆", source) == 1, "record a kill effect");
                var mob = new Zombie(mc.level);
                mob.setId(nextId++);
                mob.setPos(firstKill);
                mob.setNoGravity(true);
                mc.level.addEntity(mob);
                var center = mob.getBoundingBox().getCenter();
                mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, null));
                mc.getConnection().handleDamageEvent(new ClientboundDamageEventPacket(mob,
                        mc.level.damageSources().playerAttack(mc.player)));
                mc.getConnection().handleEntityEvent(new ClientboundEntityEventPacket(mob, EntityEvent.DEATH));
                packet(mc, new DustParticleOptions(0x7f60ff, .8f), center, false);
                var plate = model(mc, center, "snowflake_large3");
                mc.level.addEntity(plate);
                mc.level.removeEntity(mob.getId(), Entity.RemovalReason.DISCARDED);
                return plate;
            });
            game.waitTicks(8);
            game.runOnClient(mc -> {
                mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_B, null));
                check(commands.execute("runes record stop", source) == 1, "save kill clip");
                mc.level.removeEntity(effect.getId(), Entity.RemovalReason.DISCARDED);
            });
            game.waitFor(mc -> errors.length() > 0 || ModConfig.runeSettings().items().get("weapon_" + SWORD_A).contains("saved.weapon.冰爆"), 200);
            check(errors.isEmpty(), "weapon capture saved " + errors);
            game.runOnClient(mc -> {
                check(!ModConfig.runeSettings().items().containsKey("weapon_" + SWORD_B), "recording destination frozen at start");
                mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, null));
                check(commands.execute("runes look set weapon 冰爆", source) == 1, "equip recorded kill only");
                mc.particleEngine.clearParticles();
            });
            game.waitTicks(4);
            var victim = game.computeOnClient(mc -> {
                check(localCount("placed", true) == 0, "no looping while weapon is idle");
                var mob = new Zombie(mc.level);
                mob.setId(nextId++);
                mob.setPos(mc.player.position().add(2, 0, 2));
                mob.setNoGravity(true);
                mc.level.addEntity(mob);
                mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, null));
                mc.getConnection().handleDamageEvent(new ClientboundDamageEventPacket(mob,
                        mc.level.damageSources().playerAttack(mc.player)));
                mob.setHealth(0); // alternate health-based death path, no DEATH status packet
                return mob;
            });
            game.waitTicks(2);
            game.runOnClient(mc -> {
                check(localCount("placed", true) == 1, "health transition starts a saved weapon effect exactly once");
                var poses = (java.util.List<?>) localField("placed", true);
                var pose = poses.getFirst();
                var position = pose.getClass().getDeclaredMethod("position");
                position.setAccessible(true);
                Vec3 point = (Vec3) position.invoke(pose);
                check(point.distanceToSqr(victim.getBoundingBox().getCenter()) < .03,
                        "recorded effect moved to new victim " + point + " vs " + victim.getBoundingBox().getCenter());
                mc.level.removeEntity(victim.getId(), Entity.RemovalReason.DISCARDED);
            });
            game.waitTicks(10);
            game.runOnClient(mc -> check(localCount("placed", true) == 0, "recorded kill finishes instead of looping"));
            check(errors.isEmpty(), "unexpected collection errors " + errors);
            System.out.println("RuneCollection passed: lobby capture, named save, reload, import, stacking, contested kills");
        } catch (Exception e) {
            throw new AssertionError("collection and kill test " + errors, e);
        }
    }

    private static void press(Minecraft mc, String key) {
        String text = Component.translatable(key).getString();
        var button = mc.gui.screen().children().stream().filter(w -> w instanceof net.minecraft.client.gui.components.Button b
                && b.active && b.getMessage().getString().equals(text)).findFirst().orElseThrow(() -> new AssertionError(key));
        ((net.minecraft.client.gui.components.Button) button).onPress(null);
    }

    private static void testWardrobe(ClientGameTestContext game) {
        game.runOnClient(mc -> {
            ModConfig.get().localRunes.clear();
            ModConfig.get().hideOwnSkyBlockRunes = false;
            ModConfig.get().replaceBoundRunes = true;
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            check(runRuneCommand(mc, "record capture self chest 星尘") == 1, "record a wardrobe fixture");
        });
        for (int t = 0; t < 12; t++) {
            int step = t;
            game.runOnClient(mc -> {
                for (int i = 0; i < 6; i++) {
                    double angle = Math.PI * i / 3 + step * .18;
                    packet(mc, new DustParticleOptions((i & 1) == 0 ? 0x5affeb : 0xfaaaff, 1.15f),
                            mc.player.position().add(.77 * Math.cos(angle), .48 + i * .22, .77 * Math.sin(angle)), false);
                }
            });
            game.waitTick();
        }
        game.runOnClient(mc -> check(runRuneCommand(mc, "record stop") == 1, "save the preview fixture"));
        game.waitFor(mc -> RunePart.CHEST.selectable("saved.chest.星尘"), 160);
        game.runOnClient(mc -> {
            mc.particleEngine.clearParticles();
            mc.player.setItemSlot(EquipmentSlot.HEAD, tagged(Items.DIAMOND_HELMET, HAT, "CROWNED"));
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.IRON_CHESTPLATE, ARMOR_A, "SNOWRIDER"));
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_B, "SNOWRIDER"));
            check(runRuneCommand(mc, "look wardrobe") == 1, "look wardrobe command");
        });
        game.waitTicks(9);
        game.runOnClient(mc -> {
            var screen = mc.gui.screen();
            check(screen != null && screen.getClass().getSimpleName().equals("RuneWardrobe"), "wardrobe opened");
            System.out.println("RuneWardrobe size " + screen.width + " x " + screen.height);
            check(mc.level.players().size() == 1, "a mannequin must not join the level");
            check(mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE), "real armor not modified");
        });
        game.takeScreenshot("look wardrobe");
        game.waitTicks(21);
        game.takeScreenshot("wardrobe-flying");
        game.runOnClient(mc -> {
            chooseLook(mc, RunePart.CHEST, "snowrider", true);
            chooseLook(mc, RunePart.CHEST, "lobby_ice_wings", false);
            queryWardrobe(mc, "");
            check(ModConfig.runeSettings().items().isEmpty(), "wardrobe selection is only a draft");
            check(mc.gui.screen().keyPressed(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_F, 0, 0)), "turn avatar");
        });
        game.waitTicks(6);
        game.takeScreenshot("wardrobe-wings");
        int frames = Integer.getInteger("translex.lab.frames", 0);
        if (frames > 1) {
            var times = new java.util.ArrayList<Integer>();
            for (int i = 0; i < frames; i++) {
                final int frame = i;
                game.runOnClient(mc -> {
                    var screen = mc.gui.screen();
                    var stage = (top.iencand.translex.client.screen.floating.Rect)field(field(screen, "layout"), "stage");
                    double x = stage.x() + stage.width() * .5, y = stage.y() + stage.height() * .5;
                    double step = 360.0 / (frames - 1) / 1.55;
                    if (frame > 0) {
                        screen.mouseClicked(mouse(x, y, false), false);
                        screen.mouseDragged(mouse(x + step, y, false), step, 0);
                        screen.mouseReleased(mouse(x + step, y, false));
                    }
                    times.add((int)field(field(screen, "scene"), "age"));
                });
                game.takeScreenshot(String.format(java.util.Locale.ROOT, "wardrobe-demo-%03d", i));
                game.waitTick();
            }
            try {
                Files.writeString(FabricLoader.getInstance().getGameDir().resolve("wardrobe-times.json"), times.toString());
            } catch (java.io.IOException e) { throw new AssertionError(e); }
        }
        var frozen = game.computeOnClient(mc -> {
            var screen = mc.gui.screen();
            var scene = field(screen, "scene");
            screen.keyPressed(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_SPACE, 0, 0));
            check(Boolean.TRUE.equals(field(scene, "paused")), "pause animation");
            var stage = (top.iencand.translex.client.screen.floating.Rect) field(field(screen, "layout"), "stage");
            int x = stage.x() + stage.width() / 2, y = stage.y() + stage.height() / 2;
            float prior = (float) field(scene, "yaw");
            screen.mouseClicked(mouse(x, y, false), false);
            screen.mouseDragged(mouse(x + 32, y - 8, false), 32, -8);
            screen.mouseReleased(mouse(x + 32, y - 8, false));
            check(prior != (float) field(scene, "yaw"), "drag to orbit");
            screen.mouseScrolled(x, y, 0, 2);
            check((float) field(scene, "zoom") > 1, "zoom in");
            screen.mouseClicked(mouse(x, y, false), true);
            check((float) field(scene, "zoom") == 1, "reset view");
            return (int) field(scene, "age");
        });
        game.waitTicks(6);
        game.runOnClient(mc -> {
            check(frozen == (int) field(field(mc.gui.screen(), "scene"), "age"), "paused clock does not advance");
            press(mc, "translex.runes.wardrobe.save");
            check("snowrider+lobby_ice_wings".equals(ModConfig.runeSettings().items().get("chest_" + ARMOR_B))
                    && !ModConfig.runeSettings().items().containsKey("chest_" + ARMOR_A), "saved held armor rather than equipped armor");
            chooseLook(mc, RunePart.CHEST, "prancing_pumpkin", true);
            mc.gui.screen().onClose();
            check(ModConfig.runeSettings().items().get("chest_" + ARMOR_B).startsWith("snowrider+"), "closing discards new trial");
            mc.options.guiScale().set(1);
            mc.resizeGui();
            var key = ModKeybindings.RUNE_WARDROBE;
            check(key.isUnbound(), "wardrobe shortcut starts unbound");
            var input = InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_F10);
            key.setKey(input);
            KeyMapping.resetMapping();
            KeyMapping.click(input);
        });
        game.waitTicks(7);
        game.runOnClient(mc -> {
            var key = ModKeybindings.RUNE_WARDROBE;
            key.setKey(key.getDefaultKey());
            KeyMapping.resetMapping();
            var screen = mc.gui.screen();
            check(screen != null && screen.getClass().getSimpleName().equals("RuneWardrobe"), "wardrobe shortcut");
            System.out.println("RuneWardrobe large size " + screen.width + " x " + screen.height);
            check(mc.getWindow().getGuiScale() == 1 && (int)field(screen, "uiScale") == 2,
                    "native scale 1 uses a local 2x text grid");
            check(((String)field(field(screen, "scene"), "look")).equals("snowrider+lobby_ice_wings"), "open on saved look");
        });
        game.takeScreenshot("wardrobe-large");
        game.runOnClient(mc -> {
            chooseLook(mc, RunePart.CHEST, "prancing_pumpkin", true);
            queryWardrobe(mc, "");
        });
        game.waitTicks(5);
        game.takeScreenshot("wardrobe-pumpkin");
        int styles = 0;
        for (RunePart part : RunePart.values()) {
            game.runOnClient(mc -> {
                if (field(mc.gui.screen(), "part") != part) {
                    var tabs = (java.util.List<?>) field(mc.gui.screen(), "tabs");
                    ((net.minecraft.client.gui.components.Button) tabs.get(part.ordinal())).onPress(null);
                    check(field(mc.gui.screen(), "part") == part, "look wardrobe tab " + part);
                }
            });
            for (var choice : part.choices()) {
                String name = choice.value();
                if (name.equals("off")) continue;
                game.runOnClient(mc -> {
                    chooseLook(mc, part, name, true);
                    check(name.equals(field(field(mc.gui.screen(), "scene"), "look")), "active preview " + name);
                });
                game.waitTicks(3);
                if (java.util.Set.of("smitten","lobby_dark_angel","rainbow","golden","lightning","soul_slice","fiery_burst","saved.chest.星尘").contains(name)) {
                    if ("golden".equals(name)) {
                        game.takeScreenshot("wardrobe-zoom-text");
                        game.getInput().resizeWindow(1920, 1080);
                        game.waitTicks(5);
                        game.runOnClient(mc -> {
                            var screen = mc.gui.screen();
                            var panel = (top.iencand.translex.client.screen.floating.Rect) field(field(screen, "layout"), "panel");
                            check(panel.width() == 570 && panel.height() == 440, "large preset adapts to a larger framebuffer");
                            check("golden".equals(field(screen, "query")), "preserve filter across window resize");
                            check(mc.getWindow().getGuiScale() == 1 && (int)field(screen,"uiScale") == 2, "look set scale does not edit game options");
                        });
                        game.takeScreenshot("wardrobe-1080p");
                        game.runOnClient(mc -> {
                            var screen = mc.gui.screen();
                            var reset = (net.minecraft.client.gui.components.Button) field(screen, "clearQuery");
                            int scale = (int)field(screen, "uiScale");
                            var event = mouse((reset.getX()+5)*scale, (reset.getY()+5)*scale, false);
                            check(screen.mouseClicked(event, false), "hit clear box at scaled coordinates");
                            screen.mouseReleased(event);
                            check("".equals(field(screen,"query")) && ((java.util.List<?>)field(screen,"filtered")).size() >= 13,
                                    "clearing golden search restores the bow list");
                        });
                        game.waitTicks(3);
                        game.takeScreenshot("wardrobe-1080p-all");
                        game.getInput().resizeWindow(854, 480);
                        game.waitTicks(3);
                    }
                    game.runOnClient(mc -> queryWardrobe(mc, ""));
                    game.takeScreenshot(name.startsWith("saved.") ? "wardrobe-saved" : "wardrobe-" + name.replace('_','-'));
                }
                styles++;
            }
        }
        check(styles >= 79, "built-ins and recording are present in the wardrobe");
        game.runOnClient(mc -> {
            check(mc.level.players().size() == 1 && mc.player.getMainHandItem().is(Items.DIAMOND_CHESTPLATE),
                    "no mannequin or inventory mutations after trying the catalogue");
            check(ModConfig.runeSettings().items().size() == 1, "demo-only categories left no bindings");
            mc.gui.screen().onClose();
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            check(runRuneCommand(mc, "look wardrobe") == 1, "open an item without UUID");
        });
        game.waitTicks(4);
        game.runOnClient(mc -> {
            chooseLook(mc, RunePart.WEAPON, "hearts", true);
            var save = (net.minecraft.client.gui.components.Button) field(mc.gui.screen(), "save");
            check(!save.active, "preview-only gear cannot save an accidental default");
            var screen = mc.gui.screen();
            var old = (top.iencand.translex.client.screen.floating.Rect) field(field(screen,"layout"),"panel");
            int scale = (int)field(screen, "uiScale");
            int x = (old.x() + old.width() - 2) * scale, y = (old.y() + old.height() - 2) * scale;
            screen.mouseClicked(mouse(x, y, false), false);
            screen.mouseDragged(mouse(x - 120*scale, y - 100*scale, false), -120*scale, -100*scale);
            screen.mouseReleased(mouse(x - 120*scale, y - 100*scale, false));
            var compact = (top.iencand.translex.client.screen.floating.Rect) field(field(screen,"layout"),"panel");
            check(compact.width() < old.width() && compact.height() < old.height(), "BazaarFill corner resize");
            screen.onClose();
            check(runRuneCommand(mc, "look wardrobe weapon") == 1, "open explicit category");
        });
        game.waitTicks(4);
        game.runOnClient(mc -> {
            var screen = mc.gui.screen();
            var restored = (top.iencand.translex.client.screen.floating.Rect) field(field(screen,"layout"),"panel");
            int scale = (int)field(screen, "uiScale");
            var original = top.iencand.translex.client.screen.floating.WindowSize.LARGE.defaultBounds(
                    screen.width / scale, screen.height / scale);
            check(restored.width() == Math.max(240,original.width()-120)
                    && restored.height() == Math.max(200,original.height()-100), "remember wardrobe geometry independently");
            screen.mouseClicked(mouse((restored.x()+66)*scale, (restored.y()+10)*scale, false), true);
            check(field(field(screen,"layout"),"panel").equals(original),
                    "double-click restores the large preset");
            simulate = false;
        });
        game.waitTicks(3);
        game.runOnClient(mc -> check(mc.gui.screen() == null, "close wardrobe on server change"));
        System.out.println("RuneWardrobe passed: " + styles + " appearances, hand priority, controls, rotation, zoom, pause, shortcut, save, cancel and isolation");
    }

    private static net.minecraft.client.input.MouseButtonEvent mouse(double x, double y, boolean right) {
        return new net.minecraft.client.input.MouseButtonEvent(x, y, new net.minecraft.client.input.MouseButtonInfo(
                right ? InputConstants.MOUSE_BUTTON_RIGHT : InputConstants.MOUSE_BUTTON_LEFT, 0));
    }

    private static Object field(Object obj, String name) {
        try {
            Class<?> type = obj.getClass();
            java.lang.reflect.Field member;
            while (true) {
                try { member = type.getDeclaredField(name); break; }
                catch (NoSuchFieldException missing) {
                    type = type.getSuperclass();
                    if (type == null) throw missing;
                }
            }
            member.setAccessible(true);
            return member.get(obj);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(name, e);
        }
    }

    private static void queryWardrobe(Minecraft mc, String text) {
        ((net.minecraft.client.gui.components.EditBox)field(mc.gui.screen(), "search")).setValue(text);
    }

    private static void chooseLook(Minecraft mc, RunePart part, String value, boolean only) {
        var screen = mc.gui.screen();
        queryWardrobe(mc, value);
        var options = (java.util.List<?>) field(screen, "filtered");
        var card = options.stream().filter(c -> ((RunePart.Choice)field(c, "choice")).value().equals(value)).findFirst()
                .orElseThrow(() -> new AssertionError(part + " missing " + value));
        var widget = (net.minecraft.client.gui.components.Button) card;
        check(widget.visible && widget.active, "filtered card " + value);
        int scale = (int)field(screen, "uiScale");
        var event = mouse((widget.getX() + 5) * scale, (widget.getY() + 5) * scale, only);
        check(screen.mouseClicked(event, false), "click " + value);
        screen.mouseReleased(event);
    }

    public static int runRuneCommand(Minecraft mc, String args) {
        var dispatcher = new CommandDispatcher<FabricClientCommandSource>();
        dispatcher.register(RuneCommands.tree());
        try {
            return dispatcher.execute(args.isEmpty() ? "runes" : "runes " + args,
                    (FabricClientCommandSource) mc.getConnection().getSuggestionsProvider());
        } catch (Exception e) {
            throw new AssertionError(args, e);
        }
    }

    private static JsonObject runeWeb(HttpClient http, String key, String style, int expectedCode) throws Exception {
        String root = "http://127.0.0.1:" + WebServer.getPort() + "/api/config";
        String token = "?token=" + WebServer.getToken();
        var get = HttpRequest.newBuilder(URI.create(root + token)).timeout(Duration.ofSeconds(5)).build();
        var config = JsonParser.parseString(http.send(get, HttpResponse.BodyHandlers.ofString()).body()).getAsJsonObject();
        var row = config.getAsJsonObject("runeEquipment").getAsJsonObject("chest");
        check(("chest_" + ARMOR_B).equals(row.get("key").getAsString()) && row.get("name").getAsString().equals("Aurora"),
                "WebUI only sees the current item and label");
        check(!config.getAsJsonObject("itemRunes").has("chest_" + ARMOR_A), "traded items not exposed by the WebUI");
        if (key == null) return config;
        var edit = new JsonObject();
        edit.add("versions", config.get("versions"));
        var looks = new JsonObject();
        looks.addProperty(key, style);
        edit.add("itemRunes", looks);
        var request = HttpRequest.newBuilder(URI.create(root + "/save" + token))
                .timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(edit.toString())).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        check(response.statusCode() == expectedCode, "item-specific WebUI save status " + response.statusCode());
        if (expectedCode == 409) check(response.body().contains("runeItemChanged"), "report switched equipment");
        return config;
    }

    private void testSelective(ClientGameTestContext game) {
        var newBoots = "b8156a89-3e21-469e-ba28-b505c85ff923";
        var newHat = "66b728d3-2feb-4585-abc6-4ffb9c44b778";
        game.runOnClient(mc -> {
            other.setPos(mc.player.position().add(5, 0, 0));
            other.setOldPosAndRot();
            other.setItemSlot(EquipmentSlot.CHEST, item(Items.DIAMOND_CHESTPLATE, "SNOWRIDER"));
            other.setItemSlot(EquipmentSlot.HEAD, item(Items.DIAMOND_HELMET, "CROWNED"));
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, "SNOWRIDER"));
            mc.player.setItemSlot(EquipmentSlot.HEAD, tagged(Items.DIAMOND_HELMET, newHat, "CROWNED"));
            mc.player.setItemSlot(EquipmentSlot.FEET, tagged(Items.DIAMOND_BOOTS, newBoots, "HOT"));
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            check(runRuneCommand(mc, "filter others show") == 1 && runRuneCommand(mc, "filter self bound") == 1, "only replace bound items");
            check(runRuneCommand(mc, "look default helmet smitten") == 1, "slot default should not suppress a real rune");
            check(runRuneCommand(mc, "look set chest prancing_pumpkin") == 1, "override the runed chestplate only");
        });
        game.waitTicks(3);
        var plate = game.computeOnClient(mc -> {
            Vec3 pos = mc.player.position();
            check(ModConfig.runeSettings().mode() == ModConfig.OwnRuneMode.BOUND && !ModConfig.runeSettings().others(),
                    "no broad filter enabled");
            check(Boolean.TRUE.equals(localField("pumpkins", true)), "replacement is visible");
            packet(mc, SNOWFLAKE, pos.add(.1, .12, 0), true);
            packet(mc, DustParticleOptions.REDSTONE, pos.add(0, 2.1, 0), false);
            packet(mc, LAVA, pos.add(.1, .07, 0), false);
            packet(mc, SNOWFLAKE, other.position().add(.1, .12, 0), false);
            var snow = model(mc, pos.add(0, .05, 0), "snowflake_large2");
            check(!render(mc, snow), "hide only own selected item model");
            check(render(mc, model(mc, other.position(), "snowflake_large2")), "same model on another player stays visible");
            check(runRuneCommand(mc, "filter others all") == 1, "other filter independent");
            mc.player.setItemSlot(EquipmentSlot.FEET, tagged(Items.DIAMOND_BOOTS, newBoots, "REDSTONE"));
            return snow;
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            Vec3 pos = mc.player.position();
            packet(mc, SNOWFLAKE, other.position().add(.1, .12, 0), true);
            packet(mc, CRIT, other.position().add(.1, .12, 0), false);
            packet(mc, SNOWFLAKE, other.position().add(0, 3.1, 0), false);
            packet(mc, DustParticleOptions.REDSTONE, pos.add(.1, .12, 0), false); // could be the visible boots
            packet(mc, DustParticleOptions.REDSTONE, pos.add(0, 2.1, 0), false);
            check(runRuneCommand(mc, "filter others show") == 1, "restore other players");
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_B, "SNOWRIDER"));
            plate.setPos(pos.add(0, 1.7, 0));
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            check(!render(mc, plate), "a rising flake keeps the UUID of its launch item");
            check(render(mc, model(mc, mc.player.position().add(0, .03, 0), "snowflake_large2")), "unbound second item keeps its model");
            packet(mc, SNOWFLAKE, mc.player.position().add(.1, .07, 0), false);
            check(!Boolean.TRUE.equals(localField("pumpkins", true)), "no local look on the second item");
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, "SNOWRIDER"));
            check(runRuneCommand(mc, "look set chest off") == 1, "disable override on first item");
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            packet(mc, SNOWFLAKE, mc.player.position().add(.1, .07, 0), false);
            check(runRuneCommand(mc, "look unbind chest") == 1 && runRuneCommand(mc, "look default helmet off") == 1, "restore gear defaults");
            mc.player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
        });
        System.out.println("RuneSelective passed: independent UUIDs, unbound helmet and boots, similar particles, rising models, remote players");
    }

    /** Actual four-layer equipment in a disposable world, with no emitter or camera substitutions. */
    private static void testLayers(ClientGameTestContext game) {
        var keys = game.computeOnClient(mc -> {
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(65);
            mc.player.setXRot(41);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, null));
            mc.player.setItemSlot(EquipmentSlot.FEET, tagged(Items.DIAMOND_BOOTS, ARMOR_B, "RAINBOW_CARPET"));
            check(runRuneCommand(mc, "filter self bound") == 1 && runRuneCommand(mc, "look set chest snowrider") == 1
                    && runRuneCommand(mc, "look add chest lobby_ice_wings") == 1 && runRuneCommand(mc, "look add chest peafowl") == 1
                    && runRuneCommand(mc, "look set boots flowing_fall") == 1, "equip four local appearances");
            var settings = ModConfig.runeSettings();
            check("snowrider+lobby_ice_wings+peafowl".equals(settings.selected(RunePart.CHEST, "chest_" + ARMOR_A))
                    && "flowing_fall".equals(settings.selected(RunePart.BOOTS, "boots_" + ARMOR_B)), "real UUID stack");
            mc.particleEngine.clearParticles();
            return new KeyMapping[]{mc.options.keyUp, mc.options.keyRight};
        });
        game.waitTicks(4);
        int start = game.computeOnClient(mc -> mc.player.tickCount);
        var times = new java.util.ArrayList<Integer>();
        boolean seen = false;
        try {
            for (int frame = 0; frame < 96; frame++) {
                if (frame == 27) game.getInput().holdKey(keys[1]);
                if (frame == 39) {
                    game.getInput().releaseKey(keys[1]);
                    game.getInput().holdKey(keys[0]);
                }
                if (frame == 56) game.getInput().releaseKey(keys[0]);
                int elapsed = game.computeOnClient(mc -> mc.player.tickCount - start);
                if (!times.isEmpty() && elapsed <= times.getLast()) {
                    game.waitTicks(1);
                    elapsed = game.computeOnClient(mc -> mc.player.tickCount - start);
                }
                times.add(elapsed);
                if (frame >= 30 && frame <= 62 && game.computeOnClient(mc -> snowflake(mc) && localCount("flowers", true) >= 2))
                    seen = true;
                game.takeScreenshot("four-layers-" + frame);
            }
            check(seen, "snowrider and flower trail coexist on worn items");
            game.runOnClient(mc -> check(snowflake(mc) && localCount("flowers", true) == 0, "stop and regrow"));
            Files.writeString(FabricLoader.getInstance().getGameDir().resolve("layer-times.json"), times.toString());
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        } finally {
            for (var key : keys) game.getInput().releaseKey(key);
        }
        System.out.println("RuneLayers passed: 96 frames, real equipment, snow, wings, feathers, flowers and rest");
    }

    private static void showBootStyles(ClientGameTestContext game) {
        var forward = game.computeOnClient(mc -> {
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(58);
            mc.options.fovEffectScale().set(0.0);
            mc.player.setXRot(51);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            mc.player.setItemSlot(EquipmentSlot.FEET, tagged(Items.DIAMOND_BOOTS, ARMOR_B, "RAINBOW_CARPET"));
            check(runRuneCommand(mc, "filter self bound") == 1, "enable binding");
            return mc.options.keyUp;
        });
        game.getInput().holdKey(forward);
        try {
            int cases = 0;
            for (String look : RunePart.BOOTS.values) {
                if ("off".equals(look)) continue;
                game.runOnClient(mc -> {
                    check(runRuneCommand(mc, "look set boots " + look) == 1, "bind " + look);
                    mc.particleEngine.clearParticles();
                });
                game.waitTicks(9);
                int previous = -1;
                var times = new java.util.ArrayList<Integer>();
                for (int frame = 0; frame < 20; frame++) {
                    int tick = game.computeOnClient(mc -> mc.player.tickCount);
                    if (tick <= previous) {
                        game.waitTicks(1);
                        tick = game.computeOnClient(mc -> mc.player.tickCount);
                    }
                    previous = tick;
                    times.add(tick);
                    game.takeScreenshot("style-" + look + "-" + frame);
                }
                Files.writeString(FabricLoader.getInstance().getGameDir().resolve(look + "-times.json"), times.toString());
                cases++;
            }
            check(cases == 16, "every local boot appearance");
            System.out.println("RuneBootGallery passed: 16 worn styles, 320 frames");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        } finally {
            game.getInput().releaseKey(forward);
        }
    }

    private static void sendStripe(Minecraft mc, Vec3 foot, int phase) {
        long before = SkyBlockRunes.hiddenPackets();
        int[] rgb = {0xff0000, 0xff7f00, 0xffff00, 0x00ff00, 0x0000ff, 0x4b0082, 0x8a2be2};
        for (int j = 0; j < 12; j++) {
            boolean edge = j == 0 || j == 11;
            int k = (phase + j) / 2 % 7;
            ParticleOptions type = edge ? END_ROD : new net.minecraft.core.particles.DustColorTransitionOptions(
                    rgb[k], rgb[(k + 1) % rgb.length], 1);
            var packet = new ClientboundLevelParticlesPacket(type, false, true,
                    foot.x + Math.min(10, j) * .1 - .5, foot.y + .2, foot.z, 0, 0, 0, 1, edge ? 0 : 1);
            mc.getConnection().handleParticleEvent(packet);
            check(SkyBlockRunes.hiddenPackets() == before + j + 1, "leaked stripe column " + j);
        }
    }

    private static void testTeleport(ClientGameTestContext game, Runnable teleport) {
        boolean gap = "teleportGap".equals(System.getProperty("translex.lab.gallery"));
        var forward = game.computeOnClient(mc -> {
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(64);
            mc.options.fovEffectScale().set(0.0);
            mc.player.setXRot(48);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            mc.player.setItemSlot(EquipmentSlot.FEET, tagged(Items.DIAMOND_BOOTS, ARMOR_B, "RAINBOW_CARPET"));
            check(runRuneCommand(mc, "filter self bound") == 1 && runRuneCommand(mc, "look set boots flowing_fall") == 1,
                    "teleport with original bound to local flowers");
            mc.particleEngine.clearParticles();
            return mc.options.keyUp;
        });
        game.waitTicks(4);
        var track = new java.util.ArrayList<Vec3>();
        var times = new java.util.ArrayList<Integer>();
        int start = game.computeOnClient(mc -> mc.player.tickCount);
        int jumps = 0, rows = 0, moving = 0, blank = 0;
        try {
            for (int frame = 0; frame < 86; ++frame) {
                if (frame == 2) game.getInput().holdKey(forward);
                if (frame == 23 || frame == 48 || frame == 59) teleport.run();
                if (frame == 78) game.getInput().releaseKey(forward);
                int time = game.computeOnClient(mc -> mc.player.tickCount - start);
                if (!times.isEmpty() && time <= times.getLast()) {
                    game.waitTicks(1);
                    time = game.computeOnClient(mc -> mc.player.tickCount - start);
                }
                if (frame >= 8 && frame % 2 == 0) game.runOnClient(mc ->
                        mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36,
                                new ItemStack(Items.DIAMOND_BOOTS))));
                record Sample(Vec3 feet, boolean grounded, int near) {}
                var sample = game.computeOnClient(mc -> new Sample(mc.player.position(), mc.player.onGround(),
                        top.iencand.translex.client.rune.RuneFootLab.near(mc)));
                var at = sample.feet();
                double speed = track.isEmpty() ? 0 : track.getLast().distanceTo(at);
                if (speed > 6 || sample.near() == 0 && speed > .1)
                    System.out.println("Teleport sample frame=" + frame + " step=" + speed
                            + " grounded=" + sample.grounded() + " near=" + sample.near());
                if (speed > 6) jumps++;
                else if (jumps > 0 && speed > .1 && frame < 78) {
                    moving++;
                    if (sample.near() == 0) blank++;
                }
                times.add(time);
                track.add(at);
                if (frame >= 6 && (!gap || frame < 12 || frame >= 44)
                        && track.get(frame-5).distanceToSqr(track.get(frame-6)) > .0001) {
                    var foot = track.get(frame-5);
                    int phase = time % 14;
                    game.runOnClient(mc -> sendStripe(mc, foot, phase));
                    rows++;
                }
                game.takeScreenshot("teleport-" + frame);
            }
            Files.writeString(FabricLoader.getInstance().getGameDir().resolve("teleport-times.json"), times.toString());
            System.out.println("RuneTeleport server jumps=" + jumps + " delayedRows=" + rows + " postJumpRunning="
                    + moving + " blank=" + blank + " gapFrames=" + (gap ? 32 : 0));
            check(jumps == 3 && rows > (gap ? 32 : 64) && moving > 40 && blank == 0, "teleport without releasing forward");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        } finally {
            game.getInput().releaseKey(forward);
        }
    }

    private static void testImpact(ClientGameTestContext game) {
        var blade = tagged(Items.IRON_SWORD, SWORD_A, null);
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, blade.copy());
            check(runRuneCommand(mc, "filter self bound") == 1 && runRuneCommand(mc, "look set weapon explosifall") == 1
                    && runRuneCommand(mc, "look add weapon meow_music") == 1, "bind both Hyperion layers");
            check(runRuneCommand(mc, "") == 1, "bare runes command");
        });
        game.waitFor(mc -> mc.gui.screen() != null && mc.gui.screen().getClass().getSimpleName().equals("RuneWardrobe"), 60);
        game.waitTicks(9);
        game.takeScreenshot("weapon-wardrobe");
        game.runOnClient(mc -> {
            check(field(mc.gui.screen(), "part") == RunePart.WEAPON, "opens on current Hyperion");
            mc.gui.setScreen(null);
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            ImpactChecks.check(mc, blade, tagged(Items.IRON_SWORD, SWORD_B, null));
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(52);
            mc.player.setXRot(19);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            mc.particleEngine.clearParticles();
        });
        game.waitTicks(8);
        var mobs = game.computeOnClient(mc -> {
            var result = new java.util.ArrayList<Zombie>();
            for (int i = -1; i <= 1; i++) {
                var mob = new Zombie(mc.level);
                mob.setId(nextId++);
                mob.setPos(mc.player.position().add(2.1 * i, 0, i == 0 ? 4.7 : 3.1));
                mob.setYRot(180);
                mob.setYHeadRot(180);
                mob.setOldPosAndRot();
                mob.setNoGravity(true);
                mc.level.addEntity(mob);
                result.add(mob);
            }
            return result;
        });
        var meows = new java.util.concurrent.atomic.AtomicInteger();
        net.minecraft.client.sounds.SoundEventListener listener = (sound, events, range) -> {
            if (sound.getIdentifier().equals(SoundEvents.CAT_AMBIENT_BABY.value().location())) meows.incrementAndGet();
        };
        game.runOnClient(mc -> mc.getSoundManager().addListener(listener));
        var times = new java.util.ArrayList<Integer>();
        int start = game.computeOnClient(mc -> mc.player.tickCount);
        int peak = 0;
        for (int frame = 0; frame < 37; ++frame) {
            int elapsed = game.computeOnClient(mc -> mc.player.tickCount - start);
            if (!times.isEmpty() && elapsed <= times.getLast()) {
                game.waitTicks(1);
                elapsed = game.computeOnClient(mc -> mc.player.tickCount - start);
            }
            if (frame == 8) game.runOnClient(mc -> {
                mc.player.setItemSlot(EquipmentSlot.MAINHAND, blade.copy());
                mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND);
                var conn = mc.getConnection();
                conn.setActionBarText(new net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket(
                        Component.literal("-150 Mana (Wither Impact)")));
                for (var mob : mobs) {
                    conn.handleHurtAnimation(new net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket(mob));
                    conn.handleEntityEvent(new ClientboundEntityEventPacket(mob, EntityEvent.DEATH));
                }
            });
            peak = Math.max(peak, game.computeOnClient(mc -> localCount("bursts", true)));
            times.add(elapsed);
            game.takeScreenshot("impact-" + frame);
        }
        game.runOnClient(mc -> mc.getSoundManager().removeListener(listener));
        check(peak == 3, "real client use and three independent petal bursts, peak=" + peak);
        check(meows.get() == 3, "sound manager received three cat cues, got " + meows.get());
        try {
            Files.writeString(FabricLoader.getInstance().getGameDir().resolve("impact-times.json"), times.toString());
        } catch (java.io.IOException e) { throw new AssertionError(e); }
        System.out.println("RuneImpact demo passed: bare wardrobe, actual item use, petal peak=" + peak + ", meows=" + meows.get());
    }

    private static void testWalkFlowers(ClientGameTestContext game) {
        var keys = game.computeOnClient(mc -> {
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(62);
            mc.options.fovEffectScale().set(0.0);
            mc.player.setXRot(42);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            mc.player.setItemSlot(EquipmentSlot.FEET, tagged(Items.DIAMOND_BOOTS, ARMOR_B, "RAINBOW_CARPET"));
            check(runRuneCommand(mc, "filter self bound") == 1 && runRuneCommand(mc, "look set boots flowing_fall") == 1,
                    "walk with a bound original");
            mc.particleEngine.clearParticles();
            return new KeyMapping[]{mc.options.keyUp, mc.options.keyShift, mc.options.keyJump};
        });
        game.waitTicks(5);
        var track = new java.util.ArrayList<Vec3>();
        var times = new java.util.ArrayList<Integer>();
        int start = game.computeOnClient(mc -> mc.player.tickCount);
        int slow = 0, empty = 0, airborne = 0, stripes = 0;
        double height = 0;
        try {
            for (int frame = 0; frame < 124; frame++) {
                if (frame == 4) {
                    game.getInput().holdKey(keys[1]);
                    game.getInput().holdKey(keys[0]);
                }
                if (frame == 50) game.getInput().releaseKey(keys[1]);
                if (frame == 80) game.getInput().holdKey(keys[2]);
                if (frame == 82) game.getInput().releaseKey(keys[2]);
                if (frame == 101) game.getInput().releaseKey(keys[0]);
                int elapsed = game.computeOnClient(mc -> mc.player.tickCount - start);
                if (!times.isEmpty() && elapsed <= times.getLast()) {
                    game.waitTicks(1);
                    elapsed = game.computeOnClient(mc -> mc.player.tickCount - start);
                }
                Vec3 pos = game.computeOnClient(mc -> mc.player.position());
                if (frame > 6 && frame < 49) {
                    double speed = pos.distanceTo(track.getLast()) / (elapsed - times.getLast());
                    if (speed > .01 && speed < .12) {
                        slow++;
                        if (game.computeOnClient(top.iencand.translex.client.rune.RuneFootLab::near) == 0) empty++;
                    }
                }
                times.add(elapsed);
                track.add(pos);
                if (!game.computeOnClient(mc -> mc.player.onGround())) airborne++;
                height = Math.max(height, pos.y - track.getFirst().y);
                if (frame >= 10 && frame % 2 == 0) {
                    int f = frame;
                    game.runOnClient(mc -> mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(
                            36, f < 100 ? new ItemStack(Items.DIAMOND_BOOTS) : tagged(Items.DIAMOND_BOOTS, ARMOR_B, "RAINBOW_CARPET"))));
                }
                if (frame >= 6 && track.get(frame-5).distanceToSqr(track.get(frame-6)) > .0001) {
                    Vec3 previous = track.get(frame-5);
                    int phase = elapsed % 14;
                    game.runOnClient(mc -> sendStripe(mc, previous, phase));
                    stripes++;
                }
                game.takeScreenshot("walk-" + frame);
            }
            Files.writeString(FabricLoader.getInstance().getGameDir().resolve("walk-times.json"), times.toString());
            System.out.println("RuneWalk slow=" + slow + " empty=" + empty + " maxRise=" + height
                    + " airFrames=" + airborne + " delayedRows=" + stripes);
            check(slow >= 30 && empty == 0 && height > 2.5 && airborne >= 4 && stripes > 70, "slow walk, steps and jump");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        } finally {
            for (var key : keys) game.getInput().releaseKey(key);
        }
    }

    /** Full client movement and late stripes, within the single-player lab only. */
    private static void testRapidFlowers(ClientGameTestContext game) {
        var boots = game.computeOnClient(mc -> {
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(66);
            mc.options.fovEffectScale().set(0.0);
            mc.player.setXRot(49);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            var pair = tagged(Items.DIAMOND_BOOTS, ARMOR_B, "RAINBOW_CARPET");
            mc.player.setItemSlot(EquipmentSlot.FEET, pair);
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            check(runRuneCommand(mc, "filter self bound") == 1 && runRuneCommand(mc, "look set boots flowing_fall") == 1,
                    "activate per-item replacement");
            mc.particleEngine.clearParticles();
            return pair.copy();
        });
        game.waitTicks(4);
        var keys = game.computeOnClient(mc -> new KeyMapping[]{mc.options.keyUp, mc.options.keyRight, mc.options.keySprint});
        var track = new java.util.ArrayList<Vec3>();
        var times = new java.util.ArrayList<Integer>();
        int start = game.computeOnClient(mc -> mc.player.tickCount);
        int peak = 0, total = 0;
        double fastest = 0;
        try {
            game.runOnClient(mc -> check(runRuneCommand(mc, "record self") == 1, "capture visual diagnostics"));
            for (int frame = 0; frame < 86; frame++) {
                if (frame == 3 || frame == 38) game.getInput().holdKey(keys[0]);
                if (frame == 4 || frame == 39) game.getInput().holdKey(keys[2]);
                if (frame == 14 || frame == 52) {
                    game.getInput().releaseKey(keys[0]);
                    game.getInput().releaseKey(keys[2]);
                }
                if (frame == 19) game.getInput().holdKey(keys[1]);
                if (frame == 29) game.getInput().releaseKey(keys[1]);
                int elapsed = game.computeOnClient(mc -> mc.player.tickCount - start);
                if (!times.isEmpty() && elapsed <= times.getLast()) {
                    game.waitTicks(1);
                    elapsed = game.computeOnClient(mc -> mc.player.tickCount - start);
                }
                var at = game.computeOnClient(mc -> mc.player.position());
                if (!track.isEmpty()) fastest = Math.max(fastest, at.distanceTo(track.getLast()) / (elapsed - times.getLast()));
                track.add(at);
                times.add(elapsed);
                if (frame == 10 || frame == 42) game.runOnClient(mc ->
                        mc.getConnection().handleSetEquipment(new ClientboundSetEquipmentPacket(mc.player.getId(),
                                java.util.List.of(com.mojang.datafixers.util.Pair.of(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS))))));
                // Keep changing the inventory itself throughout the first sprint, stop and strafe.
                if (frame >= 12 && frame < 36 && frame % 2 == 0) game.runOnClient(mc ->
                        mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36,
                                new ItemStack(Items.DIAMOND_BOOTS))));
                if (frame == 36 || frame == 47) game.runOnClient(mc ->
                        mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36, boots.copy())));
                if (frame >= 60 && frame <= 80) {
                    float angle = (frame - 60) * 4.5f;
                    game.runOnClient(mc -> {
                        mc.player.setYRot(angle);
                        mc.player.setYHeadRot(angle);
                        mc.player.setXRot(49 - angle * .15f);
                    });
                }
                if (frame >= 6 && track.get(frame - 5).distanceToSqr(track.get(frame - 6)) > .0004) {
                    Vec3 foot = track.get(frame - 5);
                    int phase = elapsed % 14;
                    game.runOnClient(mc -> sendStripe(mc, foot, phase));
                    total++;
                }
                peak = Math.max(peak, game.computeOnClient(mc -> localCount("flowers", true)));
                game.takeScreenshot("rapid-" + frame);
            }
            game.runOnClient(mc -> check(runRuneCommand(mc, "record stop") == 1, "save boot diagnostics"));
            var file = FabricLoader.getInstance().getConfigDir().resolve("translex/rune-recordings");
            game.waitFor(mc -> {
                if (!Files.isDirectory(file)) return false;
                try (var files = Files.list(file)) { return files.anyMatch(f -> f.toString().endsWith(".json")); }
                catch (java.io.IOException e) { return false; }
            }, 200);
            game.waitTicks(2);
            try (var files = Files.list(file)) {
                String json = Files.readString(files.filter(f -> f.toString().endsWith(".json")).findFirst().orElseThrow());
                var clip = JsonParser.parseString(json).getAsJsonObject();
                var samples = clip.getAsJsonArray("boots");
                check(samples.size() == clip.get("ticks").getAsInt() && !json.contains(ARMOR_B), "anonymous per-tick trace");
                boolean masked = false;
                for (var sample : samples) {
                    var b = sample.getAsJsonObject();
                    masked |= b.get("displayBridge").getAsBoolean();
                    check(b.get("hiding").getAsBoolean() && b.get("flowingFall").getAsBoolean(), "lost the replacement");
                }
                check(masked, "exercised visual-only display changes");
                check(clip.getAsJsonArray("particles").size() == total * 12, "recorded every delayed stripe");
                int intermittent = 0;
                for (var p : clip.getAsJsonArray("particles")) {
                    check(p.getAsJsonObject().get("hidden").getAsBoolean(), "a real packet reached the world");
                    var decision = p.getAsJsonObject().getAsJsonObject("boots");
                    check(decision.get("carpet").getAsBoolean() && decision.get("hiding").getAsBoolean(),
                            "missing per-packet decision state");
                    if (decision.get("source").getAsString().equals("INVENTORY")
                            && !decision.get("rawIdentified").getAsBoolean() && decision.get("displayBridge").getAsBoolean())
                        intermittent++;
                }
                check(intermittent >= 120, "inventory refreshes must span at least ten actual stripes");
                var lastDecision = clip.getAsJsonArray("particles").get(total * 12 - 1).getAsJsonObject().getAsJsonObject("boots");
                check(lastDecision.get("completeRows").getAsInt() == total, "white ends and phase on every rapid stripe");
                System.out.println("RuneRapid masked inventory packets=" + intermittent);
            }
            Files.writeString(FabricLoader.getInstance().getGameDir().resolve("rapid-times.json"), times.toString());
            System.out.println("RuneRapid speed=" + fastest + ", peakFlowers=" + peak + ", stripes=" + total);
            check(fastest >= .70 && peak >= 25 && peak <= 40 && total >= 24, "fast client and visible trail");
            System.out.println("RuneRapid passed: movement, stop/restart, sideways strafe, real packet handler, boot trace");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        } finally {
            for (var key : keys) game.getInput().releaseKey(key);
        }
    }

    /** Two real render passes with the same camera, path and packets, reversing only the user's policy. */
    private static void testWhiteEndpoints(ClientGameTestContext game) {
        game.runOnClient(mc -> {
            mc.player.setXRot(43);
            mc.player.setYRot(72);
            mc.player.setYHeadRot(72);
            mc.options.fov().set(69);
        });
        game.waitTicks(6);
        for (boolean hide : new boolean[]{false, true}) {
            game.runOnClient(mc -> check(runRuneCommand(mc, hide ? "filter self bound" : "filter self show") == 1, "toggle originals"));
            game.waitTicks(3);
            game.runOnClient(mc -> {
                var here = mc.player.position();
                try {
                    var current = SkyBlockRunes.class.getDeclaredField("session");
                    current.setAccessible(true);
                    var session = current.get(null);
                    var refresh = session.getClass().getDeclaredMethod("refresh", ModConfig.RuneSettings.class,
                            net.minecraft.world.entity.player.Player.class);
                    refresh.setAccessible(true);
                    var feet = new Vec3[13];
                    mc.particleEngine.clearParticles();
                    for (int i = 0; i < feet.length; i++) {
                        feet[i] = here.add(0, 0, (i - 12) * .22);
                        mc.player.setPos(feet[i]);
                        mc.player.setYRot(0);
                        mc.player.setOldPosAndRot();
                        refresh.invoke(session, ModConfig.runeSettings(), mc.player);
                    }
                    // A late, metadata-free inventory write immediately before the white edge.
                    mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36,
                            new ItemStack(Items.DIAMOND_BOOTS)));
                    int[] rgb = {0xff0000, 0xff7f00, 0xffff00, 0x00ff00, 0x0000ff, 0x4b0082, 0x8a2be2};
                    int ends = 0, fills = 0;
                    for (int i = 0; i < feet.length; i++) for (int j = 0; j < 12; j++) {
                        boolean edge = j == 0 || j == 11;
                        int k = (i + j) / 2 % rgb.length;
                        ParticleOptions type = edge ? END_ROD : new net.minecraft.core.particles.DustColorTransitionOptions(
                                rgb[k], rgb[(k + 1) % rgb.length], 1);
                        var packet = new ClientboundLevelParticlesPacket(type, false, true,
                                feet[i].x + Math.min(10, j) * .1 - .5, feet[i].y + .2, feet[i].z, 0, 0, 0, 1, edge ? 0 : 1);
                        long before = SkyBlockRunes.hiddenPackets();
                        mc.getConnection().handleParticleEvent(packet);
                        boolean hidden = SkyBlockRunes.hiddenPackets() != before;
                        check(hidden == hide, edge ? "white end leaked" : "gradient leaked");
                        if (hidden && edge) ends++;
                        if (hidden && !edge) fills++;
                    }
                    System.out.println("RuneEdges hide=" + hide + " blockedWhite=" + ends + "/26 gradients=" + fills + "/130");
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                } finally {
                    mc.player.setPos(here);
                    mc.player.setYRot(72);
                    mc.player.setYHeadRot(72);
                    mc.player.setOldPosAndRot();
                    mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36,
                            tagged(Items.DIAMOND_BOOTS, ARMOR_B, "RAINBOW_CARPET")));
                }
            });
            game.waitTicks(2);
            game.takeScreenshot(hide ? "edges-replaced" : "edges-original");
        }
    }

    private static void testBoots(ClientGameTestContext game) {
        game.runOnClient(top.iencand.translex.client.rune.RuneLocalWorkload::checkCulling);
        String id = "1beff191-b580-4a10-b1c6-00dd33779461";
        var key = game.computeOnClient(mc -> {
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(56);
            mc.player.setXRot(33);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            mc.player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.FEET, tagged(Items.DIAMOND_BOOTS, id, "RAINBOW_CARPET"));
            check(runRuneCommand(mc, "filter self bound") == 1 && runRuneCommand(mc, "look set boots flowing_fall") == 1,
                    "set up the exact replacement type");
            return mc.options.keyUp;
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            check(ModConfig.runeSettings().hidesOwn("boots_" + id), "only the bound boots are hidden");
            var target = RuneBindings.current().get("boots");
            check("RAINBOW_CARPET".equals(target.runeId()), "original ID in the item editor");
            var status = RuneBindings.originalEffect(target, RunePart.BOOTS, ModConfig.OwnRuneMode.BOUND,
                    "flowing_fall", "flowing_fall", true).getString();
            check(status.contains("彩虹地毯") && status.contains("落花"), "both original and replacement named");
            var base = mc.player.position();
            var plate = model(mc, base.add(0, .04, 0), "snowflake_large3");
            check(render(mc, plate), "an unbound, unrelated snow display stays visible");
            var gradient = new net.minecraft.core.particles.DustColorTransitionOptions(0xff0000, 0xff7f00, 1);
            var signature = new ClientboundLevelParticlesPacket(gradient, false, true,
                    base.x + .3, base.y + .2, base.z, 0, 0, 0, 1, 1);
            check(SkyBlockRunes.hideParticle(mc.level, signature), "precise carpet survives a visible snowflake in the same space");
            testBootTransitions(mc, signature);
            top.iencand.translex.client.rune.TeleportRuneLab.check(mc);
            packet(mc, SNOWFLAKE, base.add(.2, .2, 0), false);
            packet(mc, CLOUD, base.add(.3, .2, 0), false);
            for (String arg : java.util.List.of("runeTraceA", "runeTraceB", "runeTraceC")) {
                String path = System.getProperty("translex.lab." + arg);
                if (path != null) {
                    replayCarpetPackets(mc, Path.of(path), Trace.STABLE);
                    replayCarpetPackets(mc, Path.of(path), Trace.DISPLAY);
                }
            }
            String gaps = System.getProperty("translex.lab.runeTraceD");
            if ("continuity".equals(System.getProperty("translex.lab.gallery")))
                check(gaps != null, "continuity requires -PruneTraceD");
            if (gaps != null) {
                replayCarpetPackets(mc, Path.of(gaps), Trace.INVENTORY);
                replayCarpetPackets(mc, Path.of(gaps), Trace.SLOT);
                replayCarpetPackets(mc, Path.of(gaps), Trace.CONTENTS);
            }
            var worn = mc.player.getItemBySlot(EquipmentSlot.FEET).copy();
            var spare = tagged(Items.DIAMOND_BOOTS, "fe23300b-e6b5-4e26-8127-cb8733ace20f", "RAINBOW_CARPET");
            mc.getConnection().handleContainerSetSlot(new ClientboundContainerSetSlotPacket(0, 1, 8, spare));
            check(!SkyBlockRunes.hideParticle(mc.level, signature), "same-name UUID switch takes effect before next tick");
            mc.getConnection().handleContainerSetSlot(new ClientboundContainerSetSlotPacket(0, 2, 8, ItemStack.EMPTY));
            check(!SkyBlockRunes.hideParticle(mc.level, signature), "real unequip clears visual bridge");
            mc.getConnection().handleContainerSetSlot(new ClientboundContainerSetSlotPacket(0, 3, 8, worn));
            mc.particleEngine.clearParticles();
        });
        game.waitTicks(3);
        try {
            game.getInput().holdKey(key);
            game.waitTicks(13);
            game.runOnClient(mc -> check(localCount("flowers", true) >= 11, "walking produces a dense 3D trail"));
            game.takeScreenshot("flowing-fall-world");
        } finally {
            game.getInput().releaseKey(key);
        }
        game.waitTicks(4);
        game.takeScreenshot("flowing-fall-rest");
        game.runOnClient(mc -> check(runRuneCommand(mc, "look wardrobe boots") == 1, "open real boots in wardrobe"));
        game.waitFor(mc -> mc.gui.screen() != null && mc.gui.screen().getClass().getSimpleName().equals("RuneWardrobe"), 60);
        // The screen intentionally previews other cards after 9 hover ticks. Keep only
        // the worn selection in the list, independent of the user's desktop cursor.
        game.runOnClient(mc -> queryWardrobe(mc, "flowing_fall"));
        game.waitTicks(12);
        game.takeScreenshot("flowing-fall-wardrobe");
        game.runOnClient(mc -> {
            var scene = field(mc.gui.screen(), "scene");
            check("flowing_fall".equals(field(scene, "look")), "the same local replacement in both render paths");
            mc.gui.setScreen(null);
            mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36,
                    new ItemStack(Items.DIAMOND_BOOTS)));
            simulate = false;
        });
        game.waitTicks(6);
        game.runOnClient(mc -> {
            check(!SkyBlockRunes.active() && RuneBindings.snapshot().isEmpty(), "context exit clears live boots");
            simulate = true;
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            var here = mc.player.position().add(.5, .2, 0);
            var p = new ClientboundLevelParticlesPacket(END_ROD, false, true, here.x, here.y, here.z, 0, 0, 0, 1, 0);
            check(!SkyBlockRunes.hideParticle(mc.level, p) && localCount("flowers", true) == 0,
                    "anonymous boots cannot reuse a previous world's proof");
            mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36,
                    tagged(Items.DIAMOND_BOOTS, id, "RAINBOW_CARPET")));
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            var here = mc.player.position().add(.5, .2, 0);
            var p = new ClientboundLevelParticlesPacket(END_ROD, false, true, here.x, here.y, here.z, 0, 0, 0, 1, 0);
            check(SkyBlockRunes.hideParticle(mc.level, p), "returning UUID restores saved replacement");
            check(runRuneCommand(mc, "look set boots off") == 1, "stop replacing");
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            check(!ModConfig.runeSettings().hidesOwn("boots_" + id) && localCount("flowers", true) == 0,
                    "disabling the binding restores the original and removes the trail");
            var here = mc.player.position().add(.5, .2, 0);
            var p = new ClientboundLevelParticlesPacket(END_ROD, false, true, here.x, here.y, here.z, 0, 0, 0, 1, 0);
            check(!SkyBlockRunes.hideParticle(mc.level, p), "visible original passes the same signature");
            check(runRuneCommand(mc, "look unbind boots") == 1, "remove test binding");
            mc.player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
        });
        System.out.println("RuneBoots passed: bound original, world flower trail, wardrobe, disabled original restored");
    }

    private static void testBootTransitions(Minecraft mc, ClientboundLevelParticlesPacket stripe) {
        var boots = mc.player.getItemBySlot(EquipmentSlot.FEET).copy();
        java.util.function.Consumer<ItemStack> equip = stack -> mc.getConnection()
                .handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36, stack.copy()));
        try {
            var current = SkyBlockRunes.class.getDeclaredField("session");
            current.setAccessible(true);
            var session = current.get(null);
            var refresh = session.getClass().getDeclaredMethod("refresh", ModConfig.RuneSettings.class,
                    net.minecraft.world.entity.player.Player.class);
            refresh.setAccessible(true);
            var state = field(field(session, "localArmor"), "boots");
            var anonymous = boots.copy();
            anonymous.remove(DataComponents.CUSTOM_DATA);
            equip.accept(anonymous);
            check(SkyBlockRunes.hideParticle(mc.level, stripe), "nonempty update during a stripe");
            check(!RuneBindings.current().get("boots").bindable(), "no UUID inferred for editing");
            var at = mc.player.position();
            var wrongAxis = new ClientboundLevelParticlesPacket(END_ROD, false, true,
                    at.x, at.y + .2, at.z + .5, 0, 0, 0, 1, 0);
            check(!SkyBlockRunes.hideParticle(mc.level, wrongAxis), "ordinary white sparkle on another axis");
            var spare = tagged(Items.DIAMOND_BOOTS, ARMOR_A, "RAINBOW_CARPET");
            equip.accept(spare);
            check(!SkyBlockRunes.hideParticle(mc.level, stripe), "same name and different UUID during gap");
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            check(!SkyBlockRunes.hideParticle(mc.level, stripe) && localCount("flowers", true) == 0,
                    "unbound spare remains visible");
            var invalid = boots.copy();
            var data = invalid.get(DataComponents.CUSTOM_DATA).copyTag();
            var legacy = new CompoundTag();
            legacy.putString("uuid", ARMOR_A);
            data.put("ExtraAttributes", legacy);
            invalid.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
            for (var replacement : java.util.List.of(ItemStack.EMPTY, invalid, item(Items.DIAMOND_BOOTS, "HOT"))) {
                equip.accept(boots);
                refresh.invoke(session, ModConfig.runeSettings(), mc.player);
                equip.accept(anonymous);
                equip.accept(replacement);
                check(!SkyBlockRunes.hideParticle(mc.level, stripe) && field(state, "key").equals(""),
                        "unequip, incompatible rune or conflicting UUID must invalidate immediately");
            }
            equip.accept(boots);
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            mc.player.setItemSlot(EquipmentSlot.FEET, anonymous.copy());
            check(!SkyBlockRunes.hideParticle(mc.level, stripe), "look set anonymous swap must not inherit");
            equip.accept(boots);
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            var old = mc.player.getInventory().getItem(12);
            mc.player.getInventory().setItem(12, boots.copy());
            equip.accept(anonymous);
            check(!SkyBlockRunes.hideParticle(mc.level, stripe), "old UUID moved into bag");
            mc.player.getInventory().setItem(12, old);
            equip.accept(boots);
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            var edge = new ClientboundLevelParticlesPacket(END_ROD, false, true,
                    at.x + .5, at.y + .2, at.z, 0, 0, 0, 1, 0);
            for (int i = 0; i < 20; i++) {
                equip.accept(anonymous);
                refresh.invoke(session, ModConfig.runeSettings(), mc.player);
                SkyBlockRunes.hideParticle(mc.level, edge);
            }
            check(!SkyBlockRunes.hideParticle(mc.level, stripe), "static sparks cannot restart a silent trail");
            // No fresh UUID during an extended stop, very slow sideways steps, then sparse stripes.
            for (int i = 0; i < 32; i++) refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            int completeBefore = (int)field(state, "completeRows");
            int[] colors = {0xff0000, 0xff7f00, 0xffff00, 0x00ff00, 0x0000ff, 0x4b0082, 0x8a2be2};
            int delayed = 0;
            for (int i = 0; i < 75; i++) {
                if ((i & 1) == 0) equip.accept(anonymous);
                mc.player.setPos(at.add(0, 0, (i + 1) * .025));
                refresh.invoke(session, ModConfig.runeSettings(), mc.player);
                if (i % 24 != 6) continue;
                for (int j = 0; j < 12; j++) {
                    boolean white = j == 0 || j == 11;
                    int k = ((j + i) / 2) % 7;
                    var packet = new ClientboundLevelParticlesPacket(white ? END_ROD :
                            new net.minecraft.core.particles.DustColorTransitionOptions(colors[k], colors[(k + 1) % 7], 1), false, true,
                            at.x + Math.min(j, 10) * .1 - .5, at.y + .2, at.z + (i - 4) * .025,
                            0, 0, 0, 1, white ? 0 : 1);
                    check(SkyBlockRunes.hideParticle(mc.level, packet), "slow restart or delayed endpoint " + i + "/" + j);
                    delayed++;
                }
            }
            check(delayed == 36 && localCount("flowers", true) > 0, "sparse trail retains flowers");
            check((int)field(state, "completeRows") == completeBefore + 3, "all three slow rows verified");
            // A confirmed UUID survives even when not one complete row arrives for more
            // than the former 1,200 tick hard limit. Run in a small area to keep the ground loaded.
            int connected = 0, flowers = 0;
            for (int i = 0; i < 1250; i++) {
                equip.accept(anonymous);
                mc.player.setPos(mc.player.position().add(0, 0, i % 40 < 20 ? .2 : -.2));
                refresh.invoke(session, ModConfig.runeSettings(), mc.player);
                if (!field(state, "key").equals("")) connected++;
                if (localCount("flowers", true) > 0) flowers++;
                var fake = mc.player.position().add(.3, .2, 0);
                if (i < 105) SkyBlockRunes.hideParticle(mc.level, new ClientboundLevelParticlesPacket(stripe.particle(),
                        false, true, fake.x, fake.y, fake.z, 0, 0, 0, 1, 1));
            }
            System.out.println("RuneRetention walking=1250 identified=" + connected + " flowers=" + flowers
                    + " completeRows=" + ((int)field(state, "completeRows") - completeBefore - 3));
            check(connected == 1250 && flowers == 1250 && (int)field(state, "completeRows") == completeBefore + 3,
                    "particle silence or unrelated gradients changed the binding");
            System.out.println("RuneSlow passed: 52 idle ticks, .025 blocks/tick, 24 ticks apart, " + delayed + "/36");
            mc.player.setPos(at);
            mc.player.setOldPosAndRot();
            equip.accept(boots);
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            check(SkyBlockRunes.hideParticle(mc.level, stripe), "confirmed UUID restores original selection");
            mc.player.setPos(at.add(0, 0, .32));
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            check(localCount("flowers", true) > 0, "flowers before same-tick swap");
            equip.accept(spare);
            equip.accept(boots);
            mc.player.setPos(at);
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            check(localCount("flowers", true) == 0 && (int)field(state, "size") == 1, "A-B-A clears both paths");
            mc.player.setPos(at.add(0, 0, .32));
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            check(localCount("flowers", true) > 0, "fresh flowers after re-equip");
            mc.player.setPos(at);
            SkyBlockRunes.positionCorrection(mc.level);
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            check(localCount("flowers", true) > 0 && (int)field(state, "size") == 1,
                    "short correction resets spacing but preserves flowers already on the ground");
            var other = new RemotePlayer(mc.level, new GameProfile(new UUID(5, 2), "OtherBoots"));
            other.setId(nextId++);
            other.setPos(at);
            other.setItemSlot(EquipmentSlot.FEET, item(Items.DIAMOND_BOOTS, "RAINBOW_CARPET"));
            mc.level.addEntity(other);
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            check(!SkyBlockRunes.hideParticle(mc.level, stripe), "coincident unselected remote carpet stays visible");
            other.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.LEATHER_BOOTS));
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            check(!SkyBlockRunes.hideParticle(mc.level, stripe), "anonymous competitor at the same center vetoes ownership");
            other.setItemSlot(EquipmentSlot.FEET, item(Items.DIAMOND_BOOTS, "RAINBOW_CARPET"));
            var remoteOnly = new ModConfig.RuneSettings(false, true, java.util.Map.of(), java.util.Map.of(),
                    false, true, java.util.Set.of("RAINBOW_CARPET"));
            mc.player.setItemSlot(EquipmentSlot.FEET, item(Items.DIAMOND_BOOTS, "SPARKLING"));
            refresh.invoke(session, remoteOnly, mc.player);
            check(!SkyBlockRunes.hideParticle(mc.level, edge), "approximate remote stripe cannot mute visible local sparkles");
            mc.player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
            refresh.invoke(session, remoteOnly, mc.player);
            check(SkyBlockRunes.hideParticle(mc.level, edge), "remote stripe selected without interference");
            var ownOnly = new ModConfig.RuneSettings(true, false, java.util.Map.of());
            mc.player.setItemSlot(EquipmentSlot.CHEST, item(Items.DIAMOND_CHESTPLATE, "SNOWRIDER"));
            other.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.LEATHER_CHESTPLATE));
            refresh.invoke(session, ownOnly, mc.player);
            check(render(mc, model(mc, at.add(0, .1, 0), "snowflake_large1")),
                    "unknown neighboring armor protects a model without a vehicle");
            mc.level.removeEntity(other.getId(), Entity.RemovalReason.DISCARDED);
            refresh.invoke(session, ownOnly, mc.player);
            check(!render(mc, model(mc, at.add(0, .1, 0), "snowflake_large1")), "uncontested model still hidden");
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            equip.accept(boots);
            refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            System.out.println("RuneBootTransitions passed: UUID, bag, local swap, conflict, retention, overlap, return");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private enum Trace { STABLE, DISPLAY, INVENTORY, SLOT, CONTENTS }

    /** Reconstruct only relative positions and known visual packets in the isolated single-player client.
     * Never use network send methods or retain the source data as a test resource. */
    private static void replayCarpetPackets(Minecraft mc, Path path, Trace mode) {
        Vec3 home = mc.player.position();
        boolean wasGrounded = mc.player.onGround();
        var terrain = new java.util.HashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        float yaw = mc.player.getYRot();
        ItemStack boots = mc.player.getItemBySlot(EquipmentSlot.FEET).copy();
        try {
            var clip = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            var events = clip.getAsJsonArray("particles");
            var samples = clip.getAsJsonArray("motion");
            var facing = clip.getAsJsonArray("facing");
            var timeline = clip.getAsJsonArray("boots");
            boolean gaps = mode == Trace.INVENTORY || mode == Trace.SLOT || mode == Trace.CONTENTS;
            // C climbs four half-steps onto an elevated path. The clip has no terrain map.
            // Build a local stand-in platform only for that route, restoring it after the replay.
            if (path.toString().equals(System.getProperty("translex.lab.runeTraceC"))) {
                for (int x = -22; x <= -5; x++) for (int z = -17; z <= 7; z++) {
                    var pos = BlockPos.containing(home).offset(x, x <= -7 ? 1 : 0, z);
                    terrain.put(pos, mc.level.getBlockState(pos));
                    mc.level.setBlock(pos, (x == -5 ? Blocks.STONE_SLAB : Blocks.STONE).defaultBlockState(), 2);
                }
            }
            if (gaps) check(timeline.size() == 200 && samples.size() == timeline.size(), "complete equipment fixture");
            var current = SkyBlockRunes.class.getDeclaredField("session");
            current.setAccessible(true);
            var session = current.get(null);
            var bootState = field(field(session, "localArmor"), "boots");
            int completeBefore = (int)field(bootState, "completeRows");
            var refresh = session.getClass().getDeclaredMethod("refresh", ModConfig.RuneSettings.class, net.minecraft.world.entity.player.Player.class);
            refresh.setAccessible(true);
            int next = 0, blocked = 0, kept = 0, previous = 0, peak = 0, fastTicks = 0, duringMask = 0;
            int missing = 0, mismatch = 0, missed = 0, lostFlowers = 0, lostHistory = 0, whiteEnds = 0;
            var counts = new java.util.ArrayList<Integer>();
            boolean identified = true;
            if (gaps) for (int i = 0; i < 16; i++) refresh.invoke(session, ModConfig.runeSettings(), mc.player);
            Vec3 at = home;
            for (int t = 0; t < samples.size(); t++) {
                mc.player.setPos(at);
                mc.player.setOnGround(t == 0 || samples.get(t-1).getAsJsonObject().get("grounded").getAsBoolean());
                if (facing != null && !facing.isEmpty()) mc.player.setYRot(facing.get(Math.max(0, t - 1)).getAsFloat());
                mc.player.setOldPosAndRot();
                // Do not use the original filter decisions to construct these disturbances.
                // Alternate display-only boots and full authoritative inventory updates during movement.
                if (mode == Trace.DISPLAY && t % 11 == 3) {
                    var display = new ItemStack(Items.LEATHER_BOOTS);
                    mc.getConnection().handleSetEquipment(new ClientboundSetEquipmentPacket(mc.player.getId(),
                            java.util.List.of(com.mojang.datafixers.util.Pair.of(EquipmentSlot.FEET, display))));
                } else if (mode == Trace.DISPLAY && t % 11 == 9) {
                    mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36, boots.copy()));
                }
                refresh.invoke(session, ModConfig.runeSettings(), mc.player);
                var flowers = (java.util.Collection<?>) localField("flowers", true);
                check(flowers.size() <= 40, "bounded high-speed flowers");
                counts.add(flowers.size());
                if (gaps && (int)field(field(field(session, "localArmor"), "boots"), "size") < 16) lostHistory++;
                peak = Math.max(peak, flowers.size());
                if (t > 0) {
                    var move = samples.get(t - 1).getAsJsonObject();
                    if (Math.hypot(move.get("dx").getAsDouble(), move.get("dz").getAsDouble()) > .45) {
                        fastTicks++;
                        if (flowers.size() < 7) lostFlowers++;
                    }
                }
                // 2.3.1 sampled after packet handling and before refresh. A zero step count
                // locates repeated resets even inside a single identity gap. No wire order was
                // recorded: exercise a slot write before particles and an inventory write after.
                var recorded = gaps ? timeline.get(t).getAsJsonObject() : null;
                if (gaps) check(recorded.get("equipped").getAsBoolean(), "expected a continuously occupied slot");
                boolean known = !gaps || recorded.get("identified").getAsBoolean();
                if (!known) missing++;
                boolean write = gaps && (known != identified || recorded.get("steps").getAsInt() == 0);
                if (write && mode == Trace.CONTENTS) {
                    var items = new java.util.ArrayList<>(mc.player.inventoryMenu.getItems());
                    var partial = boots.copy();
                    partial.remove(DataComponents.CUSTOM_DATA);
                    items.set(8, known ? boots.copy() : partial);
                    mc.getConnection().handleContainerContent(new ClientboundContainerSetContentPacket(0, t, items, ItemStack.EMPTY));
                    identified = known;
                } else if (write && mode == Trace.SLOT) {
                    ItemStack incoming = known ? boots.copy() : new ItemStack(Items.LEATHER_BOOTS);
                    if (!known) {
                        var tag = new CompoundTag();
                        tag.putInt("visual_frame", t);
                        incoming.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                    }
                    mc.getConnection().handleContainerSetSlot(new ClientboundContainerSetSlotPacket(0, t, 8, incoming));
                    identified = known;
                }
                while (next < events.size() && events.get(next).getAsJsonObject().get("tick").getAsInt() == t) {
                    var e = events.get(next++).getAsJsonObject();
                    var offset = e.getAsJsonObject("offset");
                    Vec3 pos = at.add(offset.get("x").getAsDouble(), offset.get("y").getAsDouble(), offset.get("z").getAsDouble());
                    var data = e.getAsJsonObject("data");
                    ParticleOptions type = switch (e.get("type").getAsString()) {
                        case "minecraft:end_rod" -> END_ROD;
                        case "minecraft:dust_color_transition" -> new net.minecraft.core.particles.DustColorTransitionOptions(
                                data.get("from_color").getAsInt(), data.get("to_color").getAsInt(), data.get("scale").getAsFloat());
                        case "minecraft:dust" -> new DustParticleOptions(data.get("color").getAsInt(), data.get("scale").getAsFloat());
                        case "minecraft:cloud" -> CLOUD;
                        case "minecraft:block" -> new net.minecraft.core.particles.BlockParticleOption(BLOCK,
                                (gaps ? Blocks.COBBLESTONE : Blocks.DIRT).defaultBlockState());
                        default -> throw new AssertionError("Unexpected type in stripe fixture");
                    };
                    var packet = new ClientboundLevelParticlesPacket(type, e.get("overrideLimiter").getAsBoolean(), e.get("alwaysShow").getAsBoolean(),
                            pos.x, pos.y, pos.z, e.get("xDist").getAsFloat(), e.get("yDist").getAsFloat(), e.get("zDist").getAsFloat(),
                            e.get("xMaxSpeed").getAsFloat(), e.get("yMaxSpeed").getAsFloat(), e.get("zMaxSpeed").getAsFloat(),
                            e.get("count").getAsInt(), ClientboundLevelParticlesPacket.RandomizationType.valueOf(e.get("randomization").getAsString()));
                    boolean carpet = type == END_ROD || type.getType() == DUST_COLOR_TRANSITION;
                    if (carpet && e.has("hidden") && e.get("hidden").getAsBoolean()) previous++;
                    if (carpet && (mode == Trace.DISPLAY && t % 11 >= 3 && t % 11 < 9 || !identified)) duringMask++;
                    long before = SkyBlockRunes.hiddenPackets();
                    mc.getConnection().handleParticleEvent(packet);
                    boolean hidden = SkyBlockRunes.hiddenPackets() != before;
                    if (gaps && hidden != e.get("hidden").getAsBoolean()) mismatch++;
                    if (gaps && carpet && !hidden) { missed++; continue; }
                    if (hidden != carpet) {
                        var owners = (java.util.Map<?,?>)field(session, "gear");
                        Object gear = owners.get(mc.player);
                        String state = "no local gear";
                        if (gear != null) {
                            var match = gear.getClass().getDeclaredMethod("match", ClientboundLevelParticlesPacket.class,
                                    ModConfig.RuneSettings.class, boolean.class);
                            match.setAccessible(true);
                            var slot = field(gear, "boots");
                            var fits = slot.getClass().getDeclaredMethod("stillWornBy", net.minecraft.world.entity.player.Player.class);
                            fits.setAccessible(true);
                            state = "feet=" + field(gear, "feet") + ", match=" + match.invoke(gear, packet, ModConfig.runeSettings(), false)
                                    + ", worn=" + fits.invoke(slot, mc.player) + ", ruleEnabled="
                                    + ModConfig.runeSettings().hidesOwn(field(slot,"key").toString()) + ", models="
                                    + ((java.util.Map<?,?>)field(session, "modelOwners")).size();
                        }
                        throw new AssertionError("in-game capture replay at " + t + " " + e.get("type") + " expected=" + carpet
                                + ", active=" + (current.get(null) == session) + ", wearers=" + SkyBlockRunes.wearers() + ", " + state);
                    }
                    if (type == END_ROD && hidden) whiteEnds++;
                    if (carpet) blocked++; else kept++;
                }
                if (write && mode == Trace.INVENTORY)
                    mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36,
                            known ? boots.copy() : new ItemStack(Items.LEATHER_BOOTS)));
                identified = known;
                var step = samples.get(t).getAsJsonObject();
                at = at.add(step.get("dx").getAsDouble(), step.get("dy").getAsDouble(), step.get("dz").getAsDouble());
            }
            check(next == events.size() && blocked > 0 && kept > 0, "complete client packet fixture");
            check(mode == Trace.STABLE || duringMask > 0, "no visual-update packets exercised");
            counts.sort(Integer::compareTo);
            int complete = (int)field(bootState, "completeRows") - completeBefore;
            System.out.println("RuneContinuity mode=" + mode + " missing=" + missing + " blocked=" + blocked + " verifiedRows=" + complete
                    + " whiteEnds=" + whiteEnds + " gradients=" + (blocked - whiteEnds)
                    + " missed=" + missed + " preserved=" + kept + (gaps ? " changedVsRecording=" + mismatch : "")
                    + " shortHistory=" + lostHistory + " flowersMedian=" + counts.get(counts.size()/2)
                    + " peak=" + peak + " fastWithoutCluster=" + lostFlowers + "/" + fastTicks);
            check(lostFlowers == 0, "fast movement must retain the opening cluster");
            check(complete * 12 == blocked, "each entire stripe must agree on one historical foot and phase");
            if (gaps) check(missing == 138 && blocked == 1692 && whiteEnds == 282 && kept == 393 && previous == 164
                    && lostHistory == 0 && counts.get(100) >= 15, "interrupted equipment regression");
            System.out.println("RuneStripe passed: intercepted " + blocked + ", preserved " + kept + ", previous "
                    + previous + ", during mask " + duringMask + ", peak flowers " + peak + ", fast ticks " + fastTicks);
        } catch (Exception e) {
            throw new AssertionError("Replay of bounded client trace", e);
        } finally {
            terrain.forEach((pos, original) -> mc.level.setBlock(pos, original, 2));
            mc.player.setOnGround(wasGrounded);
            mc.player.setPos(home);
            mc.player.setYRot(yaw);
            mc.player.setOldPosAndRot();
            mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(36, boots));
        }
    }

    private static void testHeldSettings(ClientGameTestContext game) {
        String worn = "9b32f172-61ad-4b48-a894-0101aaaabbbb";
        String held = "9b32f172-61ad-4b48-a894-0101ccccdddd";
        var dispatcher = new CommandDispatcher<FabricClientCommandSource>();
        dispatcher.register(RuneCommands.tree());
        var feedback = new java.util.ArrayList<String>();
        var source = (FabricClientCommandSource) Proxy.newProxyInstance(RuneGameTest.class.getClassLoader(),
                new Class<?>[]{FabricClientCommandSource.class}, (proxy, method, args) -> {
                    if ("sendFeedback".equals(method.getName())) feedback.add(((Component)args[0]).getString());
                    if ("sendError".equals(method.getName())) throw new AssertionError("Unexpected error in rune settings");
                    return null;
                });
        java.util.function.ToIntFunction<String> execute = input -> {
            try { return dispatcher.execute(input, source); }
            catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) { throw new AssertionError(e); }
        };
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, null));
            check(execute.applyAsInt("runes") == 1 && feedback.isEmpty(), "open wardrobe directly without chat spam");
        });
        game.waitFor(mc -> mc.gui.screen() != null && mc.gui.screen().getClass().getSimpleName().equals("RuneWardrobe"), 60);
        game.runOnClient(mc -> {
            check(field(mc.gui.screen(), "part") == RunePart.WEAPON, "bare command targets held weapon");
            mc.gui.setScreen(null);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, worn, null));
            check(execute.applyAsInt("runes filter config") == 1, "explicit config opens settings");
            check(feedback.size() == 1 && feedback.getFirst().contains(Component.translatable("translex.runes.hold_hint").getString()),
                    "one held-item hint, no status spam");
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            var screen = mc.gui.screen();
            check(screen instanceof ConfigScreen && field(screen, "page").toString().equals("RUNES")
                    && field(screen, "heldRune") == null, "empty hand opens rune page with a prompt");
        });
        game.takeScreenshot("rune-settings-empty");
        game.runOnClient(mc -> {
            mc.gui.setScreen(null);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.DIAMOND_CHESTPLATE, held, null));
            check(execute.applyAsInt("runes filter config") == 1, "open settings with spare armor");
        });
        game.waitTicks(3);
        game.takeScreenshot("rune-settings-held");
        game.runOnClient(mc -> {
            var screen = mc.gui.screen();
            check(RuneBindings.snapshot().get("chest").key().equals("chest_" + worn), "WebUI still targets the worn chestplate");
            clickOther(mc, "ccccdddd");
            check(field(screen, "runePicker") == RunePart.CHEST
                    && ((RuneBindings.Equipped)field(screen, "runePickerItem")).key().equals("chest_" + held),
                    "shortcut targets held armor, not its identically named worn counterpart");
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, null));
            press(mc, "translex.runes.item_pin");
            check(!ModConfig.runeSettings().items().containsKey("chest_" + held), "no save on opening or selection");
            press(mc, "translex.config.button.save");
            check(ModConfig.runeSettings().items().containsKey("chest_" + held)
                    && !ModConfig.runeSettings().items().containsKey("chest_" + worn), "save targets the item shown even after switching");
            press(mc, "translex.runes.item_unbind");
            press(mc, "translex.config.button.save");
            press(mc, "translex.config.button.reload");
            clickOther(mc, "33334444");
            check(field(screen, "runePicker") == RunePart.WEAPON, "reload sees the held weapon");
            mc.gui.setScreen(null);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_BOOTS));
            check(execute.applyAsInt("runes filter config") == 1, "grouped settings command");
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            var screen = mc.gui.screen();
            check(screen instanceof ConfigScreen && !((RuneBindings.Held)field(screen, "heldRune")).item().bindable(),
                    "missing UUID cannot create a broad binding");
            mc.gui.setScreen(null);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            feedback.clear();
            check(execute.applyAsInt("runes debug status") == 1 && !feedback.isEmpty(), "chat status preserved");
            var version = FabricLoader.getInstance().getModContainer("translex").orElseThrow().getMetadata().getVersion();
            check(feedback.getFirst().contains(version.getFriendlyString()), "status shows the loaded JAR version");
        });
        game.waitTicks(2);
        game.runOnClient(mc -> check(mc.gui.screen() == null, "status does not open a screen"));
        System.out.println("RuneHeldSettings passed: command, prompt, worn and held armor, weapon, missing UUID, alias and status");
    }

    private void testMotionCapture(ClientGameTestContext game) {
        var initial = game.computeOnClient(mc -> {
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            for (var slot : java.util.List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.FEET))
                other.setItemSlot(slot, ItemStack.EMPTY);
            other.setPos(mc.player.position().add(-2.5, 0, 3));
            other.setOldPosAndRot();
            other.setYRot(-90);
            other.setYHeadRot(-90);
            other.setNoGravity(true);
            other.setOnGround(true);
            check(runRuneCommand(mc, "record capture others chest 风步") == 1, "capture moving peer");
            return other.position();
        });
        double x = 0, height = 0, vy = .42;
        for (int t = 0; t < 72; t++) {
            int frame = t;
            boolean crouch = t >= 10 && t < 30, sprint = t >= 40 && t < 62;
            x += t < 20 ? 0 : t < 30 ? .06 : t < 40 ? .17 : t < 62 ? .26 : 0;
            if (t >= 50 && t < 63) {
                height = Math.max(0, height + vy);
                vy = (vy - .08) * .98;
            }
            Vec3 pos = initial.add(x, height, 0);
            boolean ground = height <= 0;
            game.runOnClient(mc -> {
                other.setPos(pos);
                other.setYRot(-90);
                other.setYHeadRot(-90);
                other.setYBodyRot(-90);
                other.setXRot(crouch ? 18 : 0);
                other.setShiftKeyDown(crouch);
                other.setPose(crouch ? net.minecraft.world.entity.Pose.CROUCHING : net.minecraft.world.entity.Pose.STANDING);
                other.setOnGround(ground);
                other.setSprinting(sprint);
                int color = !ground ? 0xffcb5e : crouch ? 0xcb83ff : sprint ? 0x50f5a2 : 0x68ceff;
                for (int i = 0; i < 4; i++) {
                    double a = i * Math.PI / 2 + frame * .16;
                    packet(mc, new DustParticleOptions(color, .92f), pos.add(.66 * Math.sin(a),
                            (crouch ? .36 : .63) + .22 * i, .66 * Math.cos(a)), false);
                }
            });
            game.waitTick();
        }
        game.runOnClient(mc -> {
            check(runRuneCommand(mc, "record stop") == 1, "complete motion recording");
            check(runRuneCommand(mc, "record replay motion") == 1, "open a private motion viewer");
        });
        game.waitFor(mc -> RunePart.CHEST.selectable("saved.chest.风步") && mc.gui.screen() != null, 180);
        var real = game.computeOnClient(mc -> {
            var screen = mc.gui.screen();
            check(screen.getClass().getSimpleName().equals("RuneReplayScreen"), "motion screen");
            var phases = java.util.Arrays.stream((Object[])field(screen, "phases")).map(Object::toString).distinct().toList();
            System.out.println("RuneMotion phases " + phases);
            check(phases.containsAll(java.util.List.of("IDLE", "CROUCH", "SNEAK", "WALK", "SPRINT",
                    "SPRINT_RISE", "SPRINT_FALL", "LAND")), "motion phases from a real RemotePlayer " + phases);
            seekAction(mc, "CROUCH");
            var model = (RemotePlayer)field(field(screen, "scene"), "avatar");
            check(model.isCrouching() && !model.isSprinting() && model.getXRot() == 18, "crouch and pitch on mannequin");
            return mc.player.position();
        });
        game.waitTicks(3);
        game.takeScreenshot("motion-crouch");
        game.runOnClient(mc -> {
            seekAction(mc, "SPRINT");
            var model = (RemotePlayer)field(field(mc.gui.screen(), "scene"), "avatar");
            check(!model.isCrouching() && model.isSprinting(), "running pose");
        });
        game.waitTicks(2);
        game.takeScreenshot("motion-sprint");
        game.runOnClient(mc -> {
            seekAction(mc, "SPRINT_RISE");
            var scene = field(mc.gui.screen(), "scene");
            check((float)field(scene, "lift") > .75f, "jump moves above viewport floor");
            check(!((RemotePlayer)field(scene, "avatar")).onGround(), "jump in midair");
        });
        game.waitTicks(2);
        game.takeScreenshot("motion-jump");
        if ("motion".equals(System.getProperty("translex.lab.gallery")) && Integer.getInteger("translex.lab.frames", 0) > 1) {
            int count = game.computeOnClient(mc -> ((Object[])field(mc.gui.screen(), "phases")).length);
            for (int i = 0; i < count; i++) {
                int key = i == 0 ? InputConstants.KEY_HOME : InputConstants.KEY_RIGHT;
                game.runOnClient(mc -> mc.gui.screen().keyPressed(new net.minecraft.client.input.KeyEvent(key, 0, 0)));
                game.waitTick();
                game.takeScreenshot(String.format(java.util.Locale.ROOT, "motion-demo-%03d", i));
            }
        }
        game.runOnClient(mc -> {
            var screen = mc.gui.screen();
            var scene = field(screen, "scene");
            var bar = (top.iencand.translex.client.screen.floating.Rect)field(screen, "timeline");
            int scale = (int)field(screen, "scale");
            var event = mouse(bar.x() * scale, (bar.y()+6) * scale, false);
            check(screen.mouseClicked(event, false), "seek to first tick");
            screen.mouseReleased(event);
            check((int)field(scene, "age") == 1 && (float)field(scene, "lift") == 0, "rewind is deterministic");
            screen.keyPressed(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_END, 0, 0));
            check((int)field(scene, "age") == ((Object[])field(screen, "phases")).length
                    && (float)field(scene, "lift") == 0, "seek to end skips expired particles but retains the motion path");
            seekAction(mc, "LAND");
            check((float)field(scene, "lift") == 0, "landing returns to the floor");
            check(mc.player.position().distanceToSqr(real) < .01 && !mc.player.isCrouching() && !mc.player.isSprinting(),
                    "no real movement or input during playback");
            check(!mc.level.players().contains((RemotePlayer)field(scene, "avatar")), "mannequin stays off level");
            mc.gui.setScreen(null);
            check(runRuneCommand(mc, "look wardrobe chest") == 1, "view saved motion in wardrobe");
        });
        game.waitTicks(5);
        game.runOnClient(mc -> {
            chooseLook(mc, RunePart.CHEST, "saved.chest.风步", true);
            var screen = mc.gui.screen();
            var scene = field(screen, "scene");
            check(field(scene, "motion").toString().equals("RECORDED"), "new saved looks default to recorded action");
            for (String next : java.util.List.of("IDLE","WALK","SPRINT","CROUCH","SNEAK","JUMP","RUN_JUMP","RECORDED")) {
                check(screen.keyPressed(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_W, 0, 0)), "cycle actions");
                check(field(scene, "motion").toString().equals(next), "mannequin mode " + next);
            }
            screen.keyPressed(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_W, 0, 1));
            check(field(scene, "motion").toString().equals("RUN_JUMP"), "reverse cycle actions");
        });
        game.waitTicks(6);
        game.takeScreenshot("wardrobe-run-jump");
        game.runOnClient(mc -> {
            check((float)field(field(mc.gui.screen(), "scene"), "lift") > .65f, "simulated jump arc");
            mc.gui.setScreen(null);
            check(ModConfig.runeSettings().items().values().stream().noneMatch(v -> v.contains("风步")), "replay never binds gear");
        });
        System.out.println("RuneMotion passed: recorded actions, saved track, original sequence, timeline, jump physics, all poses and isolation");
    }

    private static void seekAction(Minecraft mc, String name) {
        var screen = mc.gui.screen();
        Object[] phases = (Object[])field(screen, "phases");
        int start = 0;
        while (start < phases.length && !phases[start].toString().equals(name)) start++;
        check(start < phases.length, "phase " + name);
        int end = start;
        while (end + 1 < phases.length && phases[end + 1].toString().equals(name)) end++;
        screen.keyPressed(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_HOME, 0, 0));
        for (int i = 0; i < (start + end + 1) / 2; i++)
            screen.keyPressed(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_RIGHT, 0, 0));
    }

    private static void clickOther(Minecraft mc, String text) {
        var screen = mc.gui.screen();
        var widget = screen.children().stream().filter(w -> w instanceof net.minecraft.client.gui.components.Button b
                && b.active && b.visible && b.getMessage().getString().contains(text)).findFirst()
                .orElseThrow(() -> new AssertionError("No visible filter button " + text));
        var button = (net.minecraft.client.gui.components.Button) widget;
        var event = mouse(button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0, false);
        check(screen.mouseClicked(event, false), "click other player filter " + text);
        screen.mouseReleased(event);
    }

    /** Run against a second client-side player, with shared vanilla particles and actual packet handlers. */
    private void testOtherFilters(ClientGameTestContext game) {
        game.runOnClient(mc -> {
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            other.setPos(mc.player.position().add(5, 0, 6));
            other.setOldPosAndRot();
            for (var player : new net.minecraft.world.entity.player.Player[]{mc.player, other}) {
                player.setItemSlot(EquipmentSlot.CHEST, item(Items.DIAMOND_CHESTPLATE, "SNOWRIDER"));
                player.setItemSlot(EquipmentSlot.HEAD, item(Items.DIAMOND_HELMET, "CROWNED"));
                player.setItemSlot(EquipmentSlot.FEET, item(Items.DIAMOND_BOOTS, "HOT"));
                player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            }
            check(runRuneCommand(mc, "filter self show") == 1 && runRuneCommand(mc, "filter others clear") == 1, "clear list only");
            check(runRuneCommand(mc, "filter others") == 1, "open the independent multi-select");
        });
        game.waitTicks(4);
        game.runOnClient(mc -> {
            check(mc.gui.screen() instanceof ConfigScreen, "native selection UI");
            boolean zh = mc.getLanguageManager().getSelected().startsWith("zh");
            press(mc, "translex.runes.others.select_all");
            press(mc, "translex.runes.others.clear");
            press(mc, "translex.runes.others.select_group");
            press(mc, "translex.runes.others.clear_group");
            clickOther(mc, "Crowned");
            clickOther(mc, zh ? "靴子" : "Boots");
            clickOther(mc, "Hot");
            clickOther(mc, zh ? "胸甲" : "Chest");
            clickOther(mc, "Grand Searing");
            clickOther(mc, "Harmony");
            clickOther(mc, "Grand Freezing");
            check(ModConfig.runeSettings().hiddenOtherRunes().isEmpty(), "selection is a draft until saved");
            press(mc, "translex.config.button.save");
            check(ModConfig.runeSettings().hiddenOtherRunes().equals(java.util.Set.of(
                    "CROWNED", "HOT", "GRAND_SEARING", "HARMONY", "GRAND_FREEZING")), "save five types, leave snowrider visible");
        });
        game.waitTicks(5);
        game.takeScreenshot("other-filter");
        game.runOnClient(mc -> {
            mc.gui.screen().onClose();
            check(mc.gui.screen() instanceof ConfigScreen, "back to rune settings");
            clickOther(mc, Component.translatable("translex.runes.others.edit", 5).getString());
            check(mc.gui.screen().children().stream().anyMatch(w -> w instanceof net.minecraft.client.gui.components.Button b
                    && b.getMessage().getString().contains("✓") && b.getMessage().getString().contains("Crowned")), "reopen with previous checks");
            mc.gui.setScreen(null);
            var pos = other.position();
            packet(mc, DustParticleOptions.REDSTONE, pos.add(0, 2.1, 0), true);
            packet(mc, LAVA, pos.add(0, .12, 0), true);
            packet(mc, SNOWFLAKE, pos.add(0, .12, 0), false);
            packet(mc, LAVA, mc.player.position().add(0, .12, 0), false);
            packet(mc, DustParticleOptions.REDSTONE, mc.player.position().add(0, 2.1, 0), false);
            check(render(mc, model(mc, pos, "snowflake_large1")), "not selected even though other runes are hidden");
            check(runRuneCommand(mc, "filter others only snowrider") == 1, "one chosen ID");
        });
        game.waitTicks(3);
        var rising = game.computeOnClient(mc -> {
            var pos = other.position();
            packet(mc, SNOWFLAKE, pos.add(0, .12, 0), true);
            packet(mc, SNOWFLAKE, mc.player.position().add(0, .12, 0), false);
            packet(mc, SNOWFLAKE, pos.add(0, 3.2, 0), false);
            packet(mc, DustParticleOptions.REDSTONE, pos.add(0, 2.1, 0), false);
            packet(mc, LAVA, pos.add(0, .12, 0), false);
            packet(mc, CRIT, pos, false);
            for (int i = 1; i <= 3; i++) {
                String name = "snowflake_large" + i;
                check(!render(mc, model(mc, pos, name)) && render(mc, model(mc, mc.player.position(), name)),
                        "all three remote sizes, own model kept " + i);
            }
            var plate = model(mc, pos, "snowflake_large2");
            check(!render(mc, plate), "associate launch");
            plate.setPos(pos.add(0, 2.8, 0));
            check(!render(mc, plate), "rising model uses selected type");
            packet(mc, SNOWFLAKE, plate.position(), true);
            other.setItemSlot(EquipmentSlot.CHEST, item(Items.DIAMOND_CHESTPLATE, "GRAND_FREEZING"));
            other.setPos(pos.add(4, 0, 0));
            other.setOldPosAndRot();
            return plate;
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            packet(mc, SNOWFLAKE, other.position().add(0, .12, 0), false);
            check(runRuneCommand(mc, "filter others only grand_freezing,crowned") == 1, "switch to a different snow effect");
            check(runRuneCommand(mc, "filter self all") == 1, "test both enabled but different types");
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            var pos = other.position();
            packet(mc, SNOWFLAKE, pos.add(0, .12, 0), true);
            check(render(mc, rising), "existing remote flight restored with a new list");
            packet(mc, SNOWFLAKE, rising.position(), false);
            check(render(mc, model(mc, pos, "snowflake_large3")), "broad self filter does not hide unselected remote model");
            check(!render(mc, model(mc, mc.player.position(), "snowflake_large1")), "my filter still hides my model");
            // Move away from the still-visible model before isolating the two armor candidates.
            other.setPos(pos.add(0, 0, 4));
            other.setOldPosAndRot();
            other.setItemSlot(EquipmentSlot.FEET, item(Items.DIAMOND_BOOTS, "ICE_SKATES"));
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            var pos = other.position();
            packet(mc, SNOWFLAKE, pos.add(0, .12, 0), false); // visible ice skates also match
            packet(mc, SNOWFLAKE, pos.add(0, 1.2, 0), true);
            other.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            other.setItemSlot(EquipmentSlot.FEET, item(Items.DIAMOND_BOOTS, "LAB_MIST"));
            check(runRuneCommand(mc, "filter others only fire_spiral,hearts,music,blood,lightning") == 1, "filter event triggers");
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            var center = other.position().add(0, 1, 3);
            packet(mc, CLOUD, other.position().add(0, .15, 0), false);
            check(render(mc, model(mc, other.position(), "lab_sample")), "nonselected custom model visible");
            otherArrow(mc, "FIRE_SPIRAL", true);
            otherArrow(mc, "LAVA", false); // same flame
            otherKill(mc, "HEARTS");
            packet(mc, HEART, center, true);
            otherKill(mc, "HEARTSPLOSION");
            packet(mc, HEART, center, false); // visible event wins in a shared volume
            otherKill(mc, "MUSIC");
            otherKill(mc, "LIGHTNING");
            otherKill(mc, "BLOOD_2");
            checkOtherEvents(mc, center, true);
            check(runRuneCommand(mc, "filter others only lab_mist") == 1, "new custom ID is selectable");
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            checkOtherEvents(mc, other.position().add(0, 1, 3), false);
            packet(mc, CLOUD, other.position().add(0, .15, 0), true);
            check(!render(mc, model(mc, other.position(), "lab_sample")), "selected custom model hidden");
            other.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
            other.setItemSlot(EquipmentSlot.MAINHAND, item(Items.DIAMOND_AXE, "FADING_BLUE"));
            check(runRuneCommand(mc, "filter others only fading_blue,fiery_burst") == 1, "select tool types");
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            other.swing(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
            check(other.isSwinging() && ModConfig.runeSettings().hidesOther("AXE_FADING_BLUE"), "active axe filter and swing");
            // Face the recent visible Blood/Heartsplosion at +Z, then swing into clear space at -Z.
            other.setXRot(0);
            other.setYRot(0);
            packet(mc, DustParticleOptions.REDSTONE, other.getEyePosition().add(other.getLookAngle().scale(2.6)), false);
            other.setYRot(180);
            Vec3 target = other.getEyePosition().add(other.getLookAngle().scale(2.6));
            packet(mc, DustParticleOptions.REDSTONE, target, true);
            packet(mc, DustParticleOptions.REDSTONE, target.add(3, 5, 0), false);
            other.setItemSlot(EquipmentSlot.MAINHAND, item(Items.DIAMOND_HOE, "FIERY_BURST"));
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            other.swing(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
            packet(mc, FLAME, other.getEyePosition().add(other.getLookAngle().scale(2.6)), true);
            check(runRuneCommand(mc, "filter others only hearts") == 1, "deselect tool type");
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            other.swing(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
            packet(mc, FLAME, other.getEyePosition().add(other.getLookAngle().scale(2.6)), false);
            other.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            other.setItemSlot(EquipmentSlot.FEET, item(Items.DIAMOND_BOOTS, "HOT"));
            other.setItemSlot(EquipmentSlot.CHEST, item(Items.DIAMOND_CHESTPLATE, "BLOOMING"));
            other.setItemSlot(EquipmentSlot.HEAD, item(Items.DIAMOND_HELMET, "RAINY_DAY"));
            check(runRuneCommand(mc, "filter others only hot,blooming,rainy_day") == 1, "test delayed armor effects");
        });
        game.waitTicks(2);
        var old = game.computeOnClient(mc -> other.position());
        for (int i = 1; i <= 8; i++) {
            int step = i;
            game.runOnClient(mc -> {
                other.setPos(old.add(-.85 * step, 0, 0));
                other.setOldPosAndRot();
            });
            game.waitTick();
        }
        game.runOnClient(mc -> {
            packet(mc, DRIPPING_LAVA, old.add(0, .2, 0), true);
            packet(mc, RAIN, old.add(0, 2.3, 0), true);
            packet(mc, CHERRY_LEAVES, old.add(0, .8, .55), true);
            packet(mc, CRIT, old.add(0, .2, 0), false);
            packet(mc, SNOWFLAKE, old.add(0, 1.1, 0), false);
            var at = old.add(.65, 1, 0);
            var display = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, mc.level);
            display.setId(nextId++);
            display.setPos(at);
            display.setOldPosAndRot();
            check(display.getSlot(0).set(new ItemStack(Items.POPPY)), "temporary flower display");
            check(!SkyBlockRunes.hideEntity(display), "static scenery stays visible");
            display.setPos(at.add(0, .08, 0));
            check(SkyBlockRunes.hideEntity(display), "moving matching item at a known armor emitter");
            display.tickCount = 80;
            check(!SkyBlockRunes.hideEntity(display), "persistent displays are not rune effects");
            var loot = new net.minecraft.world.entity.item.ItemEntity(mc.level, at.x, at.y, at.z, new ItemStack(Items.POPPY));
            loot.setOldPosAndRot();
            loot.setPos(at.add(0, .08, 0));
            check(!SkyBlockRunes.hideEntity(loot), "real pickup never hidden by its item type");
            other.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            other.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
            check(runRuneCommand(mc, "filter others only crowned,hearts") == 1 && runRuneCommand(mc, "filter self bound") == 1,
                    "persist cross-category selection independently of UUID mode");
            mc.player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
        });
        System.out.println("RuneOtherFilters passed: all seven categories, overlapping particles, models, flight, custom rules, arrows, kills, sounds, lightning, axe and harvest");
    }

    /** Inject representative vanilla packet forms through the release mod's actual client hooks.
     * This verifies the recognized forms, not the complete set of visuals sent by a live server. */
    private void testAllServerRunes(ClientGameTestContext game) {
        game.runOnClient(mc -> {
            var cfg = ModConfig.get();
            cfg.localRunes.clear();
            cfg.hideOwnSkyBlockRunes = false;
            cfg.otherRuneMode(ModConfig.OtherRuneMode.SELECTED);
            cfg.hiddenOtherRunes.clear();
            for (var player : java.util.List.of(mc.player, other))
                for (var slot : java.util.List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.FEET, EquipmentSlot.MAINHAND))
                    player.setItemSlot(slot, ItemStack.EMPTY);
            other.setXRot(0);
            other.setYRot(0);
        });
        int cases = 0;
        for (var group : top.iencand.translex.client.rune.OtherRuneFilter.catalog().groups()) {
            var part = RunePart.forKey(group.key());
            var slot = switch (part) {
                case BOOTS -> EquipmentSlot.FEET;
                case CHEST -> EquipmentSlot.CHEST;
                case HELMET -> EquipmentSlot.HEAD;
                default -> EquipmentSlot.MAINHAND;
            };
            for (var choice : group.choices()) {
                String id = choice.value();
                game.waitTicks(2);
                game.runOnClient(mc -> {
                    check(!SkyBlockRunes.active(), "independent empty-list baseline before " + id);
                    var type = switch (part) {
                        case BOOTS -> Items.DIAMOND_BOOTS;
                        case CHEST -> Items.DIAMOND_CHESTPLATE;
                        case HELMET -> Items.DIAMOND_HELMET;
                        case BOW -> Items.BOW;
                        case WEAPON -> Items.IRON_SWORD;
                        case AXE -> Items.DIAMOND_AXE;
                        case FARMING -> Items.DIAMOND_HOE;
                    };
                    other.setItemSlot(slot, item(type, id));
                    ModConfig.get().hiddenOtherRunes.add(id);
                });
                game.waitTicks(2);
                game.runOnClient(mc -> {
                    check(SkyBlockRunes.active() && SkyBlockRunes.wearers() == 1, "recognize " + id + " from actual gear");
                    Vec3 point = other.position();
                    Arrow shot = null;
                    switch (part) {
                        case HELMET -> point = point.add(0, 2.1, 0);
                        case CHEST -> point = point.add(0, id.equals("SNOWRIDER") ? .15 : 1.1, 0);
                        case BOOTS -> point = point.add(.5, .2, 0);
                        case BOW -> {
                            shot = new Arrow(EntityTypes.ARROW, mc.level);
                            shot.setId(nextId++);
                            shot.setOwner(other);
                            shot.setPos(other.getEyePosition());
                            shot.setOldPosAndRot();
                            shot.setDeltaMovement(0, 0, 3);
                            mc.level.addEntity(shot);
                            shot.setPos(other.getEyePosition().add(0, 0, 3));
                            point = other.getEyePosition().add(0, 0, 1.5);
                        }
                        case WEAPON -> {
                            otherKill(mc, id);
                            point = point.add(0, 1, 3);
                        }
                        case AXE, FARMING -> {
                            other.swing(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
                            point = other.getEyePosition().add(other.getLookAngle().scale(2.25));
                        }
                    }
                    var sample = new ClientboundLevelParticlesPacket(representative(id), false, true,
                            point.x, point.y, point.z, 0, 0, 0, id.equals("RAINBOW_CARPET") ? 1 : 0, id.equals("RAINBOW_CARPET") ? 0 : 1);
                    long before = SkyBlockRunes.hiddenPackets();
                    mc.getConnection().handleParticleEvent(sample);
                    check(SkyBlockRunes.hiddenPackets() == before + 1, "selected server rune " + id);
                    packet(mc, CRIT, point, false);
                    // Hold the effect type and its payload constant. Vary only path or spread.
                    var away = new ClientboundLevelParticlesPacket(sample.particle(), false, true,
                            point.x + 12, point.y, point.z, 0, 0, 0, sample.xMaxSpeed(), sample.count());
                    var wide = new ClientboundLevelParticlesPacket(sample.particle(), false, true,
                            point.x, point.y, point.z, 2, 2, 2, 0, 64);
                    check(!SkyBlockRunes.hideParticle(mc.level, away), "off-path " + id);
                    check(!SkyBlockRunes.hideParticle(mc.level, wide), "area burst " + id);
                    if (slot != EquipmentSlot.MAINHAND) {
                        top.iencand.translex.client.rune.RuneLocalWorkload.checkPath(id, other.position(), sample);
                        for (boolean white : new boolean[]{true, false}) {
                            var dust = new DustParticleOptions(white ? 0xffffff : 0xff9900, 1);
                            var directed = new ClientboundLevelParticlesPacket(dust, true, true,
                                    point.x, point.y, point.z, 1, white ? 1 : .6f, white ? 1 : 0, 1, 0);
                            check(!SkyBlockRunes.hideParticle(mc.level, directed), "ambient directed dust near " + id);
                            if (id.equals("FLOWING_FALL")) {
                                var distinct = new ClientboundLevelParticlesPacket(dust, true, true,
                                        point.x, point.y, point.z, 0, 0, 0, 1, 1);
                                check(SkyBlockRunes.hideParticle(mc.level, distinct), "same RGB, different shape");
                            }
                        }
                    }
                    // Change only the selection and send the exact same packet from the identical source.
                    before = SkyBlockRunes.hiddenPackets();
                    var selected = ModConfig.get().hiddenOtherRunes;
                    selected.remove(id);
                    selected.add(id.equals("HOT") ? "CROWNED" : "HOT");
                    mc.getConnection().handleParticleEvent(sample);
                    check(SkyBlockRunes.hiddenPackets() == before, "unselected server rune " + id);
                    selected.clear();
                    if (shot != null) mc.level.removeEntity(shot.getId(), Entity.RemovalReason.DISCARDED);
                    other.setItemSlot(slot, ItemStack.EMPTY);
                });
                cases++;
            }
            System.out.println("RuneCoverage " + group.key() + " " + group.choices().size() + " passed");
        }
        check(cases == 70, "all built-in server runes");
        System.out.println("RuneCoverage passed: " + cases + " selected, unselected, combat, off-path and area controls; "
                + "armor corner, swap, expiry, two directed dust controls per effect plus same-color counterexamples");
    }

    static ParticleOptions representative(String id) {
        return switch (id) {
            case "HOT", "LAVATEARS" -> DRIPPING_LAVA;
            case "LAVA" -> LAVA;
            case "REDSTONE", "RAINBOW", "ZAP", "PEAFOWL", "TURKEY", "CROWNED", "GOLDEN", "BLOOD_2",
                    "AXE_FADING_BLUE", "AXE_FADING_GREEN", "AXE_RAINBOW" -> DustParticleOptions.REDSTONE;
            case "CLOUDS", "AXE_FADING_WHITE" -> CLOUD;
            case "SPARKLING", "WHITE_SPIRAL" -> FIREWORK;
            case "SNAKE", "FLOWER_CARPET", "GEM", "BITE", "BLOOMING" -> HAPPY_VILLAGER;
            case "ENDERSNAKE", "PRIMAL_FEAR", "MAGIC", "SOULTWIST" -> WITCH;
            case "DARKNESS_WITHIN" -> SQUID_INK;
            case "COUTURE", "GOLDEN_CARPET", "GRAND_SEARING", "SUNNY_SPIRAL", "PRANCING_PUMPKIN",
                    "SUPER_PUMPKIN", "BLAZING_SUN", "FIRE_SPIRAL", "FIERY_BURST" -> FLAME;
            case "TIDAL", "WAKE" -> SPLASH;
            case "ICE_SKATES", "SNOWRIDER", "GRAND_FREEZING", "ANTLERS", "ICE", "SNOW" -> SNOWFLAKE;
            case "RAINBOW_CARPET" -> END_ROD;
            case "FLOWING_FALL", "GRAND_LEAFING", "EXPLOSIFALL" -> CHERRY_LEAVES;
            case "ENCHANT", "SPELLBOUND", "SPIRIT" -> ENCHANT;
            case "HARMONY", "MUSIC", "MEOW_MUSIC", "BARK_TUNES" -> NOTE;
            case "GRAND_GARDENING" -> COMPOSTER;
            case "ORNAMENTAL", "SMITTEN", "HEARTS", "HEARTSPLOSION" -> HEART;
            case "RAINY_DAY" -> RAIN;
            case "SMOKEY", "DRAGON" -> SMOKE;
            case "SLIMY" -> ITEM_SLIME;
            case "JERRY" -> new net.minecraft.core.particles.ItemParticleOption(ITEM,
                    new net.minecraft.world.item.ItemStackTemplate(Items.VILLAGER_SPAWN_EGG,
                            net.minecraft.core.component.DataComponentPatch.EMPTY));
            case "LIGHTNING" -> ELECTRIC_SPARK;
            case "ZOMBIE_SLAYER" -> MYCELIUM;
            case "AXE_SHATTER" -> new net.minecraft.core.particles.BlockParticleOption(FALLING_DUST, Blocks.OAK_LOG.defaultBlockState());
            case "AXE_SOUL_SLICE" -> SOUL;
            default -> throw new AssertionError("Missing fixture for " + id);
        };
    }

    private void otherArrow(Minecraft mc, String rune, boolean hidden) {
        other.setItemSlot(EquipmentSlot.MAINHAND, item(Items.BOW, rune));
        var arrow = new Arrow(EntityTypes.ARROW, mc.level);
        arrow.setId(nextId++);
        Vec3 from = other.getEyePosition();
        arrow.setOwner(other);
        arrow.setPos(from);
        arrow.setOldPosAndRot();
        arrow.setDeltaMovement(0, 0, 4);
        mc.level.addEntity(arrow);
        arrow.setPos(from.add(0, 0, 4));
        packet(mc, FLAME, from.add(0, 0, 2.5), hidden);
        mc.level.removeEntity(arrow.getId(), Entity.RemovalReason.DISCARDED);
        other.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    private void otherKill(Minecraft mc, String rune) {
        other.setItemSlot(EquipmentSlot.MAINHAND, item(Items.IRON_SWORD, rune));
        var mob = new Zombie(mc.level);
        mob.setId(nextId++);
        mob.setSilent(true);
        mob.setPos(other.position().add(0, 0, 3));
        mc.level.addEntity(mob);
        mc.getConnection().handleDamageEvent(new ClientboundDamageEventPacket(mob, mc.level.damageSources().playerAttack(other)));
        mc.getConnection().handleEntityEvent(new ClientboundEntityEventPacket(mob, EntityEvent.DEATH));
        mc.level.removeEntity(mob.getId(), Entity.RemovalReason.DISCARDED);
        other.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    private static void checkOtherEvents(Minecraft mc, Vec3 center, boolean hidden) {
        var sound = new ClientboundSoundPacket(SoundEvents.NOTE_BLOCK_HARP, SoundSource.PLAYERS,
                center.x, center.y, center.z, .1f, 1, 1L);
        check(SkyBlockRunes.hideSound(mc.level, sound) == hidden, "selected music sound " + hidden);
        var bolt = new LightningBolt(EntityTypes.LIGHTNING_BOLT, mc.level);
        bolt.setId(nextId++);
        bolt.setPos(center);
        check(SkyBlockRunes.hideLightning(bolt) == hidden, "selected lightning " + hidden);
        var blood = new ClientboundLevelEventPacket(LevelEvent.PARTICLES_DESTROY_BLOCK, BlockPos.containing(center),
                Block.getId(Blocks.REDSTONE_BLOCK.defaultBlockState()), false);
        check(SkyBlockRunes.hideBlockEffect(mc.level, blood) == hidden, "selected blood block effect " + hidden);
    }

    private void testItemBindings(ClientGameTestContext game) {
        String a = "chest_" + ARMOR_A, b = "chest_" + ARMOR_B;
        boolean pack = System.getProperty("translex.lab.runePack") != null;
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, null));
            check(runRuneCommand(mc, "filter self show") == 1, "real runes visible");
            check(runRuneCommand(mc, "look default chest harmony") == 1, "legacy default");
            check(runRuneCommand(mc, "look set chest snowrider") == 1, "bind first chestplate");
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            check(snowflake(mc), "item A is active");
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_B, null));
        });
        game.waitTicks(7);
        game.runOnClient(mc -> check(!snowflake(mc) && localField("chest", true).toString().equals("[harmony]"),
                "unbound item B inherits only the explicit slot default"));
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            runeWeb(http, a, "blooming", 409);
            runeWeb(http, b, "crowned", 400);
            runeWeb(http, b, "grand_searing", 200);
            var applied = runeWeb(http, null, null, 200);
            check(applied.getAsJsonObject("itemRunes").get(b).getAsString().equals("grand_searing"), "WebUI read after write");
            runeWeb(http, b, null, 200);
            check(!ModConfig.runeSettings().items().containsKey(b), "WebUI unbind");
            runeWeb(http, b, "grand_searing", 200);
        } catch (Exception e) {
            throw new AssertionError("WebUI UUID bindings", e);
        }
        game.waitTicks(3);
        game.runOnClient(mc -> {
            check(localField("chest", true).toString().equals("[grand_searing]"), "item B has independent appearance");
            check("snowrider".equals(ModConfig.runeSettings().items().get(a)), "stale edit did not alter item A");
            check(runRuneCommand(mc, "look set chest off") == 1, "disable B only");
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            check(localCount("chest", true) == 0 && "off".equals(ModConfig.runeSettings().items().get(b)), "explicit off");
            check(runRuneCommand(mc, "look unbind chest") == 1, "restore default for B");
            check(!ModConfig.runeSettings().items().containsKey(b), "no binding after unbind");
            check(runRuneCommand(mc, "look set chest grand_searing") == 1, "rebind item B");
            mc.player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            check(runRuneCommand(mc, "look set chest blooming") == 0, "no UUID must never edit all gear");
            check("harmony".equals(ModConfig.runeSettings().local().get("chest")), "default remains unchanged");
            // Simulate trading A away and leaving SkyBlock. No reference to A survives on the client.
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            simulate = false;
        });
        game.waitTicks(7);
        game.runOnClient(mc -> {
            check(!SkyBlockRunes.active() && RuneBindings.snapshot().isEmpty(), "server change clears equipment snapshots");
            check(ModConfig.reload() && "snowrider".equals(ModConfig.runeSettings().items().get(a)), "trade does not prune UUID");
            var returned = tagged(Items.DIAMOND_CHESTPLATE, ARMOR_A, "SNOWRIDER");
            returned.set(DataComponents.CUSTOM_NAME, Component.literal("Renamed after trade"));
            mc.player.setItemSlot(EquipmentSlot.CHEST, returned);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
            if (pack) {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                mc.options.fov().set(55);
                mc.player.setYRot(0);
                mc.player.setXRot(38);
                mc.player.setOldPosAndRot();
                ownSnow.setPos(mc.player.position().add(0, .05, 0));
                ownSnow.setOldPosAndRot();
                mc.particleEngine.clearParticles();
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                check(!ownSnow.isRemoved() && mc.level.getEntity(ownSnow.getId()) == ownSnow, "real model fixture still present");
            }
            simulate = true;
        });
        game.waitTicks(9);
        if (pack) game.takeScreenshot("original-chest-rune");
        game.runOnClient(mc -> {
            check(!snowflake(mc), "real rune visible while local binding waits");
            check(runRuneCommand(mc, "filter self all") == 1, "hide own rune and activate replacement");
        });
        game.waitTicks(4);
        game.runOnClient(mc -> {
            check(snowflake(mc), "item A binding survived trade, rename, new real rune and server change");
            packet(mc, SNOWFLAKE, mc.player.position().add(.2, .05, 0), true);
            check(runRuneCommand(mc, "look set chest prancing_pumpkin") == 1, "replace actual snowflake with pumpkin");
            check(runRuneCommand(mc, "filter others show") == 1, "other player visibility independent");
        });
        game.waitTicks(14);
        if (pack) game.takeScreenshot("replacement-chest-rune");
        game.runOnClient(mc -> {
            check(!snowflake(mc) && Boolean.TRUE.equals(localField("pumpkins", true)), "pumpkin visible in place of snow");
            check(!render(mc, ownSnow), "server snow model hidden independently from local pumpkins");
            packet(mc, SNOWFLAKE, mc.player.position().add(.2, .05, 0), true);
            check(runRuneCommand(mc, "filter self show") == 1, "restore real rune without deleting local choice");
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            check(localCount("chest", true) == 0 && "prancing_pumpkin".equals(ModConfig.runeSettings().items().get(a)),
                    "turning server effects back on suspends replacement");
            packet(mc, SNOWFLAKE, mc.player.position().add(.2, .05, 0), false);
            check(runRuneCommand(mc, "filter self all") == 1, "re-enable own replacement");
            check(runRuneCommand(mc, "look set chest snowrider") == 1, "set up restart");
            check(runRuneCommand(mc, "look add chest lobby_ice_wings") == 1 && runRuneCommand(mc, "look add chest 冰翼") == 1,
                    "recordings stack on a specific item");
            mc.player.setItemSlot(EquipmentSlot.CHEST, tagged(Items.DIAMOND_CHESTPLATE, ARMOR_B, null));
            check(runRuneCommand(mc, "look set chest 准星") == 1, "targeted clip pinned to second matching item");
            mc.player.setItemSlot(EquipmentSlot.HEAD, tagged(Items.DIAMOND_HELMET, HAT, null));
            check(runRuneCommand(mc, "look set helmet 金冠") == 1, "named helmet binding");
            check(ModConfig.reload(), "reload bindings for second process");
        });
        game.waitFor(mc -> !snowflake(mc) && localCount("placed", true) > 0, 120);
        System.out.println("RuneItemBindings passed: two identical names, per-item WebUI, real rune override, trade, server switch and rollback");
    }

    private static void testEventBindings(ClientGameTestContext game) {
        game.runOnClient(mc -> {
            check(runRuneCommand(mc, "filter self bound") == 1, "test event filtering in selective mode");
            mc.player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, "HEARTS"));
            check(runRuneCommand(mc, "look set weapon spirit") == 1, "bind runed weapon A");
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_B, null));
            check(runRuneCommand(mc, "look set weapon lightning") == 1, "bind identically named weapon B");
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_A, "HEARTS"));
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            var mob = new Zombie(mc.level);
            mob.setId(nextId++);
            mob.setPos(mc.player.position().add(0, 0, 2.5));
            mc.level.addEntity(mob);
            AttackEntityCallback.EVENT.invoker().interact(mc.player, mc.level, net.minecraft.world.InteractionHand.MAIN_HAND, mob, null);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_B, null));
            mc.getConnection().handleDamageEvent(new ClientboundDamageEventPacket(mob, mc.level.damageSources().playerAttack(mc.player)));
            mc.getConnection().handleEntityEvent(new ClientboundEntityEventPacket(mob, EntityEvent.DEATH));
            String bursts = localField("bursts", false).toString();
            check(bursts.contains("look=spirit") && !bursts.contains("look=lightning"), "attack item wins over held item at death");
            packet(mc, HEART, mob.getBoundingBox().getCenter(), true);
            mc.level.removeEntity(mob.getId(), Entity.RemovalReason.DISCARDED);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.BOW, BOW_A, "FIRE_SPIRAL"));
            check(runRuneCommand(mc, "look set bow golden") == 1, "bind hidden bow rune");
        });
        game.waitTicks(3);
        var arrow = game.computeOnClient(mc -> {
            check(localCount("bursts", false) == 1, "timed kill effect survives hotbar switch");
            Vec3 start = mc.player.getEyePosition();
            var shot = new Arrow(EntityTypes.ARROW, mc.level);
            shot.setId(nextId++);
            shot.setOwner(mc.player);
            shot.setPos(start);
            shot.setOldPosAndRot();
            shot.setDeltaMovement(0, 0, 1.5);
            mc.level.addEntity(shot);
            shot.setPos(start.add(0, 0, 1.5));
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.IRON_SWORD, SWORD_B, null));
            packet(mc, FLAME, start.add(0, 0, .7), true);
            return shot;
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            check(localCount("gold", true) > 0, "local arrow trail survives swapping away from the real bow");
            mc.level.removeEntity(arrow.getId(), Entity.RemovalReason.DISCARDED);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, tagged(Items.DIAMOND_AXE, TOOL_A, "FADING_WHITE"));
            check(runRuneCommand(mc, "look set axe soul_slice") == 1, "rebind a runed axe");
            check(runRuneCommand(mc, "look set farming fiery_burst") == 1, "same axe used for crops has a second trigger");
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            var event = ClientPlayerBlockBreakEvents.AFTER.invoker();
            var point = mc.player.blockPosition().offset(0, 0, 2);
            mc.player.swing(net.minecraft.world.InteractionHand.MAIN_HAND,
                    net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
            packet(mc, CLOUD, mc.player.getEyePosition().add(mc.player.getLookAngle().scale(2)), false);
            event.afterBlockBreak(mc.level, mc.player, point, Blocks.OAK_LOG.defaultBlockState());
            check(localCount("skulls", true) > 0, "axe emits replacement on a log");
            packet(mc, CLOUD, Vec3.atCenterOf(point), true);
            packet(mc, CLOUD, Vec3.atCenterOf(point).add(1,0,0), false);
            int previous = particleBudget();
            event.afterBlockBreak(mc.level, mc.player, point, Blocks.MELON.defaultBlockState());
            check(previous - particleBudget() == 12, "farming burst is separate on the same axe");
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            packet(mc, CLOUD, Vec3.atCenterOf(point), true);
        });
        game.waitTicks(5);
        game.runOnClient(mc -> packet(mc, CLOUD, Vec3.atCenterOf(mc.player.blockPosition().offset(0, 0, 2)), false));
        System.out.println("RuneEventBindings passed: delayed kill on weapon A, concurrent server filtering, arrow, axe and farming");
    }

    private static int particleBudget() {
        try {
            Object particles = localField("particles", false);
            var budget = particles.getClass().getDeclaredField("left");
            budget.setAccessible(true);
            return budget.getInt(particles);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static int localCount(String name, boolean models) {
        return ((java.util.Collection<?>) localField(name, models)).size();
    }

    private static Object localField(String name, boolean models) {
        try {
            var current = SkyBlockRunes.class.getDeclaredField("session");
            current.setAccessible(true);
            var session = current.get(null);
            if (session == null) return java.util.List.of();
            var local = session.getClass().getDeclaredField("local");
            local.setAccessible(true);
            Object target = local.get(session);
            if (models) {
                var field = target.getClass().getDeclaredField("models");
                field.setAccessible(true);
                target = field.get(target);
            }
            var count = target.getClass().getDeclaredField(name);
            count.setAccessible(true);
            return count.get(target);
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    private void testRecording(ClientGameTestContext game) {
        var commands = new CommandDispatcher<FabricClientCommandSource>();
        commands.register(RuneCommands.tree());
        var text = new StringBuilder();
        var source = (FabricClientCommandSource) Proxy.newProxyInstance(RuneGameTest.class.getClassLoader(),
                new Class<?>[]{FabricClientCommandSource.class}, (proxy, method, args) -> {
                    if (method.getName().equals("sendFeedback")) text.append(((Component) args[0]).getString());
                    if (method.getName().equals("sendError")) throw new AssertionError(((Component) args[0]).getString());
                    return null;
                });
        Path out = FabricLoader.getInstance().getConfigDir().resolve("translex/rune-recordings");
        var before = java.util.Map.copyOf(ModConfig.runeSettings().local());
        try {
            game.runOnClient(mc -> {
                check(Files.notExists(out), "no implicit rune recordings");
                check(commands.execute("runes look preview", source) == 1 && text.toString().contains("(21)"), "preview categories");
                check(commands.execute("runes look preview chest", source) == 1 && text.toString().contains("Prancin' Pumpkin"),
                        "clickable list of all chestplate looks");
                check(commands.execute("runes record self", source) == 1, "record my visuals");
                packet(mc, HEART, mc.player.position().add(0, 1, -1), false);
                check(commands.execute("runes record cancel", source) == 1, "discard recording");
                check(Files.notExists(out), "discard writes nothing");
                otherSnow.setPos(other.position().add(0, 0.04, 0));
                otherSnow.setOldPosAndRot();
                mc.level.addEntity(otherSnow);
                check(commands.execute("runes record others", source) == 1, "record nearby wearer");
                packet(mc, new DustParticleOptions(0xffc520, 0.6f), other.position().add(0.25, 2.11, 0), true);
                packet(mc, SMOKE, other.position().add(30, 1, 0), false);
                check(commands.execute("runes look preview chest grand_freezing", source) == 1, "preview while recording");
            });
            for (int i = 0; i < 20; i++) {
                int frame = i;
                game.runOnClient(mc -> {
                    for (int j = 0; j < 12; j++) {
                        double a = frame * 0.1 + j * Math.PI / 6;
                        int color = j % 4 == 0 ? 0xdf273f : j % 4 == 2 ? 0x2678dd : 0xffc520;
                        var p = other.position().add(0.38 * Math.cos(a), 2.05 + (j % 2 == 0 ? 0.17 : 0), 0.38 * Math.sin(a));
                        packet(mc, new DustParticleOptions(color, 0.63f), p, true);
                    }
                    Vec3 pos = other.position().add(0, 1.15, 0);
                    mc.getConnection().handleParticleEvent(new ClientboundLevelParticlesPacket(END_ROD, false, false,
                            pos.x, pos.y, pos.z, 0.38f, 0.24f, 0.28f, 0.025f, 3));
                });
                game.waitTick();
            }
            game.runOnClient(mc -> {
                check(commands.execute("runes record stop", source) == 1, "save recording");
                check(commands.execute("runes record replay", source) == 1, "replay via renderer");
            });
            game.waitTicks(4);
            game.runOnClient(mc -> {
                var method = SkyBlockRunes.class.getDeclaredMethod("models", ClientLevel.class);
                method.setAccessible(true);
                var models = method.invoke(null, mc.level);
                var field = models.getClass().getDeclaredField("replay");
                field.setAccessible(true);
                check(!((java.util.List<?>) field.get(models)).isEmpty(), "recorded model in render queue");
            });
            game.takeScreenshot("recorded-model");
            game.waitFor(mc -> text.toString().contains(".json"), 240);
            try (var files = Files.list(out)) {
                var paths = files.toList();
                check(paths.size() == 1, "one explicit recording");
                String json = Files.readString(paths.getFirst());
                var clip = JsonParser.parseString(json).getAsJsonObject();
                check(clip.get("anchor").getAsString().equals("other"), "selected nearby player");
                check(clip.getAsJsonArray("runes").toString().contains("SNOWRIDER"), "rune ID and tier");
                var events = clip.getAsJsonArray("particles");
                check(events.size() == 261, "no local preview feedback or distant particles in clip");
                check(clip.get("sampled").getAsInt() == 60 && events.get(13).getAsJsonObject().getAsJsonArray("points").size() == 3,
                        "vanilla's actual particle positions and velocity");
                check(!events.get(0).getAsJsonObject().has("points"), "no invented spawn points for a hidden packet");
                check(events.get(0).getAsJsonObject().get("hidden").getAsBoolean()
                        && !events.get(13).getAsJsonObject().get("hidden").getAsBoolean(),
                        "record the actual filter outcome independently of whether a packet expanded");
                var packet = clip.getAsJsonArray("particles").get(0).getAsJsonObject();
                check(packet.get("type").getAsString().equals("minecraft:dust")
                        && packet.get("data").getAsJsonObject().has("scale"), "hidden packet captured with options");
                check(Math.abs(packet.getAsJsonObject("offset").get("x").getAsDouble() - 0.25) < 0.001,
                        "position relative to selected player");
                check(clip.getAsJsonArray("models").size() >= 9 && json.contains(WINTER + "snowflake_large2")
                        && !json.contains("RuneLab") && !json.contains(other.getUUID().toString()), "model trace and privacy");
            }
            game.waitTicks(25);
            game.runOnClient(mc -> {
                mc.level.removeEntity(otherSnow.getId(), Entity.RemovalReason.DISCARDED);
                check(ModConfig.runeSettings().local().equals(before), "preview and replay preserve preferences");
                check(commands.execute("runes look preview chest snowrider", source) == 1, "temporary preview");
            });
            game.waitTicks(4);
            game.runOnClient(mc -> check(snowflake(mc), "preview uses normal snowflake renderer"));
            game.waitTicks(160);
            game.runOnClient(mc -> {
                check(!snowflake(mc), "temporary preview expires");
                check(ModConfig.runeSettings().local().equals(before), "timeout leaves settings unchanged");
            });
        } catch (Exception error) {
            throw new AssertionError("rune capture and replay", error);
        }
    }

    private static void testNewRune(ClientGameTestContext game) {
        var dispatcher = new CommandDispatcher<FabricClientCommandSource>();
        dispatcher.register(RuneCommands.tree());
        var messages = new StringBuilder();
        var source = (FabricClientCommandSource) Proxy.newProxyInstance(RuneGameTest.class.getClassLoader(),
                new Class<?>[]{FabricClientCommandSource.class}, (proxy, method, args) -> {
                    if (method.getName().equals("sendFeedback")) messages.append(((Component) args[0]).getString());
                    if (method.getName().equals("sendError")) throw new AssertionError("unexpected rune command error");
                    return null;
                });
        try {
            var sample = game.computeOnClient(mc -> {
                mc.player.setItemSlot(EquipmentSlot.FEET, item(Items.DIAMOND_BOOTS, "LAB_MIST"));
                var model = model(mc, mc.player.position(), "lab_sample");
                mc.level.addEntity(model);
                check(dispatcher.execute("runes debug inspect", source) == 1, "begin inspection");
                return model;
            });
            game.waitTicks(3);
            game.runOnClient(mc -> {
                check(render(mc, sample), "unknown cosmetic initially visible");
                packet(mc, CLOUD, mc.player.position().add(0, 0.15, 0), false);
            });
            game.waitTicks(100);
            check(messages.toString().contains("LAB_MIST") && messages.toString().contains(WINTER + "lab_sample")
                    && messages.toString().contains("minecraft:cloud"), "inspection results: " + messages);
            Path rules = FabricLoader.getInstance().getConfigDir().resolve("translex/rune-rules.json");
            Files.writeString(rules, """
                    {"LAB_MIST":{"slot":"boots","particles":["minecraft:cloud"],
                    "models":["hypixel_skyblock:item/cosmetic/taylor/winter26/lab_sample"]}}
                    """, java.nio.file.StandardOpenOption.CREATE_NEW);
            game.runOnClient(mc -> check(dispatcher.execute("runes debug reload", source) == 1, "hot reload"));
            game.waitTicks(2);
            game.runOnClient(mc -> {
                packet(mc, CLOUD, mc.player.position().add(0, 0.15, 0), true);
                packet(mc, CLOUD, mc.player.position().add(0, 3, 0), false);
                check(!render(mc, sample), "new model hidden after hot reload");
                mc.level.removeEntity(sample.getId(), Entity.RemovalReason.DISCARDED);
            });
        } catch (Exception failure) {
            throw new AssertionError("Rune rule inspection and reload", failure);
        }
    }

    private static void checkWebSettings() {
        check(WebServer.getToken() != null, "lab WebUI has a separate loopback listener");
        String root = "http://127.0.0.1:" + WebServer.getPort();
        String token = "?token=" + WebServer.getToken();
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            var get = HttpRequest.newBuilder(URI.create(root + "/api/config" + token)).timeout(Duration.ofSeconds(5)).build();
            var initial = http.send(get, HttpResponse.BodyHandlers.ofString());
            check(initial.statusCode() == 200, "read rune settings");
            var config = JsonParser.parseString(initial.body()).getAsJsonObject();
            check(config.getAsJsonArray("runeOptions").size() == 7, "seven equipment categories");
            check(!config.get("hideOwnSkyBlockRunes").getAsBoolean() && config.getAsJsonObject("localRunes").isEmpty(),
                    "defaults visible and no local runes");
            var input = new JsonObject();
            input.add("versions", config.get("versions"));
            input.addProperty("hideOwnSkyBlockRunes", true);
            var looks = new JsonObject();
            looks.addProperty("chest", "snowrider");
            input.add("localRunes", looks);
            var post = HttpRequest.newBuilder(URI.create(root + "/api/config/save" + token))
                    .timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(input.toString())).build();
            var result = http.send(post, HttpResponse.BodyHandlers.ofString());
            check(result.statusCode() == 200 && ModConfig.runeSettings().own()
                    && "snowrider".equals(ModConfig.runeSettings().local().get("chest")), "save ready-to-use rune preferences");
            var home = HttpRequest.newBuilder(URI.create(root + "/" + token)).timeout(Duration.ofSeconds(5)).build();
            check(http.send(home, HttpResponse.BodyHandlers.ofString()).body().contains("data-section=\"runes\""),
                    "packaged rune editor");
        } catch (Exception failure) {
            throw new AssertionError("Rune WebUI integration failed", failure);
        }
    }

    private void testFlight(ClientGameTestContext game) {
        var plate = game.computeOnClient(mc -> model(mc, other.position().add(0, 0.04, 0), "snowflake_large3"));
        var launch = game.computeOnClient(mc -> other.position());
        game.runOnClient(mc -> {
            check(render(mc, plate), "other player's small flake starts visible");
            other.setPos(launch.add(5, 0, 0));
            other.setOldPosAndRot();
            ModConfig.get().hideOwnSkyBlockRunes = false;
            ModConfig.get().hideOtherSkyBlockRunes = true;
        });
        game.waitTicks(11);
        game.runOnClient(mc -> {
            plate.setPos(launch.add(0.16, 2.1, 0));
            check(!render(mc, plate), "remember ownership after lift-off, even when the wearer has moved away");
            packet(mc, SNOWFLAKE, plate.position().add(0.15, 0.08, 0), true);
            packet(mc, DustParticleOptions.REDSTONE, plate.position(), false);
            packet(mc, SNOWFLAKE, plate.position().add(1.9, 0, 0), false);
            ModConfig.get().hideOwnSkyBlockRunes = true;
            ModConfig.get().hideOtherSkyBlockRunes = false;
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            check(render(mc, plate), "changing filters restores a flying flake");
            packet(mc, SNOWFLAKE, plate.position(), false);
            other.setPos(launch);
            other.setOldPosAndRot();
        });
    }

    private void testCrowd(Minecraft mc) {
        Vec3 original = other.position();
        Vec3 feet = mc.player.position();
        other.setPos(feet.add(1.6, 0, 0));
        other.setOldPosAndRot();
        var moving = model(mc, feet, "snowflake_large1");
        check(!render(mc, moving), "closest player in a crowd");
        moving.setPos(other.position());
        check(render(mc, moving), "repositioned display must not keep an old owner");
        check(render(mc, model(mc, feet.add(0.8, 0, 0), "snowflake_large3")), "ambiguous opposing filters");
        other.setPos(feet);
        other.setOldPosAndRot();
        packet(mc, DustParticleOptions.REDSTONE, feet.add(0, 2.1, 0), false);
        other.setPos(original);
        other.setOldPosAndRot();
    }

    private static boolean snowflake(Minecraft mc) {
        try {
            var method = SkyBlockRunes.class.getDeclaredMethod("models", ClientLevel.class);
            method.setAccessible(true);
            var models = method.invoke(null, mc.level);
            if (models == null) return false;
            var visible = models.getClass().getDeclaredMethod("snowrider");
            visible.setAccessible(true);
            return (boolean) visible.invoke(models);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void equip(Minecraft mc) {
        other = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "RuneLabPeer"));
        other.setId(nextId++);
        other.setPos(mc.player.position().add(6, 0, 0));
        other.setOldPosAndRot();
        other.setNoGravity(true);
        mc.level.addEntity(other);
        for (var player : new net.minecraft.world.entity.player.Player[]{mc.player, other}) {
            player.setItemSlot(EquipmentSlot.HEAD, item(Items.DIAMOND_HELMET, "CROWNED"));
            player.setItemSlot(EquipmentSlot.CHEST, item(Items.DIAMOND_CHESTPLATE, "SNOWRIDER"));
        }
        ownSnow = model(mc, mc.player.position(), "snowflake_large1");
        otherSnow = model(mc, other.position(), "snowflake_large2");
    }

    static ItemStack tagged(Item type, String uuid, String rune) {
        var stack = rune == null ? new ItemStack(type) : item(type, rune);
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        data.putString("uuid", uuid);
        data.putString("id", type == Items.IRON_SWORD ? "HYPERION" : "LAB_EQUIPMENT");
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(type == Items.IRON_SWORD ? "Hyperion" : "Aurora"));
        return stack;
    }

    static ItemStack item(Item type, String rune) {
        var stack = new ItemStack(type);
        var data = new CompoundTag();
        var applied = new CompoundTag();
        applied.putInt(rune, 3);
        data.put("runes", applied);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        return stack;
    }

    private static Display.ItemDisplay model(Minecraft mc, Vec3 at, String name) {
        var display = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, mc.level);
        display.setId(nextId++);
        display.setPos(at);
        display.setOldPosAndRot();
        var visual = new ItemStack(Items.PAPER);
        visual.set(DataComponents.ITEM_MODEL, Identifier.parse(WINTER + name));
        check(display.getSlot(0).set(visual), "install cosmetic model");
        return display;
    }

    private static boolean render(Minecraft mc, Entity entity) {
        var area = new Frustum(new Matrix4f(), new Matrix4f());
        area.prepare(entity.getX(), entity.getY(), entity.getZ());
        return mc.getEntityRenderDispatcher().shouldRender(entity, area, entity.getX(), entity.getY(), entity.getZ(), 1);
    }

    private static void testArrow(Minecraft mc) {
        mc.player.setItemSlot(EquipmentSlot.MAINHAND, item(Items.BOW, "FIRE_SPIRAL"));
        var arrow = new Arrow(EntityTypes.ARROW, mc.level);
        arrow.setId(nextId++);
        Vec3 start = mc.player.getEyePosition();
        arrow.setOwner(mc.player);
        arrow.setPos(start);
        arrow.setOldPosAndRot();
        arrow.setDeltaMovement(0, 0, 3);
        mc.level.addEntity(arrow);
        arrow.setPos(start.add(0, 0, 3));
        mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        packet(mc, FLAME, start.add(0, 0, 1.5), true);
        packet(mc, FLAME, start.add(2, 0, 1.5), false);
        mc.level.removeEntity(arrow.getId(), Entity.RemovalReason.DISCARDED);
    }

    private static void testKill(Minecraft mc) {
        Vec3 center = mc.player.position().add(0, 1, 2);
        packet(mc, HEART, center, false);
        killWith(mc, "HEARTS");
        packet(mc, HEART, center, true);
        packet(mc, DAMAGE_INDICATOR, center, false);

        killWith(mc, "MUSIC");
        long before = SkyBlockRunes.hiddenPackets();
        mc.getConnection().handleSoundEvent(new ClientboundSoundPacket(SoundEvents.NOTE_BLOCK_HARP, SoundSource.PLAYERS,
                center.x, center.y, center.z, 0.1f, 1, 1L));
        check(SkyBlockRunes.hiddenPackets() == before + 1, "kill note packet");

        killWith(mc, "BLOOD_2");
        mc.getConnection().handleLevelEvent(new ClientboundLevelEventPacket(LevelEvent.PARTICLES_DESTROY_BLOCK,
                BlockPos.containing(center), Block.getId(Blocks.REDSTONE_BLOCK.defaultBlockState()), false));
        check(SkyBlockRunes.hiddenPackets() == before + 2, "blood break event");

        var bolt = new LightningBolt(EntityTypes.LIGHTNING_BOLT, mc.level);
        bolt.setId(nextId++);
        bolt.setPos(center);
        check(!SkyBlockRunes.hideLightning(bolt), "ordinary lightning");
        killWith(mc, "LIGHTNING");
        check(SkyBlockRunes.hideLightning(bolt) && !render(mc, bolt), "rune bolt hidden");
        bolt.tick();
        check(!bolt.isRemoved(), "lightning entity lifecycle preserved");
        bolt.setPos(center.add(8, 0, 0));
        check(!SkyBlockRunes.hideLightning(bolt), "leave other lightning visible");
    }

    private static void killWith(Minecraft mc, String rune) {
        mc.player.setItemSlot(EquipmentSlot.MAINHAND, item(Items.IRON_SWORD, rune));
        var mob = new Zombie(mc.level);
        mob.setId(nextId++);
        mob.setSilent(true);
        mob.setPos(mc.player.position().add(0, 0, 2));
        mc.level.addEntity(mob);
        mob.handleDamageEvent(mc.level.damageSources().playerAttack(mc.player));
        mc.getConnection().handleEntityEvent(new ClientboundEntityEventPacket(mob, EntityEvent.DEATH));
        mc.level.removeEntity(mob.getId(), Entity.RemovalReason.DISCARDED);
        mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    private static void packet(Minecraft mc, ParticleOptions particle, Vec3 point, boolean hidden) {
        long before = SkyBlockRunes.hiddenPackets();
        mc.getConnection().handleParticleEvent(new ClientboundLevelParticlesPacket(particle, false, false,
                point.x, point.y, point.z, 0, 0, 0, 0, 1));
        check(SkyBlockRunes.hiddenPackets() == before + (hidden ? 1 : 0), "packet " + particle + ", hidden=" + hidden);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
