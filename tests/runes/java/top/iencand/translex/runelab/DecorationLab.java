package top.iencand.translex.runelab;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.rune.SkyBlockRunes;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.UUID;

import static net.minecraft.core.particles.ParticleTypes.*;

/**
 * 综合回归：覆盖通用装饰载体（ItemEntity / BlockDisplay / FallingBlock / 矩阵位移 / 头颅）、
 * 短归属防闪烁记忆、同刻缓存防粘滞、多人竞态保守放行以及 Wiki 补齐的粒子类型。
 */
public final class DecorationLab {
    private static int nextId = 1_960_000;

    private DecorationLab() {}

    public static void run(ClientGameTestContext game) {
        UUID chestId = UUID.fromString("d3c01200-0000-4000-8000-000000000001");
        UUID helmetId = UUID.fromString("d3c01200-0000-4000-8000-000000000002");
        UUID bowId = UUID.fromString("d3c01200-0000-4000-8000-000000000003");
        UUID swordId = UUID.fromString("d3c01200-0000-4000-8000-000000000004");
        UUID axeId = UUID.fromString("d3c01200-0000-4000-8000-000000000005");

        // 1. SUPER_PUMPKIN + SPELLBOUND：验证 BlockDisplay、非物理 ItemEntity、同刻缓存、停顿防闪烁与脱装立即恢复
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.CHEST, RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, chestId.toString(), "SUPER_PUMPKIN"));
            mc.player.setItemSlot(EquipmentSlot.HEAD, RuneGameTest.tagged(Items.DIAMOND_HELMET, helmetId.toString(), "SPELLBOUND"));
            check(RuneGameTest.runRuneCommand(mc, "look set chest off") == 1, "disable local chest");
            check(RuneGameTest.runRuneCommand(mc, "look set helmet off") == 1, "disable local helmet");
            check(RuneGameTest.runRuneCommand(mc, "filter self all") == 1, "enable hide self");
        });
        game.waitTicks(6);

        var pausedRef = new Display.ItemDisplay[1];
        game.runOnClient(mc -> {
            Vec3 at = mc.player.position();
            // Wiki 补齐的 SPELLBOUND FIREWORK 粒子
            check(packet(mc, FIREWORK, at.add(0, 2.2, 0)), "SPELLBOUND firework hidden");
            check(!packet(mc, CRIT, at.add(0, 2.2, 0)), "CRIT always preserved");

            // 移动中的南瓜 BlockDisplay
            var pumpkinBlock = blockDisplay(mc, at.add(0.4, 1.4, 0), Blocks.CARVED_PUMPKIN.defaultBlockState());
            pumpkinBlock.setOldPosAndRot();
            pumpkinBlock.setPos(at.add(0.42, 1.44, 0));
            check(SkyBlockRunes.hideEntity(pumpkinBlock), "SUPER_PUMPKIN moving block display hidden");
            // 同刻二次查询走缓存且结果一致
            check(SkyBlockRunes.hideEntity(pumpkinBlock), "same-tick frame cache agrees");

            // 静态南瓜展示保留
            var staticPumpkin = blockDisplay(mc, at.add(0.4, 1.4, 0), Blocks.CARVED_PUMPKIN.defaultBlockState());
            check(!SkyBlockRunes.hideEntity(staticPumpkin), "static pumpkin block display kept");

            // 玩家抛出的普通南瓜掉落物保留，非物理不可拾取南瓜拦截
            var dropped = new ItemEntity(mc.level, at.x + 0.3, at.y + 1.2, at.z, new ItemStack(Items.CARVED_PUMPKIN));
            dropped.setOldPosAndRot();
            dropped.setPos(at.add(0.32, 1.15, 0));
            dropped.setDefaultPickUpDelay();
            check(!SkyBlockRunes.hideEntity(dropped), "ordinary gravity pumpkin drop visible");
            dropped.setNoGravity(true);
            dropped.setNeverPickUp();
            check(SkyBlockRunes.hideEntity(dropped), "nonphysical pumpkin decoration hidden");
            dropped.setOnGround(true);
            check(!SkyBlockRunes.hideEntity(dropped), "landed pumpkin always visible");

            // 准备一枚用于验证“短暂停顿不闪烁 + show self 立即恢复”的实体
            var pauseModel = itemDisplay(mc, at.add(0.5, 1.5, 0), Items.CARVED_PUMPKIN);
            pauseModel.setOldPosAndRot();
            pauseModel.setPos(at.add(0.54, 1.52, 0));
            check(SkyBlockRunes.hideEntity(pauseModel), "confirmed moving pumpkin hidden");
            pauseModel.setOldPosAndRot(); // 之后不再移动
            pausedRef[0] = pauseModel;

            // 同位置竞态玩家未开启隐藏时保守放行
            var peer = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "DecorPeer"));
            peer.setId(nextId++);
            peer.setPos(at);
            peer.setOldPosAndRot();
            peer.setItemSlot(EquipmentSlot.CHEST,
                    RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, UUID.randomUUID().toString(), "SUPER_PUMPKIN"));
            mc.level.addEntity(peer);
            try {
                var contested = itemDisplay(mc, at.add(0.2, 1.5, 0), Items.CARVED_PUMPKIN);
                contested.setOldPosAndRot();
                contested.setPos(at.add(0.22, 1.52, 0));
                check(!SkyBlockRunes.hideEntity(contested), "contested peer pumpkin stays visible");
            } finally {
                mc.level.removeEntity(peer.getId(), Entity.RemovalReason.DISCARDED);
            }
        });
        // 等待 4 刻（超过 2 刻位移宽限），验证短归属记忆防止停顿闪烁
        game.waitTicks(4);
        game.runOnClient(mc -> {
            check(SkyBlockRunes.hideEntity(pausedRef[0]), "remembered decoration stays hidden during brief pause");
            // 脱下胸甲当刻立即恢复显示（缓存不粘滞）
            var saved = mc.player.getItemBySlot(EquipmentSlot.CHEST);
            mc.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            check(!SkyBlockRunes.hideEntity(pausedRef[0]), "unequipping immediately restores remembered decoration");
            mc.player.setItemSlot(EquipmentSlot.CHEST, saved);
        });

        // 2. PEAFOWL（羽毛展示）+ PRIMAL_FEAR（FIREWORK）+ GRAND_LEAFING（贴地粒子 + 玫瑰展示）
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.CHEST, RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, chestId.toString(), "PEAFOWL"));
        });
        game.waitTicks(4);
        game.runOnClient(mc -> {
            Vec3 at = mc.player.position();
            var feather = itemDisplay(mc, at.add(0, 1.4, -0.5), Items.FEATHER);
            feather.setOldPosAndRot();
            feather.setPos(at.add(0.03, 1.44, -0.5));
            check(SkyBlockRunes.hideEntity(feather), "PEAFOWL moving feather display hidden");

            mc.player.setItemSlot(EquipmentSlot.CHEST, RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, chestId.toString(), "PRIMAL_FEAR"));
        });
        game.waitTicks(4);
        game.runOnClient(mc -> {
            Vec3 at = mc.player.position();
            check(packet(mc, FIREWORK, at.add(0.3, 1.2, 0)), "PRIMAL_FEAR firework hidden");
            mc.player.setItemSlot(EquipmentSlot.CHEST, RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, chestId.toString(), "GRAND_LEAFING"));
        });
        game.waitTicks(4);
        game.runOnClient(mc -> {
            Vec3 at = mc.player.position();
            check(packet(mc, CHERRY_LEAVES, at.add(0.4, -0.05, 0.2)), "GRAND_LEAFING ground-level leaf hidden");
            var rose = blockDisplay(mc, at.add(0.5, 0.1, 0), Blocks.ROSE_BUSH.defaultBlockState());
            rose.setOldPosAndRot();
            rose.setPos(at.add(0.54, 0.12, 0.03));
            check(SkyBlockRunes.hideEntity(rose), "GRAND_LEAFING rose bush block display hidden");
        });

        // 3. GOLDEN 弓：飞箭轨迹旁的受重力不可拾取金锭假掉落物 vs 有主真掉落物
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, RuneGameTest.tagged(Items.BOW, bowId.toString(), "GOLDEN"));
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            Vec3 eye = mc.player.getEyePosition();
            var arrow = new Arrow(EntityTypes.ARROW, mc.level);
            arrow.setId(nextId++);
            arrow.setOwner(mc.player);
            arrow.setPos(eye);
            arrow.setOldPosAndRot();
            arrow.setDeltaMovement(0, 0, 2.4);
            mc.level.addEntity(arrow);
            arrow.setPos(eye.add(0, 0, 2.4));

            Vec3 at = eye.add(0, 0, 1.2);
            var fakeGold = new ItemEntity(mc.level, at.x, at.y, at.z, new ItemStack(Items.GOLD_INGOT));
            fakeGold.setOldPosAndRot();
            fakeGold.setDeltaMovement(0, -0.15, 0);
            fakeGold.setNeverPickUp();
            check(SkyBlockRunes.hideEntity(fakeGold), "GOLDEN bow falling cosmetic gold hidden");

            var realGold = new ItemEntity(mc.level, at.x, at.y, at.z, new ItemStack(Items.GOLD_INGOT));
            realGold.setOldPosAndRot();
            realGold.setDeltaMovement(0, -0.15, 0);
            realGold.setThrower(mc.player);
            realGold.setDefaultPickUpDelay();
            check(!SkyBlockRunes.hideEntity(realGold), "player-thrown gold with owner stays visible");

            mc.level.removeEntity(arrow.getId(), Entity.RemovalReason.DISCARDED);
        });

        // 4. JERRY 击杀：击杀点喷出的不可拾取村民刷怪蛋假掉落物
        var zombieRef = new Zombie[1];
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, RuneGameTest.tagged(Items.DIAMOND_SWORD, swordId.toString(), "JERRY"));
            var zombie = new Zombie(EntityTypes.ZOMBIE, mc.level);
            zombie.setId(nextId++);
            zombie.setPos(mc.player.position().add(0, 0, 2.4));
            zombie.setOldPosAndRot();
            mc.level.addEntity(zombie);
            zombieRef[0] = zombie;
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            var zombie = zombieRef[0];
            var dmgType = mc.level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.DAMAGE_TYPE)
                    .getOrThrow(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK);
            SkyBlockRunes.onDamage(mc.level, new net.minecraft.network.protocol.game.ClientboundDamageEventPacket(
                    zombie.getId(), dmgType, mc.player.getId(), mc.player.getId(), java.util.Optional.empty()));
            SkyBlockRunes.onDeath(mc.level, zombie);

            Vec3 center = zombie.getBoundingBox().getCenter();
            var egg = new ItemEntity(mc.level, center.x, center.y, center.z, new ItemStack(Items.VILLAGER_SPAWN_EGG));
            egg.setOldPosAndRot();
            egg.setDeltaMovement(0.08, 0.25, 0.05);
            egg.setNeverPickUp();
            check(SkyBlockRunes.hideEntity(egg), "JERRY kill villager spawn egg hidden");
            egg.setOnGround(true);
            check(!SkyBlockRunes.hideEntity(egg), "landed villager spawn egg stays visible");
            mc.level.removeEntity(zombie.getId(), Entity.RemovalReason.DISCARDED);
        });

        // 5. AXE_SHATTER（飞散原木 FallingBlockEntity）+ AXE_SOUL_SLICE（飞斧蓝头颅）
        var axeCarrier = new Display.ItemDisplay[1];
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, RuneGameTest.tagged(Items.DIAMOND_AXE, axeId.toString(), "AXE_SHATTER"));
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            var thrown = itemDisplay(mc, mc.player.getEyePosition().add(0, 0, 0.6), Items.DIAMOND_AXE);
            mc.level.addEntity(thrown);
            axeCarrier[0] = thrown;
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            var thrown = axeCarrier[0];
            thrown.setOldPosAndRot();
            thrown.setPos(thrown.position().add(0, 0, 1.2));
            Vec3 mid = thrown.position().add(0, 0, -0.5);
            var logBlock = blockDisplay(mc, mid, Blocks.OAK_LOG.defaultBlockState());
            logBlock.setOldPosAndRot();
            logBlock.setPos(mid.add(0.1, 0.15, 0));
            check(SkyBlockRunes.hideEntity(logBlock), "AXE_SHATTER flying log block hidden");
            mc.level.removeEntity(thrown.getId(), Entity.RemovalReason.DISCARDED);

            mc.player.setItemSlot(EquipmentSlot.MAINHAND, RuneGameTest.tagged(Items.DIAMOND_AXE, axeId.toString(), "AXE_SOUL_SLICE"));
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            var thrown = itemDisplay(mc, mc.player.getEyePosition().add(0, 0, 0.6), Items.DIAMOND_AXE);
            mc.level.addEntity(thrown);
            axeCarrier[0] = thrown;
        });
        game.waitTicks(2);
        game.runOnClient(mc -> {
            var thrown = axeCarrier[0];
            thrown.setOldPosAndRot();
            thrown.setPos(thrown.position().add(0, 0, 1.2));
            Vec3 mid = thrown.position().add(0, 0, -0.5);
            var skullStand = new ArmorStand(EntityTypes.ARMOR_STAND, mc.level);
            skullStand.setId(nextId++);
            skullStand.setInvisible(true);
            skullStand.setNoGravity(true);
            setMarker(skullStand);
            skullStand.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.PLAYER_HEAD));
            skullStand.setPos(mid);
            skullStand.setOldPosAndRot();
            skullStand.setPos(mid.add(0.08, 0.12, 0.05));
            check(SkyBlockRunes.hideEntity(skullStand), "AXE_SOUL_SLICE orbiting skull hidden");
            mc.level.removeEntity(thrown.getId(), Entity.RemovalReason.DISCARDED);
        });

        System.out.println("DecorationLab controls passed: block/item/falling/skull carriers, pause memory, cache invalidation, peer veto");
        demo(game, chestId);
    }

    /** 录制 18 帧 Super Pumpkin 实景对照：旋转南瓜方块 + 羽毛/火焰粒子，右下角静态南瓜摆设保持可见。 */
    private static void demo(ClientGameTestContext game, UUID chestId) {
        game.runOnClient(mc -> {
            mc.player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            mc.player.setItemSlot(EquipmentSlot.CHEST,
                    RuneGameTest.tagged(Items.DIAMOND_CHESTPLATE, chestId.toString(), "SUPER_PUMPKIN"));
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            mc.options.fov().set(52);
            mc.player.setYRot(0);
            mc.player.setXRot(-10);
            mc.player.setYHeadRot(0);
            check(RuneGameTest.runRuneCommand(mc, "filter self show") == 1, "show self for demo");
        });
        game.waitTicks(5);

        var props = new ArrayList<Entity>();
        game.runOnClient(mc -> {
            Vec3 origin = mc.player.position();
            for (int i = 0; i < 6; i++) {
                var pumpkin = itemDisplay(mc, origin.add(0.4, 1.35, 0),
                        i % 2 == 0 ? Items.CARVED_PUMPKIN : Items.PUMPKIN);
                mc.level.addEntity(pumpkin);
                props.add(pumpkin);
            }
            // 右下角静态南瓜摆设（必须全程可见）
            var staticProp = itemDisplay(mc, origin.add(1.45, 0.42, 0.1), Items.CARVED_PUMPKIN);
            mc.level.addEntity(staticProp);
            props.add(staticProp);
        });

        for (int mode = 0; mode < 2; mode++) {
            final boolean hide = mode == 1;
            if (hide) {
                game.runOnClient(mc -> check(RuneGameTest.runRuneCommand(mc, "filter self all") == 1, "enable hide self"));
                game.waitTicks(3);
            }
            game.runOnClient(mc -> mc.particleEngine.clearParticles());
            String name = hide ? "hidden" : "visible";
            var times = new ArrayList<Integer>();
            int start = game.computeOnClient(mc -> mc.player.tickCount);
            for (int i = 0; i < 18; i++) {
                int time = game.computeOnClient(mc -> mc.player.tickCount - start);
                if (!times.isEmpty() && time <= times.getLast()) {
                    game.waitTicks(1);
                    time = game.computeOnClient(mc -> mc.player.tickCount - start);
                }
                times.add(time);
                double phase = i * 0.14;
                game.runOnClient(mc -> {
                    Vec3 origin = mc.player.position();
                    for (int j = 0; j < 6; j++) {
                        var pumpkin = props.get(j);
                        double angle = j * Math.PI * 2 / 6 + phase;
                        double height = 1.25 + 0.65 * Math.sin(phase * 1.4 + j);
                        pumpkin.setOldPosAndRot();
                        pumpkin.setPos(origin.add(1.05 * Math.cos(angle), height, 0.65 * Math.sin(angle)));
                        check(SkyBlockRunes.hideEntity(pumpkin) == hide, "pumpkin display mode " + hide + " idx " + j);
                        check(packet(mc, FLAME, origin.add(0.85 * Math.sin(angle), 0.15 + 0.12 * (j % 3), 0.65 * Math.cos(angle))) == hide,
                                "pumpkin flame mode " + hide);
                    }
                    check(!SkyBlockRunes.hideEntity(props.getLast()), "static pumpkin prop kept visible");
                });
                game.takeScreenshot(name + "-" + i);
            }
            try {
                java.nio.file.Files.writeString(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir()
                        .resolve(name + "-times.json"), times.toString());
            } catch (java.io.IOException e) { throw new AssertionError(e); }
            System.out.println("DecorationLab demo " + name + " modelChecks=108 flames=108 staticKept=18");
            if (mode == 0) {
                game.runOnClient(mc -> {
                    for (int j = 0; j < 6; j++) {
                        var old = props.get(j);
                        var next = itemDisplay(mc, mc.player.position().add(0.4, 1.35, 0),
                                j % 2 == 0 ? Items.CARVED_PUMPKIN : Items.PUMPKIN);
                        mc.level.removeEntity(old.getId(), Entity.RemovalReason.DISCARDED);
                        mc.level.addEntity(next);
                        props.set(j, next);
                    }
                });
            }
        }
        game.runOnClient(mc -> {
            for (var prop : props) mc.level.removeEntity(prop.getId(), Entity.RemovalReason.DISCARDED);
        });
        game.waitTicks(4);
    }

    private static Display.ItemDisplay itemDisplay(Minecraft mc, Vec3 at, Item item) {
        var display = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, mc.level);
        display.setId(nextId++);
        display.setPos(at);
        display.setOldPosAndRot();
        display.getSlot(0).set(new ItemStack(item));
        return display;
    }

    private static Display.BlockDisplay blockDisplay(Minecraft mc, Vec3 at, BlockState state) {
        try {
            var block = new Display.BlockDisplay(EntityTypes.BLOCK_DISPLAY, mc.level);
            block.setId(nextId++);
            Method setState = Display.BlockDisplay.class.getDeclaredMethod("setBlockState", BlockState.class);
            setState.setAccessible(true);
            setState.invoke(block, state);
            block.tick();
            block.setPos(at);
            block.setOldPosAndRot();
            return block;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void setMarker(ArmorStand stand) {
        try {
            Method m = ArmorStand.class.getDeclaredMethod("setMarker", boolean.class);
            m.setAccessible(true);
            m.invoke(stand, true);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static boolean packet(Minecraft mc, ParticleOptions particle, Vec3 at) {
        long before = SkyBlockRunes.hiddenPackets();
        mc.getConnection().handleParticleEvent(new ClientboundLevelParticlesPacket(particle, false, false,
                at.x, at.y, at.z, 0, 0, 0, 0, 1));
        return SkyBlockRunes.hiddenPackets() != before;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
