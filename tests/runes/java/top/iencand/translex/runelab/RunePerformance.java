package top.iencand.translex.runelab;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.rune.SkyBlockRunes;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.function.LongSupplier;

import static net.minecraft.core.particles.ParticleTypes.*;
import static top.iencand.translex.runelab.RuneGameTest.item;

/** Optional, local-only microbenchmark. Packet construction, game rendering and I/O are outside the timed loop. */
final class RunePerformance {
    private static final int COUNT = 512;
    private static final int WARMUP = 4, SAMPLES = 9;
    private static final String[] FEET = {"RAINBOW_CARPET", "FLOWING_FALL", "ICE_SKATES", "HOT", "REDSTONE", "RAINBOW", "SPARKLING", "COUTURE"};
    private static final String[] CHEST = {"SNOWRIDER", "ENCHANT", "HARMONY", "GRAND_GARDENING", "GRAND_FREEZING", "SUNNY_SPIRAL"};
    private static final String[] HEAD = {"CROWNED", "ANTLERS", "RAINY_DAY", "SMITTEN"};
    private static final int[] STRIPE_COLORS = {0xff0000, 0xff7f00, 0xffff00, 0x00ff00, 0x0000ff, 0x4b0082, 0x8a2be2};
    private static final ParticleOptions[] BAND = new ParticleOptions[12];
    static {
        BAND[0] = END_ROD;
        for (int j = 1; j < 11; j++) {
            int k = j / 2;
            BAND[j] = new DustColorTransitionOptions(STRIPE_COLORS[k], STRIPE_COLORS[(k + 1) % STRIPE_COLORS.length], 1);
        }
        BAND[11] = END_ROD;
    }
    private static final ParticleOptions STRIPE = BAND[1];
    private static final ParticleOptions[] MIX = {STRIPE, END_ROD, SNOWFLAKE, CLOUD, FLAME, CRIT,
            new DustParticleOptions(0x3bb9ff, 1), new DustParticleOptions(0xff0000, 1),
            WITCH, ENCHANT, HEART, CHERRY_LEAVES, FIREWORK, HAPPY_VILLAGER, DAMAGE_INDICATOR, EXPLOSION};
    private static final com.sun.management.ThreadMXBean ALLOC =
            ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
                    && bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled() ? bean : null;
    private static volatile long sink;

    static void run(ClientGameTestContext game) {
        game.runOnClient(mc -> {
            var cfg = ModConfig.get();
            cfg.ownRuneMode(ModConfig.OwnRuneMode.ALL);
            cfg.otherRuneMode(ModConfig.OtherRuneMode.ALL);
            equip(mc.player, 0);
        });
        game.waitTicks(3);
        game.runOnClient(mc -> {
            try {
                var field = SkyBlockRunes.class.getDeclaredField("session");
                field.setAccessible(true);
                Object session = field.get(null);
                var refresh = session.getClass().getDeclaredMethod("refresh", ModConfig.RuneSettings.class, Player.class);
                refresh.setAccessible(true);
                measureBoundBoots(mc, session, refresh);
                for (double speed : new double[]{.025, .95}) {
                    var terrain = top.iencand.translex.client.rune.RuneFootLab.terrainWorkload(mc, speed);
                    long probes = terrain.getAsLong();
                    bench(0, speed < .1 ? "terrainSlow" : "terrainFast", 10, 200, terrain, probes, probes);
                }
                var players = new Player[97];
                players[0] = mc.player;
                for (int i = 0; i < players.length; i++) {
                    if (i > 0) {
                        var p = new RemotePlayer(mc.level, new GameProfile(new UUID(1, i), "Perf" + i));
                        p.setId(2_000_000 + i);
                        p.setPos(mc.player.position().add(((i - 1) % 12 - 5.5) * 3, 0, ((i - 1) / 12 - 3.5) * 3));
                        p.setOldPosAndRot();
                        p.setNoGravity(true);
                        equip(p, i);
                        players[i] = p;
                        mc.level.addEntity(p);
                    }
                    if (i == 0 || i == 32 || i == 96) {
                        measure(mc, session, refresh, Arrays.copyOf(players, i + 1));
                    }
                }
                measurePreview();
                measureCapture();
                var local = new top.iencand.translex.client.rune.RuneLocalWorkload(mc);
                local.check();
                long output = local.simulate();
                bench(0, "local", 12, 200, local::simulate, output, output);
                long draws = local.frame();
                bench(0, "models", 512, 1, local::frame, draws, draws);
                System.out.println("RunePerformance passed");
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
    }

    private static void measureBoundBoots(Minecraft mc, Object session, Method refresh) throws ReflectiveOperationException {
        String uuid = new UUID(7, 1).toString();
        var settings = new ModConfig.RuneSettings(false, false, java.util.Map.of(),
                java.util.Map.of("boots_" + uuid, "flowing_fall"), true);
        mc.player.setItemSlot(EquipmentSlot.FEET, RuneGameTest.tagged(Items.DIAMOND_BOOTS, uuid, "RAINBOW_CARPET"));
        mc.player.setYRot(0);
        for (int t = 0; t < 16; t++) {
            mc.player.setPos(mc.player.position().add(0, 0, .25));
            refresh.invoke(session, settings, mc.player);
        }
        Vec3 foot = mc.player.position().add(0, .2, -1.25);
        int rows = 40;
        var packets = new ClientboundLevelParticlesPacket[rows * 13];
        for (int i = 0; i < packets.length; i++) {
            int j = i % 13;
            ParticleOptions type = j == 12 ? CRIT : BAND[j];
            double x = foot.x + Math.min(10, j) * .1 - .5;
            packets[i] = new ClientboundLevelParticlesPacket(type, false, true, x, foot.y, foot.z, 0, 0, 0, 1,
                    type == END_ROD ? 0 : 1);
        }
        LongSupplier batch = () -> {
            long hits = 0;
            for (var packet : packets) if (SkyBlockRunes.hideParticle(mc.level, packet)) hits++;
            return hits;
        };
        long expected = rows * 12;
        bench(0, "bound", 8, packets.length, batch, expected, expected);
        mc.getConnection().handleSetPlayerInventory(new net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket(
                36, new net.minecraft.world.item.ItemStack(Items.LEATHER_BOOTS)));
        refresh.invoke(session, settings, mc.player);
        bench(0, "masked", 8, packets.length, batch, expected, expected);
        equip(mc.player, 0);
    }

    private static void equip(Player p, int i) {
        p.setItemSlot(EquipmentSlot.FEET, item(Items.DIAMOND_BOOTS, FEET[i % FEET.length]));
        p.setItemSlot(EquipmentSlot.CHEST, item(Items.DIAMOND_CHESTPLATE, CHEST[i % CHEST.length]));
        p.setItemSlot(EquipmentSlot.HEAD, item(Items.DIAMOND_HELMET, HEAD[i % HEAD.length]));
        p.setItemSlot(EquipmentSlot.MAINHAND, item(Items.BOW, "GOLDEN"));
    }

    private static void measure(Minecraft mc, Object session, Method refresh, Player[] players) {
        var settings = ModConfig.runeSettings();
        LongSupplier update = () -> {
            try {
                refresh.invoke(session, settings, mc.player);
                return SkyBlockRunes.wearers();
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        };
        for (int i = 0; i < 16; i++) {
            for (Player p : players) {
                p.setOldPosAndRot();
                p.setPos(p.position().add(0, 0, .21));
            }
            if (update.getAsLong() != players.length) throw new AssertionError("missing simulated wearer");
        }
        int others = players.length - 1;
        for (String mode : new String[]{"mixed", "unrelated", "stripe"}) {
            var packets = new ClientboundLevelParticlesPacket[COUNT];
            for (int i = 0; i < COUNT; i++) {
                int who = (i * 59) % players.length;
                Vec3 at = players[who].position();
                ParticleOptions type = switch (mode) {
                    case "mixed" -> MIX[i % MIX.length];
                    case "unrelated" -> CRIT;
                    case "stripe" -> (i % 6 == 0) ? END_ROD : STRIPE;
                    default -> throw new AssertionError();
                };
                double dx = type == END_ROD ? .5 : .1 * (i % 5);
                double dy = type == END_ROD || type == STRIPE ? .2 : .2 + .41 * (i % 6);
                packets[i] = new ClientboundLevelParticlesPacket(type, false, true, at.x + dx, at.y + dy, at.z - .21 * (i % 9),
                        0, 0, 0, 1, type == END_ROD ? 0 : 1);
            }
            LongSupplier batch = () -> {
                long hash = 1;
                for (var packet : packets) hash = 31 * hash + (SkyBlockRunes.hideParticle(mc.level, packet) ? 1 : 0);
                return hash;
            };
            long before = SkyBlockRunes.hiddenPackets();
            long signature = batch.getAsLong();
            long hits = SkyBlockRunes.hiddenPackets() - before;
            if (mode.equals("unrelated") ? hits != 0 : hits == 0) throw new AssertionError("invalid benchmark fixture");
            bench(others, mode, 8, COUNT, batch, signature, hits);
        }
        bench(others, "tick", 128, 1, update, players.length, -1);
        if (others == 96) {
            // A name/slot change with a constant crowd size must invalidate both positive and negative lookups.
            var last = players[others];
            var at = last.position();
            var heart = new ClientboundLevelParticlesPacket(HEART, false, true, at.x, at.y + 2.2, at.z, 0, 0, 0, 1, 1);
            var smitten = item(Items.DIAMOND_HELMET, "SMITTEN");
            var crowned = item(Items.DIAMOND_HELMET, "CROWNED");
            for (int i = 0; i < 16; i++) {
                boolean worn = (i & 1) == 1;
                last.setItemSlot(EquipmentSlot.HEAD, worn ? smitten : crowned);
                update.getAsLong();
                if (SkyBlockRunes.hideParticle(mc.level, heart) != worn) throw new AssertionError("stale wearer after swap");
            }
        }
    }

    /** Time extraction with the preview's full 480-sprite budget. No particle enters the world. */
    private static void measurePreview() throws ReflectiveOperationException {
        var cls = Class.forName("top.iencand.translex.client.rune.WardrobeParticles");
        var ctor = cls.getDeclaredConstructor();
        ctor.setAccessible(true);
        var pool = ctor.newInstance();
        var advance = cls.getDeclaredMethod("advance");
        var add = cls.getDeclaredMethod("add", ParticleOptions.class, double.class, double.class, double.class,
                double.class, double.class, double.class);
        var frame = cls.getDeclaredMethod("frame", Vec3.class, float.class, float.class);
        advance.setAccessible(true);
        add.setAccessible(true);
        frame.setAccessible(true);
        for (int t = 0; t < 4; t++) {
            advance.invoke(pool);
            for (int i = 0; i < 120; i++) add.invoke(pool, MIX[6], .25, .5, .2, .009, .01, 0.);
        }
        LongSupplier extract = () -> {
            try {
                var result = (java.util.Map<?, ?>)frame.invoke(pool, Vec3.ZERO, .5f, 1.8f);
                return ((java.util.List<?>)result.values().iterator().next()).size();
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        };
        bench(0, "preview", 128, 1, extract, 480, 480);
    }

    /** Cost on the client thread while collecting gradients. Background export is deliberately separate. */
    private static void measureCapture() throws ReflectiveOperationException {
        var cls = Class.forName("top.iencand.translex.client.rune.RuneClip");
        var ctor = cls.getDeclaredConstructor(boolean.class);
        ctor.setAccessible(true);
        var particle = cls.getDeclaredMethod("particle", long.class, Vec3.class, ClientboundLevelParticlesPacket.class);
        particle.setAccessible(true);
        var packet = new ClientboundLevelParticlesPacket(STRIPE, false, true, .25, .2, .5, 0, 0, 0, 1, 1);
        Object[] args = {0L, Vec3.ZERO, packet};
        LongSupplier capture = () -> {
            try {
                var clip = ctor.newInstance(false);
                int count = 0;
                for (int i = 0; i < COUNT; i++) if (particle.invoke(clip, args) != null) count++;
                return count;
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        };
        bench(0, "capture", 4, COUNT, capture, COUNT, COUNT);
    }

    private static void bench(int others, String mode, int repeats, int size, LongSupplier task, long signature, long hits) {
        long[] times = new long[SAMPLES], bytes = new long[SAMPLES];
        for (int i = -WARMUP; i < SAMPLES; i++) {
            long allocated = ALLOC == null ? 0 : ALLOC.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            long result = 0;
            for (int j = 0; j < repeats; j++) result += task.getAsLong();
            long time = System.nanoTime() - start;
            sink = result;
            if (result != repeats * signature) throw new AssertionError("filter changed under fixed load");
            if (i >= 0) {
                times[i] = time;
                bytes[i] = ALLOC == null ? -1 : ALLOC.getCurrentThreadAllocatedBytes() - allocated;
            }
        }
        Arrays.sort(times);
        Arrays.sort(bytes);
        double units = (double)repeats * size;
        String label = mode.equals("bound") || mode.equals("masked") || mode.startsWith("terrain") ? "RuneBootPerf" : "RunePerf";
        System.out.printf(Locale.ROOT,
                "%s others=%d mode=%s median_ns=%.1f bytes=%.2f hits=%d hash=%016x%n",
                label, others, mode, times[SAMPLES / 2] / units, ALLOC == null ? -1 : bytes[SAMPLES / 2] / units, hits, signature);
    }
}
