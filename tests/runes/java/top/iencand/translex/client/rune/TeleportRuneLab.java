package top.iencand.translex.client.rune;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.config.ModConfig;

import java.lang.reflect.Method;
import java.util.UUID;

import static net.minecraft.core.particles.ParticleTypes.END_ROD;

/** Synthetic packet ordering in the single-player rune lab. No teleport acknowledgements are sent. */
public final class TeleportRuneLab {
    private static final int[] COLORS = {0xff0000, 0xff7f00, 0xffff00, 0x00ff00, 0x0000ff, 0x4b0082, 0x8a2be2};
    private final Minecraft mc;
    private final SkyBlockRunes session;
    private final Method refresh;
    private int hiddenRows, visibleRows;

    public static void check(Minecraft mc) {
        var start = mc.player.position();
        float yaw = mc.player.getYRot();
        float pitch = mc.player.getXRot();
        var worn = LocalBoots.equipped(mc.player);
        try {
            var field = SkyBlockRunes.class.getDeclaredField("session");
            field.setAccessible(true);
            var saved = field.get(null);
            var lab = new TeleportRuneLab(mc);
            field.set(null, lab.session);
            try {
                lab.run(start, worn.copy());
            } finally {
                mc.player.setPos(start);
                mc.player.setYRot(yaw);
                mc.player.setXRot(pitch);
                mc.player.getInventory().setItem(LocalBoots.SLOT, worn);
                field.set(null, saved);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private TeleportRuneLab(Minecraft mc) throws ReflectiveOperationException {
        this.mc = mc;
        var constructor = SkyBlockRunes.class.getDeclaredConstructor(ClientLevel.class);
        constructor.setAccessible(true);
        session = constructor.newInstance(mc.level);
        refresh = SkyBlockRunes.class.getDeclaredMethod("refresh", ModConfig.RuneSettings.class, Player.class);
        refresh.setAccessible(true);
    }

    private void run(Vec3 start, ItemStack boots) throws ReflectiveOperationException {
        tick();
        var from = start.add(0, 0, .32);
        mc.player.setPos(from);
        tick();
        var before = SkyBlockRunes.bootSample(mc.player);
        require(before.hiding() && before.flowingFall() && before.flowers() > 0, "walking before teleport");

        // Both positions can arrive between two tick samples. Each has its own altitude and yaw.
        var first = from.add(8, 0, 0);
        var second = first.add(0, 2, 8);
        correct(first, 90);
        row(from, 0, true, "departure before next tick");
        row(first, 90, true, "arrival before next tick");
        var anonymous = boots.copy();
        anonymous.remove(DataComponents.CUSTOM_DATA);
        equip(anonymous);
        correct(second, -37);
        row(first, 90, true, "intermediate landing");
        row(second, -37, true, "anonymous arrival");
        tick();
        require(SkyBlockRunes.bootSample(mc.player).displayBridge(), "lost compatible display refresh");
        noFlowers();
        tick();
        tick();
        row(from, 0, true, "late departure");
        row(first, 90, true, "late intermediate landing");
        row(second, -37, true, "late arrival");
        require(!packet(from, 90, 0) && !packet(first, 0, 11) && !packet(second, 53, 3),
                "wrong-axis white edges or gradient");
        row(from.lerp(first, .5), 0, false, "interpolated position");
        row(second.add(0, .1, 0), -37, false, "wrong height");

        // No explicit correction callback, just a >4 block difference between samples.
        var third = start.add(-3, 0, 2);
        mc.player.setPos(third);
        mc.player.setYRot(135);
        row(third, 135, true, "client-side landing before next tick");
        tick();
        noFlowers();
        row(second, -37, true, "distance-only departure");
        row(third, 135, true, "distance-only arrival");
        equip(boots);
        var shortHop = third.add(0, 0, 2);
        int prior = SkyBlockRunes.packetBoots(mc.player).completeRows();
        for (int j = 0; j < 6; j++) require(packet(third, 135, j), "row before short correction");
        correct(shortHop, 0);
        tick();
        noFlowers();
        for (int j = 6; j < 12; j++) require(packet(third, 135, j), "late half of departure row");
        require(SkyBlockRunes.packetBoots(mc.player).completeRows() == prior + 1, "split row lost its footstep");
        row(third, 135, true, "short correction departure");
        row(third.lerp(shortHop, .5), 0, false, "short correction midpoint");
        for (int i = 0; i < 16; i++) tick();
        row(third, 135, false, "expired departure");
        row(shortHop, 0, true, "current landing");

        var contested = shortHop.add(8, 0, 0);
        var peer = new RemotePlayer(mc.level, new GameProfile(new UUID(9, 234), "TeleportPeer"));
        int id = 1_900_000;
        while (mc.level.getEntity(id) != null) id++;
        peer.setId(id);
        peer.setPos(contested);
        peer.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.LEATHER_BOOTS));
        mc.level.addEntity(peer);
        try {
            tick();
            correct(contested, 90);
            row(contested, 90, false, "unknown wearer already at landing");
            row(shortHop, 0, true, "uncontested departure");
            tick();
            correct(shortHop, 0);
            row(contested, 90, false, "unknown wearer at previous landing");
            peer.setPos(contested.add(0, 0, 8));
            tick();
            row(contested, 90, false, "both wearers left a disputed landing");
            row(shortHop, 0, true, "current feet after disputed landing");
        } finally {
            mc.level.removeEntity(id, Entity.RemovalReason.DISCARDED);
        }
        tick();
        var spare = boots.copy();
        var data = spare.get(DataComponents.CUSTOM_DATA).copyTag();
        data.putString("uuid", new UUID(9, 235).toString());
        spare.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        correct(first, 90);
        equip(spare);
        row(shortHop, 0, false, "same-name UUID change");
        equip(boots);
        tick();
        row(shortHop, 0, false, "same-tick swap back");
        row(first, 90, true, "reconfirmed boots");
        correct(second, -37);
        equip(ItemStack.EMPTY);
        row(first, 90, false, "unequipped after correction");

        equip(boots);
        tick();
        equip(anonymous);
        for (int i = 0; i < 20; i++) {
            correct(i % 2 == 0 ? first : second, 0);
            tick();
        }
        require(SkyBlockRunes.bootSample(mc.player).identified(), "silent jumps lost confirmed UUID");
        row(second, 0, true, "immediate row after silent jumps");
        equip(boots);
        correct(start, 0);
        mc.player.setPos(start.add(0, 0, .19));
        tick();
        require(SkyBlockRunes.bootSample(mc.player).nearFlowers() > 0, "first stride in the correction tick");
        miningControls(start, boots, anonymous);
        runThrough(start, boots, anonymous);
        recovery(start, boots, anonymous);
        earlyJump(start, boots, anonymous, spare);
        System.out.println("TeleportRuneLab passed: verified rows=" + hiddenRows + " visible controls=" + visibleRows);
    }

    private void recovery(Vec3 start, ItemStack boots, ItemStack anonymous) throws ReflectiveOperationException {
        equip(ItemStack.EMPTY);
        equip(boots);
        correct(start, 0);
        tick();
        equip(anonymous);
        row(start, 0, true, "verified starting identity");
        long before = SkyBlockRunes.hiddenPackets();
        // Several distinct corrections can be applied per end-of-tick sample.
        for (int i = 0; i < 5; ++i) {
            for (int n = 0; n < 4; ++n)
                correct(start.add(n % 2 == 0 ? 8 : -1, 0, i + .16 * n), 19 * n);
            tick();
        }
        for (int j = 0; j < 12; j++) packet(start, 0, j);
        long departure = SkyBlockRunes.hiddenPackets() - before;
        equip(boots);
        correct(start, 0);
        tick();
        equip(anonymous);
        row(start, 0, true, "proof before repeated jumps");
        for (int i = 0; i < 24; i++) {
            if (i % 5 == 0) correct(start.add((i / 5) % 2 == 0 ? 8 : 0, 0, 0), 0);
            equip(anonymous);
            tick();
        }
        Vec3 landing = mc.player.position();
        for (int i = 1; i <= 7; i++) {
            mc.player.setPos(landing.add(0, 0, i * .28));
            tick();
        }
        Vec3 delayed = landing.add(0, 0, .56);
        before = SkyBlockRunes.hiddenPackets();
        for (int j = 0; j < 12; j++) packet(delayed, 0, j);
        long recovered = SkyBlockRunes.hiddenPackets() - before;
        for (int i = 8; i < 12; i++) {
            mc.player.setPos(landing.add(0, 0, i * .28));
            tick();
        }
        var sample = SkyBlockRunes.bootSample(mc.player);
        System.out.println("CarpetRecovery departure=" + departure + " recovered=" + recovered
                + " identified=" + sample.identified() + " near=" + sample.nearFlowers());
        require(departure == 12 && recovered == 12 && sample.identified() && sample.nearFlowers() > 0,
                "burst corrections and recovered masked identity");
        require(sample.identified() && sample.hiding(), "confirmed identity survived anonymous refreshes and jumps");
        // A yaw-only correction changes the stripe axis but must not reset the flowers.
        var at = mc.player.position();
        mc.getConnection().handleRotatePlayer(new net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket(
                83, false, 0, false));
        row(at, 83, true, "pure yaw packet before end tick");
        require(SkyBlockRunes.bootSample(mc.player).flowers() == sample.flowers(), "yaw removed flowers");
        int count = SkyBlockRunes.packetBoots(mc.player).completeRows();
        for (int j = 0; j < 12; j++) {
            require(packet(at, 83, j), "interleaved newest");
            require(packet(delayed, 0, j), "interleaved older");
        }
        require(SkyBlockRunes.packetBoots(mc.player).completeRows() == count + 2, "two independently verified rows");
        System.out.println("Confirmed identity passed: anonymous refresh, repeated jumps, immediate packet filtering");
    }

    private void earlyJump(Vec3 start, ItemStack boots, ItemStack anonymous, ItemStack spare)
            throws ReflectiveOperationException {
        equip(ItemStack.EMPTY);
        equip(boots);
        correct(start, 0);
        tick();
        equip(anonymous);
        var landing = start.add(8, 0, 0);
        correct(landing, 0);
        for (int i = 0; i < 21; ++i) tick();
        require(SkyBlockRunes.bootSample(mc.player).identified(), "jump before first stripe erased a valid UUID");
        row(landing, 0, false, "static effect after standing still");
        for (int i = 1; i <= 9; ++i) {
            mc.player.setPos(landing.add(0, 0, i * .31));
            equip(anonymous);
            tick();
        }
        // This wearer appears after refresh. Even a full row must not be used to recover.
        var peer = new RemotePlayer(mc.level, new GameProfile(new UUID(9, 236), "LatePeer"));
        int id = 1_900_000;
        while (mc.level.getEntity(id) != null) ++id;
        peer.setId(id);
        peer.setPos(landing.add(0, 0, .31));
        peer.setItemSlot(EquipmentSlot.FEET, anonymous);
        mc.level.addEntity(peer);
        try {
            row(peer.position(), 0, false, "peer arrived between ticks");
            require(SkyBlockRunes.bootSample(mc.player).identified(), "peer erased local binding");
        } finally {
            mc.level.removeEntity(id, Entity.RemovalReason.DISCARDED);
        }
        int prior = SkyBlockRunes.packetBoots(mc.player).completeRows();
        long before = SkyBlockRunes.hiddenPackets();
        for (int j = 0; j < 12; ++j) {
            for (int stride : new int[] {3, 6}) mc.getConnection().handleParticleEvent(
                    makePacket(landing.add(0, 0, stride * .31), 0, j));
            require(SkyBlockRunes.hiddenPackets() == before + 2L * (j + 1), "delayed interleaved packet " + j);
        }
        require(SkyBlockRunes.packetBoots(mc.player).completeRows() == prior + 2, "two complete interleaved rows");
        require(SkyBlockRunes.bootSample(mc.player).flowingFall(), "flowers before switching bindings");
        String spareKey = RuneBindings.key(RunePart.BOOTS, new UUID(9, 235).toString());
        var items = ModConfig.get().itemRunes;
        String previous = items.put(spareKey, "rainbow");
        try {
            equip(spare);
            tick();
            var other = SkyBlockRunes.bootSample(mc.player);
            require(other.identified() && other.hiding() && !other.flowingFall() && other.flowers() == 0,
                    "alternate bound UUID kept flowers");
            row(landing.add(0, 0, 3 * .31), 0, false, "old steps after switching two bound boots");
            equip(boots);
            tick();
            require(SkyBlockRunes.bootSample(mc.player).flowingFall(), "original bound UUID after switching back");
        } finally {
            if (previous == null) items.remove(spareKey); else items.put(spareKey, previous);
        }
        System.out.println("EarlyJump passed: no initial row, late peer, 24 interleaved packets via listener, two bound UUIDs");
    }

    private void miningControls(Vec3 start, ItemStack boots, ItemStack anonymous) throws ReflectiveOperationException {
        equip(ItemStack.EMPTY);
        equip(boots);
        correct(start, 0);
        tick();
        equip(anonymous);
        row(start, 0, true, "confirmed before long stop");
        for (int n = 0; n < 1_205; n++) tick();
        require(SkyBlockRunes.bootSample(mc.player).identified(), "confirmed identity expired while stopped");
        equip(anonymous); // repeated compatible anonymous refreshes preserve the same confirmed binding
        row(start, 0, false, "idle decorations stay visible even after an anonymous refresh");
        for (int i = 1; i <= 8; i++) {
            mc.player.setPos(start.add(0, 0, i * .32));
            equip(anonymous);
            tick();
            require(SkyBlockRunes.bootSample(mc.player).identified(), "identity lost during continuous walk " + i);
            require(SkyBlockRunes.bootSample(mc.player).nearFlowers() > 0, "no flower before first packet " + i);
        }
        long before = SkyBlockRunes.hiddenPackets();
        for (int i = 0; i < 12; i++) {
            mc.getConnection().handleParticleEvent(makePacket(start.add(0, 0, .96), 0, i));
            require(SkyBlockRunes.hiddenPackets() == before + i + 1, "first delayed row after long idle " + i);
        }
        // Static decoration is released after the stationary guard, while an actual footstep remains masked.
        for (int n = 0; n < 20; n++) tick();
        row(mc.player.position(), 0, false, "static decoration after stationary guard");
        mc.player.setPos(mc.player.position().add(0, 0, .32));
        tick();
        row(mc.player.position(), 0, true, "real landing after stationary guard");

        // Identity is invalidated by an explicit inventory transition, including cursor and bag slots.
        var old = mc.player.getInventory().getItem(12);
        try {
            mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(12, boots.copy()));
            tick();
            require(!SkyBlockRunes.bootSample(mc.player).identified(), "moving original boots into bag kept binding");
        } finally {
            mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(12, old));
        }
        equip(boots);
        tick();
        equip(anonymous);
        require(SkyBlockRunes.bootSample(mc.player).identified(), "explicitly reconfirmed original UUID");
        var carried = mc.player.containerMenu.getCarried().copy();
        try {
            mc.player.containerMenu.setCarried(boots.copy());
            tick();
            require(!SkyBlockRunes.bootSample(mc.player).identified(), "moving original boots to cursor kept binding");
        } finally {
            mc.player.containerMenu.setCarried(carried);
        }
        equip(boots);
        tick();
        equip(anonymous);
        var other = boots.copy();
        var data = other.get(DataComponents.CUSTOM_DATA).copyTag();
        data.putString("uuid", new UUID(98, 38).toString());
        other.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        equip(other);
        tick();
        var swapped = SkyBlockRunes.bootSample(mc.player);
        require(swapped.identified() && !swapped.hiding() && !swapped.flowingFall(), "unbound replacement inherited look");
        // The bag and cursor may briefly show the item while the old FEET still looks fully valid.
        // No tick or particle is delivered between their arrival and removal.
        for (int mode = 0; mode < 2; mode++) {
            equip(boots);
            tick();
            if (mode == 0) {
                mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(12, boots.copy()));
                mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(12, old));
            } else {
                mc.getConnection().handleSetCursorItem(new net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket(boots.copy()));
                mc.getConnection().handleSetCursorItem(new net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket(carried));
            }
            require(!packet(mc.player.position(), 0, 0), "stale full slot after bag/cursor move " + mode);
            require(!RuneBindings.current().containsKey("boots"), "editor offered a displaced UUID " + mode);
            tick();
            require(!SkyBlockRunes.bootSample(mc.player).identified(), "stale stack revalidated " + mode);
            equip(anonymous);
            tick();
            require(!SkyBlockRunes.bootSample(mc.player).identified(), "anonymous update resurrected old key " + mode);
            row(mc.player.position(), 0, false, "anonymous item cannot acquire a UUID from a rainbow");
        }
        // The same UUID may be sent with the original rune temporarily absent.
        equip(boots);
        tick();
        var partial = boots.copy();
        var tag = partial.get(DataComponents.CUSTOM_DATA).copyTag();
        tag.remove("runes");
        partial.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        equip(partial);
        for (int i = 0; i < 120; ++i) tick();
        equip(anonymous);
        mc.player.setPos(start.add(0, 0, .32));
        tick();
        require(SkyBlockRunes.bootSample(mc.player).flowingFall(), "same UUID without original metadata lost look");
        row(mc.player.position(), 0, true, "UUID only then masked");
        var a = boots.copy();
        var idData = a.get(DataComponents.CUSTOM_DATA).copyTag();
        idData.putString("id", "TEST_BOOTS_A");
        a.set(DataComponents.CUSTOM_DATA, CustomData.of(idData));
        equip(a);
        tick();
        idData.remove("uuid");
        idData.putString("id", "TEST_BOOTS_B");
        a.set(DataComponents.CUSTOM_DATA, CustomData.of(idData));
        equip(a);
        require(!packet(mc.player.position(), 0, 0), "conflicting equipment ID kept previous identity");
        equip(anonymous);
        tick();
        require(!SkyBlockRunes.bootSample(mc.player).identified(), "equipment conflict resurrected on anonymous slot");
        equip(boots);
        tick();
        equip(anonymous);
        var original = ModConfig.runeSettings();
        var shown = new ModConfig.RuneSettings(false, false, original.local(), original.items(), false);
        refresh.invoke(session, shown, mc.player);
        require(SkyBlockRunes.bootSample(mc.player).identified() && !SkyBlockRunes.bootSample(mc.player).flowingFall(),
                "show originals should suspend the effect only");
        row(mc.player.position(), 0, false, "show originals after mask");
        tick();
        require(SkyBlockRunes.bootSample(mc.player).flowingFall(), "toggle lost cached look");
        row(mc.player.position(), 0, true, "re-enable while masked");
        System.out.println("Binding retention passed: 1,205 idle ticks, continuous walk, delayed row, static guard, bag, cursor and UUID swap");
    }

    /** Run through delayed rows without interruption, including two different teleport paths. */
    private void runThrough(Vec3 start, ItemStack boots, ItemStack anonymous) throws ReflectiveOperationException {
        equip(boots);
        var path = new Vec3[38];
        path[0] = start.add(0, 0, -8);
        correct(path[0].add(8, 0, 0), 0);
        tick();
        equip(anonymous);
        for (int i = 0; i < 24; i++) tick();
        correct(path[0], 0);
        tick();
        require(SkyBlockRunes.bootSample(mc.player).displayBridge(), "first jump after an idle display gap");
        noFlowers();
        int jump = 10, unannouncedJump = 25;
        for (int i = 1; i < path.length; i++) {
            equip(anonymous);
            path[i] = i == unannouncedJump ? path[i - 1].add(-6, 0, 0)
                    : path[i - 1].add(0, 0, i == jump ? 8 : .32);
            if (i == jump) correct(path[i], 37);
            else mc.player.setPos(path[i]);
            tick();
            var sample = SkyBlockRunes.bootSample(mc.player);
            require(sample.displayBridge() && sample.hiding() && sample.flowingFall(), "lost moving boots at " + i);
            if (i == jump || i == unannouncedJump) noFlowers();
            else require(sample.nearFlowers() > 0 && sample.flowerProbes() > 0, "no fresh flowers at step " + i);
            int sent = i - 5;
            if (sent > 0) row(path[sent], sent < jump ? 0 : 37, true, "continuous run step " + sent);
        }
    }

    private void tick() throws ReflectiveOperationException {
        refresh.invoke(session, ModConfig.runeSettings(), mc.player);
    }

    private void correct(Vec3 feet, float yaw) {
        mc.player.setPos(feet);
        mc.player.setYRot(yaw);
        SkyBlockRunes.positionCorrection(mc.level);
    }

    private void equip(ItemStack stack) {
        mc.getConnection().handleSetPlayerInventory(new ClientboundSetPlayerInventoryPacket(LocalBoots.SLOT, stack.copy()));
    }

    private void noFlowers() {
        var sample = SkyBlockRunes.bootSample(mc.player);
        require(sample.flowerProbes() == 0, "flowers interpolated across teleport");
    }

    private void row(Vec3 feet, float yaw, boolean hide, String scenario) {
        int prior = SkyBlockRunes.packetBoots(mc.player).completeRows();
        for (int j = 0; j < 12; j++)
            require(packet(feet, yaw, j) == hide, scenario + " column " + j);
        require(SkyBlockRunes.packetBoots(mc.player).completeRows() == prior + (hide ? 1 : 0),
                scenario + " complete row count");
        if (hide) hiddenRows++;
        else visibleRows++;
    }

    private boolean packet(Vec3 feet, float yaw, int j) {
        return SkyBlockRunes.hideParticle(mc.level, makePacket(feet, yaw, j));
    }

    private ClientboundLevelParticlesPacket makePacket(Vec3 feet, float yaw, int j) {
        boolean edge = j == 0 || j == 11;
        int k = (j + 5) / 2 % COLORS.length;
        double offset = Math.min(j, 10) * .1 - .5, angle = Math.toRadians(yaw);
        return new ClientboundLevelParticlesPacket(edge ? END_ROD :
                new DustColorTransitionOptions(COLORS[k], COLORS[(k + 1) % COLORS.length], 1), false, true,
                feet.x + offset * Math.cos(angle), feet.y + .2, feet.z + offset * Math.sin(angle),
                0, 0, 0, 1, edge ? 0 : 1);
    }

    private static void require(boolean passed, String scenario) {
        if (!passed) throw new AssertionError("TeleportRuneLab: " + scenario);
    }
}
