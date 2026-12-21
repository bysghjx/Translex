package top.iencand.translex.runelab;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.world.entity.monster.zombie.Zombie;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;


/** Local microbenchmark for the production damage-event callback; no death events or rendering. */
final class WeaponBench {
    private static final int WARMUP = 4, SAMPLES = 9, ROUNDS = 256;
    private static final com.sun.management.ThreadMXBean ALLOC =
            ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
                    && bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled() ? bean : null;

    static void run(ClientGameTestContext game) {
        game.runOnClient(mc -> {
            try {
                var mobs = new Zombie[24];
                for (int i = 0; i < mobs.length; i++) {
                    var mob = new Zombie(mc.level);
                    mob.setId(2_500_000 + i);
                    mob.setPos(mc.player.position().add(i, 0, 3));
                    mc.level.addEntity(mob);
                    mobs[i] = mob;
                }
                var peer = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "BenchPeer"));
                peer.setId(2_500_100);
                peer.setPos(mc.player.position().add(2, 0, 2));
                mc.level.addEntity(peer);
                var packets = new ClientboundDamageEventPacket[ROUNDS];
                for (int i = 0; i < packets.length; i++) {
                    var source = switch (i % 3) {
                        case 0 -> mc.level.damageSources().playerAttack(mc.player);
                        case 1 -> mc.level.damageSources().playerAttack(peer);
                        default -> mc.level.damageSources().mobAttack(mobs[(i / 3) % mobs.length]);
                    };
                    packets[i] = new ClientboundDamageEventPacket(mobs[i % mobs.length], source);
                }
                var unrelated = new ClientboundDamageEventPacket[ROUNDS];
                for (int i = 0; i < ROUNDS; i++) unrelated[i] = new ClientboundDamageEventPacket(mobs[i % mobs.length], mc.level.damageSources().fall());
                benchmark(mc, packets, "mixed-hit");
                benchmark(mc, unrelated, "unrelated");
            } catch (Throwable t) { throw new AssertionError(t); }
        });
    }

    private static void benchmark(Minecraft mc, ClientboundDamageEventPacket[] packets, String label) {
        for (int r = 0; r < WARMUP; r++) runBatch(mc, packets);
        long[] ns = new long[SAMPLES], bytes = new long[SAMPLES];
        for (int r = 0; r < SAMPLES; r++) {
            long thread = Thread.currentThread().threadId();
            long beforeBytes = ALLOC == null ? -1 : ALLOC.getThreadAllocatedBytes(thread);
            long start = System.nanoTime();
            runBatch(mc, packets);
            ns[r] = System.nanoTime() - start;
            bytes[r] = ALLOC == null ? -1 : ALLOC.getThreadAllocatedBytes(thread) - beforeBytes;
        }
        Arrays.sort(ns);
        if (ALLOC != null) Arrays.sort(bytes);
        System.out.printf(Locale.ROOT, "WeaponBench %s median_ns_per_packet=%.1f median_bytes_per_packet=%s%n",
                label, ns[SAMPLES / 2] / (double) packets.length,
                ALLOC == null ? "unavailable" : String.format(Locale.ROOT, "%.2f", bytes[SAMPLES / 2] / (double) packets.length));
    }

    private static void runBatch(Minecraft mc, ClientboundDamageEventPacket[] packets) {
        for (var packet : packets) mc.getConnection().handleDamageEvent(packet);
    }
}
