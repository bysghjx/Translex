package top.iencand.translex.runelab;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.rune.RuneBindings;
import top.iencand.translex.client.rune.SkyBlockRunes;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static top.iencand.translex.runelab.RuneGameTest.runRuneCommand;

/** Synthetic server events passed to a real single-player client. No fixtures in the release JAR. */
final class WeaponLab {
    private static int nextId = 2_800_000;
    private final Minecraft mc;
    private final ItemStack sword = item(Items.IRON_SWORD, 1, "TRAINING_SWORD", null);
    private final ItemStack bow = item(Items.BOW, 2, "TERMINATOR", "FIRE_SPIRAL");
    private final ItemStack staff = item(Items.BLAZE_ROD, 3, "MIDAS_STAFF", null);
    private final ItemStack trident = item(Items.TRIDENT, 4, "TRAINING_SPEAR", null);
    private final ItemStack axe = item(Items.DIAMOND_AXE, 5, "THROWING_AXE", null);
    private final ItemStack spare = item(Items.IRON_SWORD, 6, "TRAINING_SWORD", null);
    private final List<Entity> created = new ArrayList<>();
    private RemotePlayer other;
    private Object session, tracker;
    private Method refresh;
    private int controls, expectedExact, expectedInferred;

    private static ItemStack item(Item type, int id, String key, String rune) {
        var stack = RuneGameTest.tagged(type, new UUID(55, id).toString(), rune);
        var tag = stack.get(DataComponents.CUSTOM_DATA).copyTag();
        tag.putString("id", key);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(key));
        return stack;
    }

    static void run(ClientGameTestContext game) {
        var lab = game.computeOnClient(WeaponLab::new);
        game.runOnClient(mc -> lab.bind());
        game.waitTicks(4);
        game.runOnClient(mc -> lab.regress());
        game.waitTicks(6);
        game.runOnClient(mc -> {
            lab.hold(lab.bow);
            check(runRuneCommand(mc, "look wardrobe weapon") == 1, "direct weapon tab");
        });
        game.waitFor(mc -> mc.gui.screen() != null && mc.gui.screen().getClass().getSimpleName().equals("RuneWardrobe"), 60);
        game.waitTicks(8);
        game.takeScreenshot("combat-wardrobe");
        game.runOnClient(mc -> {
            mc.gui.setScreen(null);
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(58);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            mc.player.setXRot(16);
        });
        game.waitTicks(6);
        for (String mode : List.of("duel", "arrow", "spell", "throw")) lab.scene(game, mode);
    }

    private WeaponLab(Minecraft mc) { this.mc = mc; }

    private void bind() {
        check(runRuneCommand(mc, "filter self bound") == 1, "selective mode");
        for (var weapon : List.of(sword, bow, staff, trident, axe)) {
            hold(weapon);
            String look = weapon == bow ? "heartsplosion" : weapon == staff ? "explosifall" :
                    weapon == trident ? "snow" : weapon == axe ? "music" : "explosifall";
            check(runRuneCommand(mc, "look set weapon " + look) == 1, "UUID save " + look);
            if (weapon == bow) {
                check(runRuneCommand(mc, "look set bow golden") == 1, "independent arrow trail");
                var items = RuneBindings.current();
                check(items.get("bow").runed() && !items.get("weapon").runed()
                        && !items.get("bow").key().equals(items.get("weapon").key()), "bow and kill separation");
            }
            if (weapon == sword) check(runRuneCommand(mc, "look add weapon meow_music") == 1, "two kill layers");
        }
        hold(sword);
        mc.player.setYRot(0);
        mc.player.setXRot(0);
    }

    private static Object get(Object target, String name) {
        try {
            var f = (target == null ? SkyBlockRunes.class : target.getClass()).getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (Exception e) { throw new AssertionError(name, e); }
    }

    private void regress() {
        Object saved = get(null, "session");
        try {
            var field = SkyBlockRunes.class.getDeclaredField("session");
            field.setAccessible(true);
            var ctor = SkyBlockRunes.class.getDeclaredConstructor(ClientLevel.class);
            ctor.setAccessible(true);
            session = ctor.newInstance(mc.level);
            tracker = get(session, "impact");
            refresh = SkyBlockRunes.class.getDeclaredMethod("refresh", ModConfig.RuneSettings.class, Player.class);
            refresh.setAccessible(true);
            field.set(null, session);
            try {
                tick(1);
                checks();
            } finally {
                field.set(null, saved);
                cleanup();
                hold(sword);
                mc.particleEngine.clearParticles();
            }
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    private void tick(int n) {
        try {
            for (int i = 0; i < n; i++) refresh.invoke(session, ModConfig.runeSettings(), mc.player);
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    private void checks() {
        var damage = mc.level.damageSources();
        var conn = mc.getConnection();
        other = peer(22, 0);
        var mob = spawn(0, 2);
        attack(mob);
        hold(staff);
        hit(mob, damage.playerAttack(mc.player));
        die(mob);
        die(mob);
        exact("melee switch and duplicate death", "meow_music");
        tick(25);

        hold(bow);
        use();
        hold(sword);
        var arrow = fire(new Arrow(EntityTypes.ARROW, mc.level), mc.player);
        tick(18);
        mob = spawn(0, 15);
        hit(mob, damage.arrow(arrow, mc.player));
        die(mob);
        exact("delayed shot after switch before spawn", "heartsplosion");
        tick(3);

        // Simulate a burst without owner fields in the spawn packets. Keep the original cast
        // identity, then prove that an explicit self cause still attributes each arrow.
        hold(bow);
        use();
        var ownerless = fireOwnerless(3, 0);
        hold(spare);
        for (int i = 0; i < ownerless.size(); i++) {
            mob = spawn(0, 5 + i * 2);
            hit(mob, damage.arrow(ownerless.get(i), mc.player));
            die(mob);
            exact("ownerless Terminator arrow " + i, "heartsplosion");
        }
        tick(24);

        // Without a usable damage cause, infer only after a local arrow crosses the
        // aligned target and hurt, death, and the player's Combat XP arrive.
        hold(bow);
        use();
        var inferredArrows = fireOwnerless(3, 0);
        hold(spare);
        for (int i = 0; i < inferredArrows.size(); i++) {
            mob = spawn(0, 5 + i * 2);
            cross(inferredArrows.get(i), mob);
            if (i == 0) hurt(mob);
            else {
                var shot = inferredArrows.get(i);
                var type = new ClientboundDamageEventPacket(mob, damage.arrow(shot, mc.player)).sourceType();
                conn.handleDamageEvent(new ClientboundDamageEventPacket(mob.getId(), type,
                        i == 1 ? -1 : shot.getId(), shot.getId(), Optional.empty()));
            }
            die(mob);
            xp();
            tick(2);
            expectedInferred++;
            same("ownerless Terminator inferred arrow " + i);
        }
        tick(24);

        // Explicitly reject an unknown nonzero owner and an unrelated incoming cause.
        hold(bow);
        use();
        var unresolved = fireOwnerless(1, 98_765_432).getFirst();
        hold(spare);
        mob = spawn(0, 5);
        hit(mob, damage.arrow(unresolved, mc.player));
        die(mob);
        tick(3);
        control("unresolved real ID cannot become an anonymous arrow");
        tick(24);

        for (int mode = 0; mode < 6; mode++) {
            hold(bow);
            if (mode == 5) other.setPos(mc.player.position().add(.3, 0, 0));
            use();
            var candidate = fireOwnerless(1, 0).getFirst();
            other.setPos(mc.player.position().add(20, 0, 0));
            hold(spare);
            mob = spawn(0, 11 + mode * 3);
            cross(candidate, mob);
            if (mode == 0) hit(mob, damage.arrow(candidate, other));
            else if (mode == 5) hit(mob, damage.arrow(candidate, mc.player));
            else if (mode != 1) hurt(mob);
            die(mob);
            if (mode != 2) xp();
            if (mode == 3) candidate.setOwner(other);
            if (mode == 4) hit(mob, damage.playerAttack(other));
            tick(3);
            control("foreign cause, missing hurt/XP, late owner, steal or neighboring archer " + mode);
            candidate.discard();
            tick(24);
        }

        hold(bow);
        SkyBlockRunes.shortbowAttack(mc);
        var leftClick = fireOwnerless(1, 0).getFirst();
        hold(sword);
        mob = spawn(1, 7);
        hit(mob, damage.arrow(leftClick, mc.player));
        die(mob);
        die(mob);
        exact("shortbow left click and duplicate death", "heartsplosion");
        tick(24);
        var arrowType = new ClientboundDamageEventPacket(mob, damage.arrow(leftClick, mc.player)).sourceType();
        for (int mode = 0; mode < 4; mode++) {
            hold(bow);
            if (mode != 3) use();
            hold(sword);
            mob = spawn(0, mode == 2 ? -8 : 8);
            conn.handleDamageEvent(new ClientboundDamageEventPacket(mob.getId(), arrowType, mc.player.getId(),
                    mode == 1 ? mc.player.getId() : -1, Optional.empty()));
            die(mob);
            if (mode < 2) exact("explicit local archer without arrow entity " + mode, "heartsplosion");
            else control("no arrow and no matching action " + mode);
            tick(24);
        }
        System.out.println("TerminatorLab passed: three explicit arrows, three inferred, left click, missing projectile, conflicting and absent owners");

        hold(bow);
        var uncast = fireOwnerless(1, 0).getFirst();
        hold(spare);
        mob = spawn(0, 5);
        hit(mob, damage.arrow(uncast, mc.player));
        die(mob);
        tick(3);
        control("ownerless arrow without bow use");
        tick(24);

        hold(trident);
        use();
        var thrown = fire(new ThrownTrident(EntityTypes.TRIDENT, mc.level), mc.player);
        hold(spare);
        mob = spawn(2, 9);
        var packet = new ClientboundDamageEventPacket(mob, damage.trident(thrown, mc.player));
        conn.handleRemoveEntities(new ClientboundRemoveEntitiesPacket(thrown.getId()));
        tick(1);
        conn.handleDamageEvent(packet);
        die(mob);
        exact("projectile removed just before hit", "snow");
        tick(25);

        hold(axe);
        mob = spawn(0, 2);
        attack(mob);
        hit(mob, damage.playerAttack(mc.player));
        die(mob);
        exact("combat axe", "music");
        tick(24);

        hold(staff);
        use();
        hold(sword);
        mob = spawn(0, 10);
        hit(mob, damage.indirectMagic(mc.player, mc.player));
        die(mob);
        exact("server-owned magic after swap", "explosifall");
        check(!bursts().contains("meow_music"), "do not borrow sword layers");
        tick(24);

        hold(staff);
        use();
        var a = spawn(1, 9);
        var b = spawn(-1, 9);
        hurt(a);
        hurt(b);
        die(a);
        die(b);
        hold(spare);
        tick(1);
        same("no evidence yet");
        summary(2);
        tick(1);
        expectedInferred += 2;
        same("two delayed spell kills");
        tick(24);

        hold(sword);
        mob = spawn(0, 2);
        attack(mob);
        hurt(mob);
        die(mob);
        xp();
        tick(2);
        expectedInferred++;
        same("personal targeted melee with XP");
        tick(24);

        hold(bow);
        use();
        var swept = fire(new Arrow(EntityTypes.ARROW, mc.level), mc.player);
        mob = spawn(0, 10);
        swept.setPos(mob.position().add(0, .95, -1));
        swept.setOldPosAndRot();
        swept.setPos(mob.position().add(0, .95, 1));
        hurt(mob);
        die(mob);
        xp();
        tick(2);
        expectedInferred++;
        same("owned projectile crossing, hurt, death and XP");
        swept.discard();
        tick(25);

        hold(sword);
        mob = spawn(0, 2);
        attack(mob);
        die(mob);
        tick(6);
        control("swing plus anonymous death");
        mob = spawn(0, 2);
        attack(mob);
        hit(mob, damage.playerAttack(mc.player));
        hit(mob, damage.playerAttack(other));
        die(mob);
        tick(1);
        control("late foreign melee, no gear on attacker");

        hold(staff);
        use();
        mob = spawn(0, 4);
        hurt(mob);
        die(mob);
        summary(1);
        hit(mob, damage.playerAttack(other));
        tick(2);
        control("foreign packet after death before local playback");
        tick(24);

        use();
        mob = spawn(0, 6);
        hurt(mob);
        summary(1);
        var raw = new ClientboundDamageEventPacket(mob, damage.playerAttack(other));
        conn.handleDamageEvent(new ClientboundDamageEventPacket(mob.getId(), raw.sourceType(), 98_765_432, -1, Optional.empty()));
        die(mob);
        tick(3);
        control("unresolved positive cause ID");
        tick(24);

        use();
        mob = spawn(0, 4);
        var enemyArrow = fire(new Arrow(EntityTypes.ARROW, mc.level), other);
        hit(mob, damage.arrow(enemyArrow, other));
        summary(1);
        die(mob);
        tick(2);
        control("foreign ranged hit from a distant player");
        tick(24);

        use();
        mob = spawn(0, 5);
        hurt(mob);
        summary(1);
        die(mob);
        tick(1);
        var crossfire = fire(new Arrow(EntityTypes.ARROW, mc.level), other);
        crossfire.setPos(mob.position().add(-1.3, 1, 0));
        crossfire.setOldPosAndRot();
        crossfire.setPos(mob.position().add(1.3, 1, 0));
        tick(3);
        control("remote projectile crosses target after anonymous death");
        crossfire.discard();
        tick(24);

        use();
        mob = spawn(0, 4);
        hurt(mob);
        summary(1);
        hit(mob, damage.fall());
        die(mob);
        tick(2);
        control("environmental finishing damage");
        tick(24);

        use();
        mob = spawn(0, 8);
        hurt(mob);
        die(mob);
        xp();
        tick(5);
        control("combat XP alone");
        tick(24);

        use();
        mob = spawn(8, 3);
        hurt(mob);
        die(mob);
        summary(1);
        tick(2);
        control("unrelated death off the cast axis");
        tick(24);

        use();
        mob = spawn(0, 5);
        hurt(mob);
        die(mob);
        summary(1);
        other.setPos(mob.position().add(1, 0, 0));
        tick(2);
        control("competing player");
        other.setPos(mc.player.position().add(20, 0, 0));
        tick(24);

        use();
        mob = spawn(0, 4);
        hurt(mob);
        summary(1);
        tick(24);
        die(mob);
        tick(2);
        control("injury only then late death");

        // 高延迟近战砍怪（无 Combat XP，队友在 4.5 格外，延迟 7 刻后才收到伤害与死亡）
        hold(sword);
        mob = spawn(0, 2);
        other.setPos(mob.position().add(4.5, 0, 0));
        attack(mob);
        tick(7);
        hurt(mob);
        die(mob);
        tick(2);
        expectedInferred++;
        same("high-latency melee without Combat XP and teammate 4.5 blocks away");
        other.setPos(mc.player.position().add(20, 0, 0));
        tick(24);

        // 近战收到匿名 PLAYER_ATTACK 伤害包（cause=-1）与一刀秒杀直接移除
        hold(sword);
        mob = spawn(0, 2);
        attack(mob);
        var meleeType = new ClientboundDamageEventPacket(mob, damage.playerAttack(mc.player)).sourceType();
        conn.handleDamageEvent(new ClientboundDamageEventPacket(mob.getId(), meleeType, -1, -1, Optional.empty()));
        conn.handleRemoveEntities(new ClientboundRemoveEntitiesPacket(mob.getId()));
        tick(2);
        expectedInferred++;
        same("anonymous player_attack and one-shot removal");
        tick(24);

        // 地牢 Mage Beam：主手持剑左键对空，击中 16 格准星线上的怪（无 Combat XP）
        hold(sword);
        mc.hitResult = net.minecraft.world.phys.BlockHitResult.miss(mc.player.getEyePosition(),
                net.minecraft.core.Direction.SOUTH, mc.player.blockPosition());
        SkyBlockRunes.shortbowAttack(mc);
        mob = spawn(0, 16);
        hurt(mob);
        die(mob);
        tick(2);
        expectedInferred++;
        same("dungeon Mage Beam ranged left-click kill");
        tick(24);

        // 地牢人形怪（UUID version 2，如 Shadow Assassin / Lost Adventurer）可被 Beam 命中且不互相干扰
        hold(sword);
        UUID npcId = UUID.fromString("12345678-1234-2234-8234-1234567890ab");
        var npc = new RemotePlayer(mc.level, new GameProfile(npcId, "ShadowAssassin"));
        npc.setId(nextId++);
        npc.setPos(mc.player.position().add(0, 0, 10));
        npc.setOldPosAndRot();
        mc.level.addEntity(npc);
        created.add(npc);
        SkyBlockRunes.shortbowAttack(mc);
        conn.handleHurtAnimation(new ClientboundHurtAnimationPacket(npc));
        conn.handleEntityEvent(new ClientboundEntityEventPacket(npc, EntityEvent.DEATH));
        tick(2);
        expectedInferred++;
        same("dungeon humanoid NPC (UUID v2) killed by Mage Beam");
        tick(24);

        // Beam 防误播反例：侧方偏离光束线的怪 / 只有死亡无受伤 / 2 格内贴脸队友抢怪
        hold(sword);
        SkyBlockRunes.shortbowAttack(mc);
        mob = spawn(6, 12);
        hurt(mob);
        die(mob);
        tick(2);
        control("off-axis mob ignored by Mage Beam");
        tick(24);

        hold(sword);
        SkyBlockRunes.shortbowAttack(mc);
        mob = spawn(0, 12);
        die(mob);
        tick(2);
        control("Mage Beam target without hurt ignored");
        tick(24);

        hold(sword);
        SkyBlockRunes.shortbowAttack(mc);
        mob = spawn(0, 12);
        other.setPos(mob.position().add(1.5, 0, 0));
        hurt(mob);
        die(mob);
        tick(2);
        control("Mage Beam contested by adjacent teammate");
        other.setPos(mc.player.position().add(20, 0, 0));
        tick(24);

        hold(spare);
        mob = spawn(0, 2);
        attack(mob);
        hit(mob, damage.playerAttack(mc.player));
        die(mob);
        tick(1);
        control("same name, different UUID");
        check(((List<?>)get(session, "kills")).isEmpty(), "no server filtering inferred from local kills");
        System.out.println("WeaponLab checked attributed=" + expectedExact + " inferred=" + expectedInferred
                + " controls=" + controls + " including unknown, late, remote, competing and environmental sources");
    }

    private String bursts() { return get(get(session, "local"), "bursts").toString(); }

    private void exact(String label, String style) {
        expectedExact++;
        same(label);
        check(bursts().contains("look=" + style), label + " " + bursts());
    }
    private void control(String label) { same(label); controls++; }
    private void same(String label) {
        int exact = (int)get(tracker, "attributed"), inferred = (int)get(tracker, "played");
        check(exact == expectedExact && inferred == expectedInferred, label + " expected " + expectedExact + "/" +
                expectedInferred + " got " + exact + "/" + inferred);
    }
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    private void cleanup() {
        for (var e : created) if (!e.isRemoved()) mc.level.removeEntity(e.getId(), Entity.RemovalReason.DISCARDED);
        created.clear();
    }
    private <T extends Entity> T place(T entity, Vec3 pos) {
        entity.setId(nextId++);
        entity.setPos(pos);
        entity.setNoGravity(true);
        entity.setOldPosAndRot();
        mc.level.addEntity(entity);
        created.add(entity);
        return entity;
    }
    private Zombie spawn(double x, double z) {
        var mob = new Zombie(mc.level);
        mob.setYRot(180);
        mob.setYHeadRot(180);
        return place(mob, mc.player.position().add(x, 0, z));
    }
    private RemotePlayer peer(double x, double z) {
        var p = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "LabPeer"));
        p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STONE_SWORD));
        p.setYRot(180);
        p.setYHeadRot(180);
        return place(p, mc.player.position().add(x, 0, z));
    }
    private <P extends Projectile> P fire(P shot, Player owner) {
        shot.setOwner(owner);
        shot.setDeltaMovement(0, 0, 1);
        return place(shot, owner.getEyePosition());
    }
    private List<Arrow> fireOwnerless(int count, int ownerData) {
        var arrows = new ArrayList<Arrow>();
        var eye = mc.player.getEyePosition();
        for (int i = 0; i < count; i++) {
            int id = nextId++;
            var packet = new ClientboundAddEntityPacket(id, UUID.randomUUID(), eye.x, eye.y - .1,
                    eye.z, 0, 0, EntityTypes.ARROW, ownerData, new Vec3((i - 1) * .12, 0, 1), 0);
            mc.getConnection().handleAddEntity(packet);
            var entity = mc.level.getEntity(id);
            check(entity instanceof Arrow, "ownerless arrow packet spawn " + id);
            created.add(entity);
            arrows.add((Arrow) entity);
        }
        return arrows;
    }
    private void cross(Arrow arrow, Zombie mob) {
        arrow.setPos(mob.position().add(0, .95, -1));
        arrow.setOldPosAndRot();
        arrow.setPos(mob.position().add(0, .95, 1));
    }
    private void hold(ItemStack stack) { mc.player.setItemSlot(EquipmentSlot.MAINHAND, stack.copy()); }
    private void use() { UseItemCallback.EVENT.invoker().interact(mc.player, mc.level, InteractionHand.MAIN_HAND); }
    private void attack(Zombie mob) {
        AttackEntityCallback.EVENT.invoker().interact(mc.player, mc.level, InteractionHand.MAIN_HAND, mob, null);
    }
    private void hit(Zombie mob, DamageSource source) {
        mc.getConnection().handleDamageEvent(new ClientboundDamageEventPacket(mob, source));
    }
    private void die(Zombie mob) { mc.getConnection().handleEntityEvent(new ClientboundEntityEventPacket(mob, EntityEvent.DEATH)); }
    private void hurt(Zombie mob) { mc.getConnection().handleHurtAnimation(new ClientboundHurtAnimationPacket(mob)); }
    private void xp() { mc.getConnection().setActionBarText(new ClientboundSetActionBarTextPacket(Component.literal("+8 Combat (20%)"))); }
    private void summary(int count) {
        mc.getConnection().handleSystemChat(new ClientboundSystemChatPacket(Component.literal("Your Molten Wave hit "
                + count + (count == 1 ? " enemy" : " enemies") + " for 1,234,567 damage."), false));
    }

    private void scene(ClientGameTestContext game, String mode) {
        boolean duel = mode.equals("duel"), spell = mode.equals("spell"), arrow = mode.equals("arrow");
        var mobs = game.computeOnClient(client -> {
            cleanup();
            mc.particleEngine.clearParticles();
            hold(duel ? sword : spell ? staff : arrow ? bow : trident);
            mc.player.setXRot(spell ? 7 : 16);
            if (duel) other = peer(-3.25, 3.6);
            if (duel || spell) return List.of(spawn(1.5, 3), spawn(-1.5, 3));
            return List.of(spawn(1.65, 5.8));
        });
        game.waitTicks(4);
        tracker = get(get(null, "session"), "impact");
        int before = (int)get(tracker, "attributed") + (int)get(tracker, "played");
        var times = new ArrayList<Integer>();
        var shot = new Projectile[1];
        int start = game.computeOnClient(client -> mc.player.tickCount);
        for (int i = 0; i < 42; i++) {
            int elapsed = game.computeOnClient(client -> mc.player.tickCount - start);
            if (!times.isEmpty() && elapsed <= times.getLast()) {
                game.waitTicks(1);
                elapsed = game.computeOnClient(client -> mc.player.tickCount - start);
            }
            times.add(elapsed);
            if (i == 7) game.runOnClient(client -> {
                if (duel) {
                    attack(mobs.getFirst());
                    mc.player.swing(InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
                } else {
                    use();
                    if (!spell) {
                        shot[0] = arrow ? fireOwnerless(1, 0).getFirst()
                                : fire(new ThrownTrident(EntityTypes.TRIDENT, mc.level), mc.player);
                        shot[0].setDeltaMovement(.21, -.08, .73);
                    }
                }
            });
            if (i == 10 && !duel) game.runOnClient(client -> hold(sword));
            if (i == (duel ? 9 : 15)) game.runOnClient(client -> {
                var source = mc.level.damageSources();
                Zombie first = mobs.getFirst();
                if (duel) {
                    hit(first, source.playerAttack(mc.player));
                    var second = mobs.getLast();
                    hit(second, source.playerAttack(mc.player));
                    hit(second, source.playerAttack(other));
                    die(second);
                } else if (spell) {
                    hurt(first);
                    hurt(mobs.getLast());
                    die(mobs.getLast());
                    summary(2);
                } else {
                    hit(first, arrow ? source.arrow((Arrow)shot[0], mc.player) : source.trident(shot[0], mc.player));
                    mc.level.removeEntity(shot[0].getId(), Entity.RemovalReason.DISCARDED);
                }
                die(first);
            });
            game.takeScreenshot(mode + "-" + i);
        }
        int delta = game.computeOnClient(client -> (int)get(tracker, "attributed") + (int)get(tracker, "played")) - before;
        check(delta == (spell ? 2 : 1), "scene " + mode + " count " + delta);
        try {
            Files.writeString(FabricLoader.getInstance().getGameDir().resolve(mode + "-times.json"), times.toString());
        } catch (java.io.IOException e) { throw new AssertionError(e); }
        System.out.println("WeaponLab demo " + mode + " localEffects=" + delta);
        game.runOnClient(client -> cleanup());
    }
}
