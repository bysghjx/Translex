package top.iencand.translex.client.cloud;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.fabricmc.loader.api.FabricLoader;
import top.iencand.translex.client.config.ModConfig;

/** Downloads only user-selected public preset packages; all I/O runs on two daemon workers. */
public final class CloudPresetSync implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger("Translex/CloudPresets");
    private static final AtomicReference<CloudPresetSync> ACTIVE = new AtomicReference<>();

    private final Object lock = new Object();
    private final PresetClient client;
    private final CloudPresetDiskCache diskCache;
    private final CloudPresetLibrary library = new CloudPresetLibrary();
    private final ThreadPoolExecutor workers;
    private final Map<String, CloudModels.PresetData> loaded = new HashMap<>();
    private final List<Future<?>> tasks = new ArrayList<>();
    private Set<String> selectedIds = Set.of();
    private Map<String, CloudModels.PresetEntry> manifestEntries = Map.of();
    private long generation;
    private boolean enabled;
    private boolean closed;

    public CloudPresetSync() {
        this(new CloudClientAdapter(new CloudClient(CloudMetadataSync.PRODUCTION_ORIGIN)),
                FabricLoader.getInstance().getConfigDir().resolve("translex").resolve("cloud-cache"));
    }

    CloudPresetSync(PresetClient client, Path cacheDirectory) {
        this.client = Objects.requireNonNull(client, "client");
        this.diskCache = new CloudPresetDiskCache(cacheDirectory);
        AtomicInteger number = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "Translex-CloudPresets-" + number.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(CloudProtocol.MAX_PRESETS), factory);
        ACTIVE.set(this);
    }

    /** Applies enablement and selected IDs, hiding removed/disabled data immediately. */
    public void onConfigReload(ModConfig config) {
        Objects.requireNonNull(config, "config");
        configure(config.enableCloudPresetPackages, config.enabledCloudPresetIds);
    }

    void configure(boolean shouldEnable, List<String> ids) {
        synchronized (lock) {
            if (closed) return;
            enabled = shouldEnable;
            if (enabled && ids != null) {
                Set<String> validIds = new HashSet<>();
                for (String id : ids) {
                    if (id != null && id.matches("[a-z0-9_-]{1,64}")) validIds.add(id);
                }
                selectedIds = Set.copyOf(validIds);
            } else {
                selectedIds = Set.of();
            }
            generation++;
            cancelTasksLocked();
            if (!enabled) {
                loaded.clear();
                library.clear();
                return;
            }
            loaded.keySet().retainAll(selectedIds);
            publishLocked();
            queueSelectedLocked(generation);
        }
    }

    /** Called by CloudMetadataSync from its metadata worker, outside the metadata lock. */
    public void onMetadataSnapshot(CloudMetadataSync.Snapshot snapshot) {
        if (snapshot == null || snapshot.manifest() == null) return;
        synchronized (lock) {
            if (closed) return;
            TreeMap<String, CloudModels.PresetEntry> sorted = new TreeMap<>();
            for (CloudModels.PresetEntry entry : snapshot.manifest().presets()) sorted.put(entry.id(), entry);
            manifestEntries = Map.copyOf(sorted);
            diskCache.protectManifest(manifestEntries.values());
            if (!enabled) return;
            generation++;
            cancelTasksLocked();
            loaded.keySet().retainAll(selectedIds);
            loaded.keySet().retainAll(manifestEntries.keySet());
            publishLocked();
            queueSelectedLocked(generation);
        }
    }

    /** Thread-safe in-memory lookup. User-owned presets should be checked before this fallback. */
    public static List<String> find(String key) {
        CloudPresetSync sync = ACTIVE.get();
        return sync == null ? null : sync.library.find(key);
    }

    public static List<String> find(String key, String language) {
        CloudPresetSync sync = ACTIVE.get();
        return sync == null ? null : sync.library.find(key, language);
    }

    /** IDs from the most recently verified manifest, in deterministic order. */
    public static List<String> availablePackageIds() {
        CloudPresetSync sync = ACTIVE.get();
        if (sync == null) return List.of();
        synchronized (sync.lock) {
            return List.copyOf(new java.util.TreeSet<>(sync.manifestEntries.keySet()));
        }
    }

    /** Selected packages with a validated body currently active in memory. */
    public static List<String> loadedPackageIds() {
        CloudPresetSync sync = ACTIVE.get();
        return sync == null ? List.of() : sync.library.packageIds();
    }

    private void queueSelectedLocked(long taskGeneration) {
        if (!enabled || selectedIds.isEmpty() || manifestEntries.isEmpty()) return;
        for (String id : new java.util.TreeSet<>(selectedIds)) {
            CloudModels.PresetEntry entry = manifestEntries.get(id);
            if (entry == null) continue;
            tasks.add(workers.submit(() -> syncPackage(entry, taskGeneration)));
        }
    }

    private void syncPackage(CloudModels.PresetEntry entry, long taskGeneration) {
        try {
            CloudPresetDiskCache.Cached cached = diskCache.read(entry);
            if (cached != null) publishData(entry.id(), cached.data(), taskGeneration);
            if (cached != null && cached.freshAt(Instant.now())) return;

            // A miss means the on-disk payload is absent, corrupt, or for an older manifest digest.
            // Bypass shared HTTP caches in every such case.
            boolean digestChanged = cached == null;
            String etag = cached == null || digestChanged ? null : cached.etag();
            CloudClient.FetchResult<CloudModels.PresetData> result =
                    client.fetchPreset(entry, etag, digestChanged);
            if (result.notModified()) {
                if (cached == null) {
                    result = client.fetchPreset(entry, null, true);
                    if (result.notModified()) throw new IOException("Cloud returned 304 without a valid cached body");
                } else {
                    diskCache.revalidated(entry, result.etag(), result.maxAgeSeconds());
                    return;
                }
            }
            synchronized (lock) {
                if (closed || !enabled || generation != taskGeneration || !selectedIds.contains(entry.id())) return;
            }
            CloudModels.PresetData data = Objects.requireNonNull(result.value(), "preset data");
            byte[] body = Objects.requireNonNull(result.body(), "preset body");
            diskCache.write(entry, body, result.etag(), result.maxAgeSeconds());
            publishData(entry.id(), data, taskGeneration);
        } catch (Exception exception) {
            synchronized (lock) {
                if (closed || !enabled || generation != taskGeneration
                        || !selectedIds.contains(entry.id())) return;
            }
            LOGGER.log(Level.WARNING, "Cloud preset package failed: " + entry.id(), exception);
        }
    }

    private void publishData(String id, CloudModels.PresetData data, long taskGeneration) {
        synchronized (lock) {
            if (closed || !enabled || generation != taskGeneration || !selectedIds.contains(id)) return;
            loaded.put(id, data);
            publishLocked();
        }
    }

    private void publishLocked() {
        Map<String, CloudModels.PresetData> selected = new TreeMap<>();
        for (String id : selectedIds) {
            CloudModels.PresetData data = loaded.get(id);
            if (data != null) selected.put(id, data);
        }
        library.publish(selected);
    }

    private void cancelTasksLocked() {
        for (Future<?> task : tasks) task.cancel(true);
        tasks.clear();
        workers.purge();
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) return;
            closed = true;
            enabled = false;
            generation++;
            cancelTasksLocked();
            loaded.clear();
            library.clear();
            manifestEntries = Map.of();
        }
        ACTIVE.compareAndSet(this, null);
        workers.shutdownNow();
        client.close();
    }

    interface PresetClient extends AutoCloseable {
        CloudClient.FetchResult<CloudModels.PresetData> fetchPreset(
                CloudModels.PresetEntry entry, String etag, boolean revalidateSharedCaches) throws IOException;
        @Override void close();
    }

    private record CloudClientAdapter(CloudClient delegate) implements PresetClient {
        @Override
        public CloudClient.FetchResult<CloudModels.PresetData> fetchPreset(
                CloudModels.PresetEntry entry, String etag, boolean revalidateSharedCaches) throws IOException {
            return delegate.fetchPreset(entry, etag, revalidateSharedCaches);
        }
        @Override public void close() { delegate.close(); }
    }
}
