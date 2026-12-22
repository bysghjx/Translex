package top.iencand.translex.runelab;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.rune.RuneBindings;
import top.iencand.translex.client.rune.RuneFootLab;
import top.iencand.translex.client.rune.SkyBlockRunes;

import java.util.UUID;

/** Simulates packet ordering on world entry and a long mining pause. No real inventory data. */
final class ShaftBootLab {
    private static final int[] COLORS = {0xff0000,0xff7f00,0xffff00,0x00ff00,0x0000ff,0x4b0082,0x8a2be2};
    private static ItemStack boots(int index) {
        return RuneGameTest.tagged(Items.DIAMOND_BOOTS, new UUID(30, index).toString(), "RAINBOW_CARPET");
    }

    private static ItemStack masked() {
        var item = boots(1);
        item.remove(DataComponents.CUSTOM_DATA);
        return item;
    }

    private static void equip(Minecraft mc, ItemStack stack) {
        mc.getConnection().handleContainerSetSlot(new ClientboundContainerSetSlotPacket(0, 1, 8, stack));
    }

    private static int row(Minecraft mc, Vec3 from) {
        long before = SkyBlockRunes.hiddenPackets();
        for (int i = 0; i < 12; i++) {
            int k = i / 2;
            boolean end = i == 0 || i == 11;
            var particle = end ? ParticleTypes.END_ROD : new DustColorTransitionOptions(COLORS[k], COLORS[k+1], 1);
            mc.getConnection().handleParticleEvent(new ClientboundLevelParticlesPacket(particle, false, true,
                    from.x + Math.min(10, i) * .1 - .5, from.y + .2, from.z, 0, 0, 0, 1, end ? 0 : 1));
        }
        return (int)(SkyBlockRunes.hiddenPackets() - before);
    }

    private static void require(boolean yes, String message) {
        if (!yes) throw new AssertionError(message);
    }

    private static int transition(ClientGameTestContext game, int mode) {
        game.runOnClient(mc -> {
            RuneGameTest.simulate = false;
            RuneGameTest.lobby = false;
            equip(mc, ItemStack.EMPTY);
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            RuneGameTest.lobby = true;
            if (mode != 1) equip(mc, boots(1));
            if (mode == 2) equip(mc, ItemStack.EMPTY);
            if (mode == 3) equip(mc, boots(2));
            equip(mc, masked());
        });
        game.waitTicks(mode == 4 ? 26 : 4);
        game.runOnClient(mc -> {
            require(!SkyBlockRunes.active() && RuneBindings.snapshot().isEmpty(), "no filtering outside SkyBlock");
            RuneGameTest.simulate = true;
        });
        game.waitTicks(3);
        return game.computeOnClient(mc -> {
            require(!RuneBindings.current().get("boots").bindable(), "never expose an inferred UUID to the editor");
            return row(mc, mc.player.position());
        });
    }

    static void run(ClientGameTestContext game) {
        var forward = game.computeOnClient(mc -> {
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(61);
            mc.player.setXRot(41);
            mc.player.setYRot(0);
            mc.player.setYHeadRot(0);
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            mc.player.setItemSlot(EquipmentSlot.FEET, boots(1));
            require(RuneGameTest.runRuneCommand(mc, "filter self bound") == 1
                    && RuneGameTest.runRuneCommand(mc, "look set boots flowing_fall") == 1, "bound boot setup");
            return mc.options.keyUp;
        });
        game.waitTicks(4);
        int entry = transition(game, 0);
        for (int mode = 1; mode <= 3; mode++) require(transition(game, mode) == 0, "unsafe entry " + mode);
        int slowEntry = transition(game, 4);
        require(slowEntry == 12, "same-world UUID lost while waiting for the sidebar");
        game.runOnClient(mc -> equip(mc, boots(1)));
        game.waitTicks(3);
        game.runOnClient(mc -> {
            equip(mc, masked());
            require(row(mc, mc.player.position()) == 12, "confirmed row before sidebar gap");
            RuneGameTest.simulate = false;
        });
        game.waitTicks(50);
        game.runOnClient(mc -> {
            require(!SkyBlockRunes.active(), "sidebar gap must not leave a live effect filter");
            RuneGameTest.simulate = true;
        });
        game.waitTicks(3);
        int gap = game.computeOnClient(mc -> row(mc, mc.player.position()));
        game.runOnClient(mc -> equip(mc, boots(1)));
        game.waitTicks(3);
        game.runOnClient(mc -> {
            equip(mc, masked());
            require(row(mc, mc.player.position()) == 12, "confirmed row before mining");
        });
        game.waitTicks(130);
        game.runOnClient(mc -> {
            require(row(mc, mc.player.position()) == 0, "unrelated static decoration while idle");
            mc.particleEngine.clearParticles();
        });
        int after = 0, near = 0;
        try {
            game.getInput().holdKey(forward);
            game.waitTicks(3);
            var feet = game.computeOnClient(mc -> mc.player.position());
            game.waitTicks(5);
            after = game.computeOnClient(mc -> row(mc, feet));
            game.waitTicks(6);
            near = game.computeOnClient(RuneFootLab::near);
            game.takeScreenshot("shaft-resume");
        } finally {
            game.getInput().releaseKey(forward);
        }
        System.out.println("ShaftBootLab entry=" + entry + " delayedEntry=" + slowEntry + " sidebar=" + gap
                + " resume=" + after + " near=" + near + " controls=3");
        require(entry == 12 && gap == 12 && after == 12 && near > 0, "entry, sidebar gap and idle resume");
    }
}
