package top.iencand.translex.runelab;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.rune.SkyBlockRunes;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.UUID;

/** Exercise the actual client packet handlers in a temporary session without sending test packets. */
final class ImpactChecks {
    private static int nextId = 2_700_000;
    private final ArrayList<Entity> created = new ArrayList<>();
    private final Minecraft mc;
    private final SkyBlockRunes session;
    private final Method refresh;
    private final ItemStack blade, spare;

    private ImpactChecks(Minecraft mc, ItemStack blade, ItemStack spare) throws ReflectiveOperationException {
        this.mc = mc;
        this.blade = blade;
        this.spare = spare;
        var make = SkyBlockRunes.class.getDeclaredConstructor(ClientLevel.class);
        make.setAccessible(true);
        session = make.newInstance(mc.level);
        refresh = SkyBlockRunes.class.getDeclaredMethod("refresh", ModConfig.RuneSettings.class, Player.class);
        refresh.setAccessible(true);
    }

    static void check(Minecraft mc, ItemStack blade, ItemStack spare) {
        try {
            var current = SkyBlockRunes.class.getDeclaredField("session");
            current.setAccessible(true);
            var saved = current.get(null);
            var start = mc.player.position();
            var original = mc.player.getMainHandItem();
            var test = new ImpactChecks(mc, blade, spare);
            current.set(null, test.session);
            try {
                test.run();
            } finally {
                current.set(null, saved);
                mc.player.setPos(start);
                mc.player.setItemSlot(EquipmentSlot.MAINHAND, original);
                for (var e : test.created) if (!e.isRemoved()) mc.level.removeEntity(e.getId(), Entity.RemovalReason.DISCARDED);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void run() throws ReflectiveOperationException {
        tick(1);
        var conn = mc.getConnection();
        UseItemCallback.EVENT.invoker().interact(mc.player, mc.level, InteractionHand.OFF_HAND);
        expect("uses", 0, "offhand");
        use(spare);
        expect("uses", 0, "unbound duplicate");
        use(blade);
        use(blade);
        expect("uses", 1, "same tick callbacks");
        bar();
        hurt(zombie(1));
        remove(zombie(2));
        var live = zombie(3);
        hurt(live);
        remove(live);
        tick(14);
        expect("played", 0, "empty cast, hurt only, raw despawn or uncorroborated live removal");

        use(blade);
        var a = zombie(2);
        var b = zombie(3);
        death(a);
        death(a);
        death(b);
        tick(1);
        expect("played", 0, "waiting for evidence");
        mc.player.setItemSlot(EquipmentSlot.MAINHAND, spare);
        summary();
        tick(1);
        expect("played", 2, "late personal confirmation, duplicate death, hotbar switch and two kills");
        tick(13);

        use(blade);
        var removed = zombie(3);
        hurt(removed);
        remove(removed);
        summary();
        tick(1);
        expect("played", 3, "hurt followed by removal and personal hit summary");
        tick(14);

        use(blade);
        bar();
        var far = zombie(15);
        death(far);
        var peer = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "LabPeer"));
        peer.setId(nextId++);
        peer.setPos(mc.player.position().add(20, 0, 0));
        mc.level.addEntity(peer);
        created.add(peer);
        var stolen = zombie(2);
        conn.handleDamageEvent(new ClientboundDamageEventPacket(stolen, mc.level.damageSources().playerAttack(peer)));
        death(stolen);
        tick(14);
        death(zombie(1));
        tick(1);
        expect("played", 3, "other killer, distance and timeout");

        use(blade);
        var landing = zombie(11);
        death(landing);
        mc.player.setPos(mc.player.position().add(0, 0, 9));
        SkyBlockRunes.positionCorrection(mc.level);
        tick(1);
        expect("played", 4, "death packet before teleport");
        tick(14);

        use(blade);
        var health = zombie(1);
        var dummy = new Zombie(mc.level);
        dummy.setHealth(0);
        conn.handleSetEntityData(new ClientboundSetEntityDataPacket(health.getId(), dummy.getEntityData().packDirty()));
        bar();
        tick(1);
        expect("played", 5, "metadata death without death event");
        tick(14);

        use(blade);
        bar();
        peer.setPos(mc.player.position());
        death(zombie(3));
        tick(14);
        expect("played", 5, "nearby player contests ambiguous source");
        System.out.println("RuneImpact checks passed: use, delayed evidence, duplicate, switch, multi-kill, removal, "
                + "foreign hit, expiry, teleport, health metadata, contested source");
    }

    private void tick(int count) throws ReflectiveOperationException {
        for (int i = 0; i < count; i++) refresh.invoke(session, ModConfig.runeSettings(), mc.player);
    }

    private void expect(String counter, int expected, String label) throws ReflectiveOperationException {
        var state = SkyBlockRunes.class.getDeclaredField("impact");
        state.setAccessible(true);
        var value = state.getType().getDeclaredField(counter);
        value.setAccessible(true);
        int actual = value.getInt(state.get(session));
        if (expected != actual) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }

    private void use(ItemStack item) {
        mc.player.setItemSlot(EquipmentSlot.MAINHAND, item.copy());
        UseItemCallback.EVENT.invoker().interact(mc.player, mc.level, InteractionHand.MAIN_HAND);
    }

    private Zombie zombie(int z) {
        var mob = new Zombie(mc.level);
        mob.setId(nextId++);
        mob.setPos(mc.player.position().add(0, 0, z));
        mob.setOldPosAndRot();
        mc.level.addEntity(mob);
        created.add(mob);
        return mob;
    }

    private void bar() {
        mc.getConnection().setActionBarText(new ClientboundSetActionBarTextPacket(Component.literal("-150 Mana (Wither Impact)")));
    }

    private void summary() {
        mc.getConnection().handleSystemChat(new ClientboundSystemChatPacket(
                Component.literal("Your Implosion hit 2 enemies for 1,234,567 damage."), false));
    }

    private void hurt(Zombie mob) {
        mc.getConnection().handleHurtAnimation(new ClientboundHurtAnimationPacket(mob));
    }

    private void death(Zombie mob) {
        mc.getConnection().handleEntityEvent(new ClientboundEntityEventPacket(mob, EntityEvent.DEATH));
    }

    private void remove(Zombie mob) {
        mc.getConnection().handleRemoveEntities(new ClientboundRemoveEntitiesPacket(mob.getId()));
    }
}
