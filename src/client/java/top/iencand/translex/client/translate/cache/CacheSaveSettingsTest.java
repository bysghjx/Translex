package top.iencand.translex.client.translate.cache;

import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.model.TermDictionary;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.*;

/** Real cache files with a manual clock: no minute-long sleeps or network calls. */
public final class CacheSaveSettingsTest {
    public static void main(String[] args) throws Exception {
        var constructor = ModConfig.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        var instance = ModConfig.class.getDeclaredField("instance");
        instance.setAccessible(true);
        Object previous = instance.get(null);
        Path root = Files.createTempDirectory("translex-save-settings-");
        try {
            ModConfig config = constructor.newInstance();
            instance.set(null, config);
            testStartupDisabled(root.resolve("startup"), config);
            testSwitchesAndIntervals(root.resolve("switches"), config);
            testFailures(root.resolve("failures"), config);
            testDictionary(root.resolve("dictionary"), config);
            testWriteAndDisable(root.resolve("concurrent"), config);
            check(ModConfig.clampPeriodicSaveInterval(Long.MIN_VALUE) == 1200, "minimum clamp");
            check(ModConfig.clampPeriodicSaveInterval(Long.MAX_VALUE) == 240000, "no int overflow");
            check(ModConfig.clampPeriodicSaveInterval(24000) == 24000, "default unchanged");
            System.out.println("CacheSaveSettingsTest: all scenarios passed");
        } finally {
            instance.set(null, previous);
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void testStartupDisabled(Path dir, ModConfig config) {
        config.enableCachePersistence = false;
        config.enablePeriodicSave = true;
        config.cacheMaxEntries = 100;
        ManualScheduler clock = new ManualScheduler();
        CountingCache cache = new CountingCache();
        TranslationCacheManager manager = new TranslationCacheManager(cache, clock);
        try {
            manager.init(dir.toFile());
            check(clock.tasks.isEmpty() && cache.loads == 0, "disabled startup has no task or disk load");
            for (int i = 0; i < 150; i++) manager.putByCacheKey("memory:" + i, "value");
            check(cache.size() == 100 && !cache.hasPendingChanges(), "startup memory is bounded");
            manager.forceSave();
            check(!Files.exists(dir), "disabled force save creates no directory");
        } finally { manager.shutdown(); }
        check(!Files.exists(dir), "disabled shutdown creates no directory");

        try (TranslationCache seed = new TranslationCache()) {
            seed.load(dir.toFile());
            seed.putByNormKey("same", "disk");
            seed.putByNormKey("disk-only", "preserved");
            check(seed.savePendingChanges(), "seed saved");
        }
        clock = new ManualScheduler();
        cache = new CountingCache();
        manager = new TranslationCacheManager(cache, clock);
        try {
            manager.init(dir.toFile());
            manager.putByCacheKey("same", "session");
            config.enableCachePersistence = true;
            manager.applyConfig(config);
            check("session".equals(manager.getByCacheKey("same")), "session overrides disk on first enable");
            check("preserved".equals(manager.getByCacheKey("disk-only")), "first enable reads old cache");
            check(cache.loads == 1 && clock.activeCount() == 1, "first enable initializes and schedules once");
            clock.latest().run();
            check(!cache.hasPendingChanges(), "automatic save flushed merged entries");
        } finally { manager.shutdown(); }
        diskValue(dir, "same", "session");
    }

    private static void testSwitchesAndIntervals(Path dir, ModConfig config) {
        config.enableCachePersistence = true;
        config.enablePeriodicSave = true;
        config.periodicSaveInterval = 24000;
        ManualScheduler clock = new ManualScheduler();
        CountingCache cache = new CountingCache();
        TranslationCacheManager manager = new TranslationCacheManager(cache, clock);
        try {
            check(clock.tasks.isEmpty(), "constructor does not start a timer");
            manager.init(dir.toFile());
            ManualTask original = clock.latest();
            check(original.delayMillis == 1_200_000, "ticks converted to wall-clock milliseconds");
            manager.applyConfig(config);
            check(clock.tasks.size() == 1, "unrelated reload preserves deadline");
            config.periodicSaveInterval = 1200;
            manager.applyConfig(config);
            check(original.isCancelled() && clock.latest().delayMillis == 60_000, "interval rescheduled");
            manager.putByCacheKey("value", "one");
            original.run();
            check(cache.saves == 0, "obsolete queued callback cannot save");
            clock.latest().run();
            diskValue(dir, "value", "one");

            config.enablePeriodicSave = false;
            manager.applyConfig(config);
            manager.putByCacheKey("value", "two");
            int saves = cache.saves;
            clock.latest().run();
            check(cache.saves == saves && cache.hasPendingChanges(), "periodic off retains dirty entries");
            manager.forceSave();
            diskValue(dir, "value", "two");

            config.enableCachePersistence = false;
            manager.applyConfig(config);
            manager.removeByCacheKey("value");
            for (int i = 0; i < 150; i++) manager.putByCacheKey("paused:" + i, "retained");
            saves = cache.saves;
            manager.forceSave();
            check(cache.saves == saves && cache.hasPendingChanges(), "persistence off blocks force save");
            diskValue(dir, "value", "two");
            config.enableCachePersistence = true;
            manager.applyConfig(config);
            check(cache.loads == 1, "resume never reloads over pending changes");
            check(clock.activeCount() == 0, "periodic remains disabled after resume");
            manager.forceSave();
            diskValue(dir, "value", null);
            diskValue(dir, "paused:0", "retained");
            for (int i = 0; i < 6; i++) {
                config.enablePeriodicSave = !config.enablePeriodicSave;
                manager.applyConfig(config);
                check(clock.activeCount() == (config.enablePeriodicSave ? 1 : 0), "one active timer after toggles");
            }
            manager.putByCacheKey("exit", "final save");
        } finally { manager.shutdown(); }
        diskValue(dir, "exit", "final save");
        int saves = cache.saves;
        manager.shutdown();
        manager.applyConfig(config);
        clock.latest().run();
        check(cache.saves == saves && clock.activeCount() == 0, "shutdown is final and idempotent");

        cache = new CountingCache();
        manager = new TranslationCacheManager(cache, new ManualScheduler());
        try {
            manager.init(dir.toFile());
            manager.putByCacheKey("exit", "must not save");
            config.enableCachePersistence = false;
            manager.applyConfig(config);
        } finally { manager.shutdown(); }
        diskValue(dir, "exit", "final save");
    }

    private static void testFailures(Path dir, ModConfig config) throws Exception {
        config.enableCachePersistence = true;
        config.enablePeriodicSave = true;
        config.periodicSaveInterval = -1;
        Files.writeString(dir, "blocks directory creation");
        ManualScheduler clock = new ManualScheduler();
        CountingCache cache = new CountingCache();
        TranslationCacheManager manager = new TranslationCacheManager(cache, clock);
        try {
            manager.init(dir.toFile());
            check(!cache.isInitialized(), "failed initialization remains retryable");
            manager.putByCacheKey("retry", "ok");
            Files.delete(dir);
            clock.latest().run();
            check(cache.isInitialized(), "next cycle retries initialization");
            diskValue(dir, "retry", "ok");
            manager.putByCacheKey("retry", "updated");
            cache.failWrite = true;
            clock.latest().run();
            check(cache.hasPendingChanges(), "I/O failure retains dirty entries");
            cache.failWrite = false;
            cache.throwOnce = true;
            clock.latest().run();
            check(cache.hasPendingChanges() && clock.activeCount() == 1, "runtime failure does not stop timer");
            clock.latest().run();
            diskValue(dir, "retry", "updated");
        } finally { manager.shutdown(); }
    }

    private static void testDictionary(Path dir, ModConfig config) throws Exception {
        config.enableCachePersistence = true;
        config.enablePeriodicSave = true;
        ManualScheduler clock = new ManualScheduler();
        TranslationCacheManager manager = new TranslationCacheManager(new TranslationCache(), clock);
        Path dictionaryFile = dir.resolve("term_dict.json");
        try {
            manager.init(dir.resolve("translation_cache.json").toFile());
            TermDictionary.get().learn("Save Settings Test Term", "保存设置测试词条");
            clock.latest().run();
            String saved = Files.readString(dictionaryFile);
            check(saved.contains("Save Settings Test Term"), "periodic save includes learned terms");
            TermDictionary.get().learn("Retry Dictionary Test", "词典重试");
            Files.move(dictionaryFile, dir.resolve("term.previous"));
            Files.createDirectory(dictionaryFile);
            try {
                check(!TermDictionary.get().save(), "failed dictionary write is reported");
            } finally {
                Files.delete(dictionaryFile);
                Files.move(dir.resolve("term.previous"), dictionaryFile);
            }
            manager.forceSave();
            saved = Files.readString(dictionaryFile);
            check(saved.contains("Retry Dictionary Test"), "dictionary failure keeps a retryable change");
            config.enableCachePersistence = false;
            manager.applyConfig(config);
            TermDictionary.get().learn("Paused Settings Test Term", "暂停设置测试词条");
            manager.forceSave();
            manager.saveTermDictionary();
            check(saved.equals(Files.readString(dictionaryFile)), "persistence off also pauses dictionary");
            config.enableCachePersistence = true;
            config.enablePeriodicSave = false;
            manager.applyConfig(config);
        } finally { manager.shutdown(); }
        String saved = Files.readString(dictionaryFile);
        check(saved.contains("Paused Settings Test Term"), "shutdown saves learned terms with timer off");
        TermDictionary.get().learn("Closed Settings Test Term", "关闭设置测试词条");
        manager.saveTermDictionary();
        check(saved.equals(Files.readString(dictionaryFile)), "closed manager cannot write dictionary");
    }

    private static void testWriteAndDisable(Path dir, ModConfig config) throws Exception {
        config.enableCachePersistence = true;
        config.enablePeriodicSave = true;
        ManualScheduler clock = new ManualScheduler();
        CountingCache cache = new CountingCache();
        TranslationCacheManager manager = new TranslationCacheManager(cache, clock);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            manager.init(dir.toFile());
            manager.putByCacheKey("race", "saved");
            cache.writeStarted = new CountDownLatch(1);
            cache.continueWrite = new CountDownLatch(1);
            Future<?> save = workers.submit(clock.latest()::run);
            check(cache.writeStarted.await(5, TimeUnit.SECONDS), "writer started");
            config.enableCachePersistence = false;
            Future<?> disable = workers.submit(() -> manager.applyConfig(config));
            cache.continueWrite.countDown();
            save.get(5, TimeUnit.SECONDS);
            disable.get(5, TimeUnit.SECONDS);
            manager.putByCacheKey("race", "unsaved");
            clock.latest().run();
            manager.forceSave();
            diskValue(dir, "race", "saved");
        } finally {
            if (cache.continueWrite != null) cache.continueWrite.countDown();
            workers.shutdownNow();
            manager.shutdown();
        }
    }

    private static void diskValue(Path dir, String key, String expected) {
        try (TranslationCache reopened = new TranslationCache()) {
            reopened.load(dir.toFile());
            check(java.util.Objects.equals(expected, reopened.getByNormKey(key)), "disk value for " + key);
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static final class CountingCache extends TranslationCache {
        int loads, saves;
        boolean failWrite, throwOnce;
        CountDownLatch writeStarted, continueWrite;
        @Override public void load(File file) { loads++; super.load(file); }
        @Override public boolean savePendingChanges() {
            saves++;
            if (throwOnce) { throwOnce = false; throw new IllegalStateException("simulated task failure"); }
            return super.savePendingChanges();
        }
        @Override protected void replaceShard(Path temporary, Path target) throws java.io.IOException {
            if (failWrite) throw new java.io.IOException("simulated disk failure");
            if (writeStarted != null) {
                writeStarted.countDown();
                try {
                    if (!continueWrite.await(5, TimeUnit.SECONDS)) throw new java.io.IOException("writer timed out");
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new java.io.IOException(e); }
            }
            super.replaceShard(temporary, target);
        }
    }

    private static final class ManualScheduler extends ScheduledThreadPoolExecutor {
        final List<ManualTask> tasks = new ArrayList<>();
        ManualScheduler() { super(1); }
        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable action, long initial, long delay, TimeUnit unit) {
            check(initial == delay, "first save waits a full interval");
            ManualTask task = new ManualTask(action, unit.toMillis(delay));
            tasks.add(task);
            return task;
        }
        ManualTask latest() { return tasks.getLast(); }
        long activeCount() { return tasks.stream().filter(task -> !task.isCancelled()).count(); }
    }

    private static final class ManualTask extends FutureTask<Void> implements ScheduledFuture<Void> {
        final Runnable action;
        final long delayMillis;
        ManualTask(Runnable action, long delayMillis) { super(action, null); this.action = action; this.delayMillis = delayMillis; }
        // Intentionally also runs canceled callbacks to simulate a worker already dequeued at cancellation.
        @Override public void run() { action.run(); }
        @Override public long getDelay(TimeUnit unit) { return unit.convert(delayMillis, TimeUnit.MILLISECONDS); }
        @Override public int compareTo(Delayed other) { return Long.compare(getDelay(TimeUnit.MILLISECONDS), other.getDelay(TimeUnit.MILLISECONDS)); }
    }
}
