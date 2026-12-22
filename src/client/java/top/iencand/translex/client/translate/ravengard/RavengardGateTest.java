package top.iencand.translex.client.translate.ravengard;

import top.iencand.translex.client.config.ModConfig;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure JVM regression coverage for the Ravengard gate and cache helpers.
 */
public final class RavengardGateTest {

    private RavengardGateTest() {
    }

    public static void main(String[] args) throws Exception {
        testNpcDialogueGate();
        testBossBarRecognition();
        testTooltipRecognitionAndNormalization();
        testTranslationGate();
        testConcurrentClaims();
        System.out.println("RavengardGateTest passed");
    }

    private static void testNpcDialogueGate() {
        assertTrue(RavengardTextGate.matchesNpcDialogue(
                        "[1/4] Wayland: Hello there! I'm Ravengard's finest"),
                "first NPC dialogue page is accepted");
        assertTrue(RavengardTextGate.matchesNpcDialogue(
                        "§a[2/4] Wayland: Now, what is it you'll be needing?"),
                "formatted NPC dialogue is accepted");
        assertFalse(RavengardTextGate.matchesNpcDialogue(
                        "Player: hello"),
                "ordinary chat is rejected");
        assertFalse(RavengardTextGate.matchesNpcDialogue(
                        "[1/4] Missing colon"),
                "missing speaker separator is rejected");
        assertFalse(RavengardTextGate.matchesNpcDialogue(
                        "[1/4] : dialogue"),
                "empty speaker is rejected");
        assertFalse(RavengardTextGate.matchesNpcDialogue(
                        "TSP [1/4] Wayland: internal trace"),
                "protocol trace is rejected");
        assertFalse(RavengardTextGate.matchesNpcDialogue(
                        "{\"format\":\"HYBRID\",\"template\":\"...\"}"),
                "debug JSON is rejected");
    }

    private static void testTooltipRecognitionAndNormalization() {
        List<String> first = List.of(
                "Rusty Sword",
                "§7COMMON §8SWORD",
                "§a+250 Damage",
                "§a+1.7 Attack Speed",
                "mKNIGHT");
        List<String> second = List.of(
                "Rusty Sword",
                "§7COMMON §8SWORD",
                "§c+375 Damage",
                "§c+2.1 Attack Speed",
                "mKNIGHT");
        assertTrue(RavengardTextGate.matchesTooltipText(first),
                "Ravengard item tooltip is recognized");
        assertEquals(
                RavengardTextGate.normalizeDynamicTooltip(first),
                RavengardTextGate.normalizeDynamicTooltip(second),
                "numeric and color changes share a tooltip template");
        assertEquals(
                RavengardTextGate.dynamicTooltipHash(first),
                RavengardTextGate.dynamicTooltipHash(second),
                "numeric and color changes share a tooltip hash");
        assertEquals(
                "Rusty Sword\nCOMMON SWORD\n{num} Damage\n{num} Attack Speed\nmKNIGHT",
                RavengardTextGate.normalizeDynamicTooltip(first),
                "tooltip line boundaries and fixed text are retained");
        assertEquals(
                RavengardTooltipKey.persistentLineKey(
                        "ravengard:rusty_sword", "context", 2,
                        "§a+250 Damage"),
                RavengardTooltipKey.persistentLineKey(
                        "ravengard:rusty_sword", "context", 2,
                        "§c+375 Damage"),
                "persistent line key ignores numeric and color changes");
        assertFalse(
                RavengardTooltipKey.persistentLineKey(
                        "ravengard:rusty_sword", "context", 2,
                        "§c+375 Attack Speed").equals(
                        RavengardTooltipKey.persistentLineKey(
                                "ravengard:rusty_sword", "context", 2,
                                "§c+375 Damage")),
                "persistent line key keeps fixed wording");
        assertFalse(
                RavengardTooltipKey.contextFingerprint(
                        "system", "user", "HYBRID", true).equals(
                        RavengardTooltipKey.contextFingerprint(
                                "system", "user", "HYBRID", false)),
                "checksum changes isolate protocol context");
        assertFalse(RavengardTextGate.matchesTooltipText(
                        List.of("A plain item", "A plain description")),
                "ordinary tooltip is rejected");
        assertFalse(RavengardTextGate.matchesTooltipText(
                        List.of("A plain item", "Damage: +250")),
                "single marker tooltip is rejected");
        assertFalse(RavengardTextGate.matchesTooltipText(
                        List.of("Debug", "[[0:abcd||Damage: +250]]")),
                "encoded debug tooltip is rejected");
    }

    private static void testBossBarRecognition() {
        assertTrue(RavengardTextGate.matchesBossBar("Ravengard"),
                "plain Ravengard BossBar is recognized");
        assertTrue(RavengardTextGate.matchesBossBar("§6  R A V E N G A R D  "),
                "formatted, spaced, mixed-case Ravengard BossBar is recognized");
        assertEquals(
                "ravengardboss",
                RavengardTextGate.normalizeBossBarMarker("§aR a v e n g a r d Boss"),
                "BossBar marker normalization");
        assertTrue(RavengardTextGate.matchesBossBar("ravengaravengard"),
                "overlapping markers survive the fast path");
        assertFalse(RavengardTextGate.matchesBossBar("The Dragon"),
                "ordinary BossBar is not recognized as Ravengard");
        assertFalse(RavengardTextGate.matchesBossBar(""),
                "blank BossBar is not recognized");

        ModeStateSnapshot modeState = ModeStateSnapshot.capture();
        try {
            assertFalse(RavengardMode.isEnabled(),
                    "clean state starts with Ravengard auto-detection disabled");

            assertTrue(RavengardMode.observeBossBar("§6 R A V E N G A R D "),
                    "matching BossBar enables Ravengard detection");
            assertTrue(RavengardMode.isEnabled(),
                    "matching BossBar leaves Ravengard mode enabled");

            RavengardMode.clearAutoDetection();
            assertFalse(RavengardMode.observeBossBar("The Dragon"),
                    "ordinary BossBar does not enable Ravengard detection");
            assertFalse(RavengardMode.isEnabled(),
                    "ordinary BossBar leaves Ravengard auto-detection disabled");

            assertTrue(RavengardTextGate.matchesNpcDialogue(
                            "[1/4] Wayland: Hello there! I'm Ravengard's finest"),
                    "matching NPC dialogue remains recognizable");
            assertFalse(RavengardMode.isEnabled(),
                    "NPC dialogue does not enable Ravengard mode");

            RavengardMode.clearAutoDetection();
            assertFalse(RavengardTextGate.matchesNpcDialogue("Player: hello"),
                    "ordinary chat does not match NPC dialogue");
            assertFalse(RavengardMode.isEnabled(),
                    "ordinary chat leaves Ravengard auto-detection disabled");
            assertFalse(RavengardTextGate.matchesNpcDialogue(
                            "TSP [1/4] Wayland: internal trace"),
                    "TSP trace does not enable Ravengard detection");
            assertFalse(RavengardTextGate.matchesNpcDialogue(
                            "{\"format\":\"HYBRID\",\"template\":\"...\"}"),
                    "debug JSON does not enable Ravengard detection");
            assertFalse(RavengardMode.isEnabled(),
                    "debug text leaves Ravengard auto-detection disabled");
        } finally {
            modeState.restore();
        }
    }

    private static void testTranslationGate() {
        var time = new java.util.concurrent.atomic.AtomicLong();
        RavengardTranslationGate gate = new RavengardTranslationGate(32, time::get);
        assertEquals(RavengardTranslationGate.Claim.SKIP, gate.claim(""),
                "blank key is skipped");
        assertEquals(RavengardTranslationGate.Claim.SUBMIT, gate.claim("dialogue"),
                "first key submits");
        assertEquals(RavengardTranslationGate.Claim.IN_FLIGHT, gate.claim("dialogue"),
                "duplicate key is in flight");
        assertTrue(gate.complete("dialogue"), "in-flight key completes");
        assertEquals(RavengardTranslationGate.Claim.SKIP, gate.claim("dialogue"),
                "completed key is skipped");
        assertFalse(gate.complete("dialogue"),
                "completed key cannot complete twice");
        assertEquals(RavengardTranslationGate.Claim.SUBMIT, gate.claim("tooltip"),
                "second key submits independently");
        assertTrue(gate.fail("tooltip"), "failed key enters cooldown");
        assertEquals(RavengardTranslationGate.Claim.SKIP, gate.claim("tooltip"),
                "failure cannot trigger a request on every render");
        time.set(java.util.concurrent.TimeUnit.SECONDS.toNanos(10));
        assertEquals(RavengardTranslationGate.Claim.SUBMIT, gate.claim("tooltip"),
                "failed key can be retried");
        assertTrue(gate.isInFlight("tooltip"), "retried key is in flight");
        gate.clear();
        assertEquals(0, gate.size(), "clear removes all keys");
    }

    private static void testConcurrentClaims() throws Exception {
        RavengardTranslationGate gate = new RavengardTranslationGate();
        int workers = 16;
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(workers);
        AtomicInteger submitted = new AtomicInteger();
        List<RavengardTranslationGate.Claim> claims = new ArrayList<>();
        Object lock = new Object();
        for (int i = 0; i < workers; i++) {
            executor.submit(() -> {
                try {
                    start.await();
                    RavengardTranslationGate.Claim claim = gate.claim("same-batch-key");
                    synchronized (lock) {
                        claims.add(claim);
                    }
                    if (claim == RavengardTranslationGate.Claim.SUBMIT) {
                        submitted.incrementAndGet();
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS),
                "concurrent claim test completed");
        executor.shutdownNow();
        assertEquals(1, submitted.get(),
                "only one concurrent claim submits");
        assertEquals(workers, claims.size(),
                "all concurrent claims returned");
        assertTrue(claims.contains(RavengardTranslationGate.Claim.IN_FLIGHT),
                "duplicate concurrent claims report in-flight");
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    private static void assertFalse(boolean value, String message) {
        if (value) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(
                    message + ": expected=" + expected + ", actual=" + actual);
        }
    }

    /**
     * Isolates the mode tests from Fabric Loader's client-only config directory.
     * The pure JVM Gradle task does not start a Loader environment, so asking
     * {@link ModConfig#get()} to load from disk would make this regression test
     * fail before it can exercise the gate.
     */
    private static final class ModeStateSnapshot {
        private final Field instanceField;
        private final ModConfig originalConfig;
        private final ModConfig testConfig;
        private final boolean originalManualMode;
        private final boolean originalAutoDetection;

        private ModeStateSnapshot(Field instanceField, ModConfig originalConfig,
                                  ModConfig testConfig, boolean originalManualMode,
                                  boolean originalAutoDetection) {
            this.instanceField = instanceField;
            this.originalConfig = originalConfig;
            this.testConfig = testConfig;
            this.originalManualMode = originalManualMode;
            this.originalAutoDetection = originalAutoDetection;
        }

        private static ModeStateSnapshot capture() {
            try {
                Field instanceField = ModConfig.class.getDeclaredField("instance");
                instanceField.setAccessible(true);
                ModConfig originalConfig = (ModConfig) instanceField.get(null);
                ModConfig testConfig = originalConfig;
                if (testConfig == null) {
                    Constructor<ModConfig> constructor = ModConfig.class
                            .getDeclaredConstructor();
                    constructor.setAccessible(true);
                    testConfig = constructor.newInstance();
                    instanceField.set(null, testConfig);
                }

                boolean originalManualMode = testConfig.ravengardMode;
                testConfig.ravengardMode = false;
                boolean originalAutoDetection = RavengardMode.isEnabled();
                RavengardMode.clearAutoDetection();
                return new ModeStateSnapshot(instanceField, originalConfig, testConfig,
                        originalManualMode, originalAutoDetection);
            } catch (ReflectiveOperationException exception) {
                throw new AssertionError(
                        "unable to isolate ModConfig for Ravengard gate test", exception);
            }
        }

        private void restore() {
            try {
                testConfig.ravengardMode = originalManualMode;
                RavengardMode.clearAutoDetection();
                if (originalAutoDetection) {
                    RavengardMode.observeBossBar("Ravengard");
                }
                instanceField.set(null, originalConfig);
            } catch (IllegalAccessException exception) {
                throw new AssertionError(
                        "unable to restore ModConfig after Ravengard gate test", exception);
            }
        }
    }
}
