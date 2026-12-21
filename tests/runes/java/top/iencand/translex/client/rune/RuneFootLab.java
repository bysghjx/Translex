package top.iencand.translex.client.rune;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/** Exercise the real tick emitter and the client's collision shapes, outside the release JAR. */
public final class RuneFootLab {
    private static final List<String> FLOWERS = List.of("flowing_fall");

    public static int near(Minecraft mc) {
        var models = SkyBlockRunes.models(mc.level);
        if (models == null || models.probes() > 10) throw new AssertionError("inactive or unbounded emitter");
        return models.nearFlowers(mc.player.position());
    }

    /** Include actual loaded terrain queries and simulation in each timed run. */
    public static java.util.function.LongSupplier terrainWorkload(Minecraft mc, double speed) {
        var points = new Vec3[200];
        var motion = new Vec3[200];
        Vec3 last = mc.player.position().add(3,0,0);
        for (int t = 0; t < points.length; t++) {
            double turn = (t + 1) * speed / 3;
            points[t] = mc.player.position().add(3 * Math.cos(turn), 0, 3 * Math.sin(turn));
            motion[t] = points[t].subtract(last);
            last = points[t];
        }
        return () -> {
            var flowers = new LocalRuneModels();
            long probes = 0;
            for (int t = 0; t < points.length; t++) {
                flowers.tick(t, points[t], motion[t], List.of(), FLOWERS, true, true, mc.level);
                if (flowers.probes() > 10 || flowers.flowerCount() > 40) throw new AssertionError("unbounded flowers");
                probes += flowers.probes();
            }
            if (flowers.flowerCount() < 3) throw new AssertionError("terrain run had no flowers");
            return probes;
        };
    }

    public static void check(Minecraft mc) {
        var stride = new BootMotion();
        for (int i = 0; i < 80; i++) {
            if (stride.moving(new Vec3(i % 2 == 0 ? .021 : -.021, 0, 0), false))
                throw new AssertionError("alternating correction emitted footsteps");
        }
        if (!stride.moving(new Vec3(.015, 0, 0), true) || stride.moving(Vec3.ZERO, true))
            throw new AssertionError("movement intent versus pushing into wall");
        int sparse = 0, zero = 0, peak = 0, nearFast = 40;
        for (int i = 20; i <= 40; i++) {
            var models = new LocalRuneModels();
            var d = new Vec3(i / 1000., 0, 0);
            for (int t = 1; t <= 200; t++) {
                var at = d.scale(t);
                models.tick(t, at, d, List.of(), FLOWERS, stride.moving(d, true), true, null);
                int near = models.nearFlowers(at);
                if (near < 3) sparse++;
                if (near == 0) zero++;
                peak = Math.max(peak, models.probes());
            }
        }
        var model = new LocalRuneModels();
        for (int t = 1; t <= 200; t++) {
            var d = new Vec3(.95, 0, 0);
            var at = d.scale(t);
            model.tick(t, at, d, List.of(), FLOWERS, stride.moving(d, false), true, null);
            nearFast = Math.min(nearFast, model.nearFlowers(at));
            peak = Math.max(peak, model.probes());
            if (model.flowerCount() > 40) throw new AssertionError("excess flower count");
        }
        for (int t = 201; t <= 400; t++) {
            var d = new Vec3(t%2 == 0 ? 4 : -4,0,0);
            model.tick(t, Vec3.ZERO, d, List.of(), FLOWERS, true, true, null);
            peak = Math.max(peak, model.probes());
        }
        System.out.println("RuneStride low=4200 sparse=" + sparse + " zero=" + zero + " fastMin=" + nearFast + " maxProbes=" + peak);
        if (zero != 0 || sparse > 150 || nearFast < 4 || peak > 10) throw new AssertionError("unstable foot density");
        checkGround(mc);
        checkLooks(mc);
    }

    private static void checkGround(Minecraft mc) {
        var p = mc.player.blockPosition().offset(3, 0, -3);
        var saved = mc.level.getBlockState(p);
        var surface = new FlowerSurface();
        double x = p.getX(), z = p.getZ(), y = p.getY();
        try {
            mc.level.setBlock(p, Blocks.STONE_SLAB.defaultBlockState(), 2);
            if (surface.height(mc.level, x + .2, z + .7, y) != y + .5) throw new AssertionError("slab top");
            mc.level.setBlock(p, Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST), 2);
            if (surface.height(mc.level, x + .2, z + .7, y + .5) != y + .5
                    || surface.height(mc.level, x + .8, z + .7, y + .5) != y + 1)
                throw new AssertionError("incorrect stair tread or transposed X/Z");
            mc.level.setBlock(p, Blocks.STONE.defaultBlockState(), 2);
            if (Double.isFinite(surface.height(mc.level, x + .2, z + .7, y))) throw new AssertionError("planted in wall");
            mc.level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
            if (Double.isFinite(surface.height(mc.level, x + .2, z + .7, y + 1))) throw new AssertionError("planted over a drop");
            if (surface.height(mc.level, x + .2, z + .7, y + .5) != y) throw new AssertionError("step down");
            var models = new LocalRuneModels();
            var feet = mc.player.position();
            var motion = new Vec3(.31,0,0);
            for (int i = 0; i < 8; i++)
                models.tick(i, feet.add(0, .35, 0), motion, List.of(), FLOWERS, true, false, mc.level);
            if (models.flowerCount() != 0 || models.probes() != 0) throw new AssertionError("planted while in air");
            models.tick(8, feet, motion, List.of(), FLOWERS, true, true, mc.level);
            if (models.nearFlowers(feet) < 7) throw new AssertionError("landing ring missing");
            System.out.println("RuneSurface passed: actual slab, both stair treads, wall, drop, step down, airborne, landing");
        } finally {
            mc.level.setBlock(p, saved, 2);
        }
    }

    private static void checkLooks(Minecraft mc) {
        var avatar = new RemotePlayer(mc.level, new GameProfile(new UUID(4, 1), "StrideLab"));
        int[] emitted = {0};
        int checked = 0;
        for (String look : RunePart.BOOTS.values) {
            if ("off".equals(look)) continue;
            for (double speed : new double[]{.015, .95}) {
                var fx = new LocalRunes((p,x,y,z,vx,vy,vz) -> emitted[0]++);
                avatar.setPos(0,65,0);
                avatar.setOldPosAndRot();
                emitted[0] = 0;
                for (int t = 0; t < 46; t++) {
                    avatar.setPos(0,65,t * speed);
                    fx.tick(avatar,"off","off",look);
                }
                if (emitted[0] == 0) throw new AssertionError("silent " + look + " at " + speed);
                int before = emitted[0];
                fx.tick(avatar,"off","off",look);
                avatar.setPos(0,65,100);
                fx.tick(avatar,"off","off",look);
                if (before != emitted[0] || fx.models.flowerCount() != 0) throw new AssertionError("stale trail " + look);
                checked++;
            }
        }
        if (checked != 32) throw new AssertionError("boot catalog changed");
        System.out.println("RuneBootLooks passed: 16 styles at .015 and .95, idle and teleport");
    }
}
