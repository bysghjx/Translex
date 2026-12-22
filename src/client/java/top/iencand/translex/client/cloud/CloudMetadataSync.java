package top.iencand.translex.client.cloud;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import top.iencand.translex.client.config.ModConfig;

/**
 * Opt-in, read-only synchronization of public Translex Cloud metadata.
 *
 * <p>The component owns one daemon scheduled worker. It publishes immutable
 * snapshots only after all three metadata resources have been fetched and
 * validated. No caller waits for the worker, and failures leave the previous
 * snapshot available.</p>
 */
public final class CloudMetadataSync implements AutoCloseable {

    public static final URI PRODUCTION_ORIGIN = URI.create("https://cloud.iencand.xyz");

    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/CloudMetadata");
    private static final long FAILURE_RETRY_SECONDS = 60;
    private static final int DEFAULT_REFRESH_SECONDS = 300;
    private static final AtomicReference<CloudMetadataSync> ACTIVE = new AtomicReference<>();

    private final Object lock = new Object();
    private final MetadataClientFactory clientFactory;
    private final ScheduledThreadPoolExecutor executor;
    private final CopyOnWriteArrayList<Consumer<Snapshot>> snapshotListeners = new CopyOnWriteArrayList<>();

    private volatile Snapshot snapshot = Snapshot.empty();
    private volatile Status status = Status.disabled();
    private MetadataClient client;
    private ScheduledFuture<?> scheduledRefresh;
    private long generation;
    private boolean enabled;
    private boolean refreshInFlight;
    private volatile boolean closed;

    public CloudMetadataSync() {
        this(() -> new CloudClientAdapter(new CloudClient(PRODUCTION_ORIGIN)));
    }

    CloudMetadataSync(MetadataClientFactory clientFactory) {
        this.clientFactory = Objects.requireNonNull(clientFactory, "clientFactory");
        AtomicInteger threadNumber = new AtomicInteger();
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable,
                    "Translex-CloudMetadata-" + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.executor = new ScheduledThreadPoolExecutor(1, threadFactory);
        this.executor.setRemoveOnCancelPolicy(true);
        this.executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        this.executor.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
        ACTIVE.set(this);
    }

    /** Applies the current config without blocking the caller. */
    public void onConfigReload(ModConfig config) {
        Objects.requireNonNull(config, "config");
        setEnabled(config.enableCloudMetadataSync
                || config.enableCloudPresetPackages
                || config.enableCloudNotices);
    }

    /** Registers a background-thread callback for each successfully published metadata snapshot. */
    public void addSnapshotListener(Consumer<Snapshot> listener) {
        snapshotListeners.add(Objects.requireNonNull(listener, "listener"));
        Snapshot current = snapshot;
        if (current.manifest() != null) {
            executor.execute(() -> listener.accept(current));
        }
    }

    /** Enables or disables metadata refresh. Intended for lifecycle and tests. */
    void setEnabled(boolean shouldEnable) {
        synchronized (lock) {
            if (closed) {
                return;
            }
            if (enabled == shouldEnable) {
                return;
            }
            enabled = shouldEnable;
            generation++;
            cancelScheduledRefreshLocked();
            closeClientLocked();
            refreshInFlight = false;
            if (!shouldEnable) {
                status = Status.disabled();
                LOGGER.info("Cloud metadata synchronization disabled");
                return;
            }
            client = clientFactory.create();
            status = Status.idle(snapshot.lastSuccessAt());
            scheduleRefreshLocked(0, generation);
            LOGGER.info("Cloud metadata synchronization enabled");
        }
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    public Status status() {
        return status;
    }

    /** Returns the active instance's latest in-memory snapshot, or {@code null} when absent/closed. */
    public static Snapshot currentSnapshot() {
        ActiveState current = currentState();
        return current == null ? null : current.snapshot();
    }

    /** Returns the active instance's in-memory status, or {@code null} when absent/closed. */
    public static Status currentStatus() {
        ActiveState current = currentState();
        return current == null ? null : current.status();
    }

    /** Returns snapshot and status from one active instance lifecycle observation. */
    public static ActiveState currentState() {
        CloudMetadataSync active = ACTIVE.get();
        if (active == null || active.closed) {
            return null;
        }
        Snapshot snapshot = active.snapshot;
        Status status = active.status;
        if (active.closed || ACTIVE.get() != active) {
            return null;
        }
        return new ActiveState(snapshot, status);
    }

    private void refresh(long refreshGeneration) {
        MetadataClient activeClient;
        Snapshot previous;
        synchronized (lock) {
            if (closed || !enabled || refreshGeneration != generation) {
                return;
            }
            scheduledRefresh = null;
            if (refreshInFlight) {
                return;
            }
            refreshInFlight = true;
            activeClient = client;
            previous = snapshot;
            status = Status.refreshing(previous.lastSuccessAt(), status.consecutiveFailures());
        }

        try {
            CloudClient.FetchResult<CloudModels.VersionInfo> version =
                    activeClient.fetchVersion(previous.versionEtag());
            CloudClient.FetchResult<CloudModels.Announcements> announcements =
                    activeClient.fetchAnnouncements(previous.announcementsEtag());
            CloudClient.FetchResult<CloudModels.Manifest> manifest =
                    activeClient.fetchManifest(previous.manifestEtag());

            CloudModels.VersionInfo versionValue = valueOrPrevious(
                    version, previous.version(), "version");
            CloudModels.Announcements announcementsValue = valueOrPrevious(
                    announcements, previous.announcements(), "announcements");
            CloudModels.Manifest manifestValue = valueOrPrevious(
                    manifest, previous.manifest(), "manifest");
            int nextDelay = minPositive(
                    version.maxAgeSeconds(), announcements.maxAgeSeconds(), manifest.maxAgeSeconds());
            Snapshot next = new Snapshot(
                    versionValue,
                    announcementsValue,
                    manifestValue,
                    requireEtag(version),
                    requireEtag(announcements),
                    requireEtag(manifest),
                    Instant.now());

            boolean published = false;
            synchronized (lock) {
                if (isCurrentLocked(refreshGeneration)) {
                    snapshot = next;
                    status = Status.ready(next.lastSuccessAt(), 0, null);
                    published = true;
                    LOGGER.info("Cloud metadata refreshed: {} announcements, {} presets",
                            next.announcements().announcements().size(), next.manifest().presets().size());
                }
            }
            if (published) {
                for (Consumer<Snapshot> listener : snapshotListeners) {
                    try {
                        listener.accept(next);
                    } catch (RuntimeException exception) {
                        LOGGER.warn("Cloud metadata snapshot listener failed", exception);
                    }
                }
            }
            scheduleAfterRefresh(refreshGeneration, nextDelay);
        } catch (Exception exception) {
            synchronized (lock) {
                if (isCurrentLocked(refreshGeneration)) {
                    Status old = status;
                    status = Status.failed(old.lastSuccessAt(), old.consecutiveFailures() + 1,
                            describe(exception));
                    LOGGER.warn("Cloud metadata refresh failed (attempt {}): {}",
                            status.consecutiveFailures(), status.error());
                }
            }
            scheduleAfterRefresh(refreshGeneration, (int) FAILURE_RETRY_SECONDS);
        } finally {
            synchronized (lock) {
                if (refreshGeneration == generation) {
                    refreshInFlight = false;
                }
            }
        }
    }

    private void scheduleAfterRefresh(long refreshGeneration, int delaySeconds) {
        synchronized (lock) {
            if (!isCurrentLocked(refreshGeneration) || scheduledRefresh != null) {
                return;
            }
            scheduleRefreshLocked(Math.max(1, delaySeconds), refreshGeneration);
        }
    }

    private void scheduleRefreshLocked(long delaySeconds, long refreshGeneration) {
        if (scheduledRefresh != null || closed || !enabled || refreshGeneration != generation) {
            return;
        }
        scheduledRefresh = executor.schedule(
                () -> refresh(refreshGeneration), delaySeconds, TimeUnit.SECONDS);
    }

    private boolean isCurrentLocked(long refreshGeneration) {
        return !closed && enabled && refreshGeneration == generation;
    }

    private void cancelScheduledRefreshLocked() {
        if (scheduledRefresh != null) {
            scheduledRefresh.cancel(true);
            scheduledRefresh = null;
        }
    }

    private void closeClientLocked() {
        if (client != null) {
            try {
                client.close();
            } catch (Exception ignored) {
                // Closing is best effort; the old generation is already invalid.
            }
            client = null;
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            enabled = false;
            generation++;
            cancelScheduledRefreshLocked();
            closeClientLocked();
            refreshInFlight = false;
            status = Status.closed();
        }
        executor.shutdownNow();
        ACTIVE.compareAndSet(this, null);
    }

    private static <T> T valueOrPrevious(
            CloudClient.FetchResult<T> result, T previous, String resource) throws IOException {
        if (result.notModified()) {
            if (previous == null) {
                throw new IOException("Cloud returned 304 for uncached " + resource);
            }
            return previous;
        }
        return Objects.requireNonNull(result.value(), resource + " response value");
    }

    private static String requireEtag(CloudClient.FetchResult<?> result) throws IOException {
        if (result.etag() == null || result.etag().isBlank()) {
            throw new IOException("Cloud returned an empty ETag");
        }
        return result.etag();
    }

    private static int minPositive(int... values) {
        int minimum = Integer.MAX_VALUE;
        for (int value : values) {
            if (value > 0) {
                minimum = Math.min(minimum, value);
            }
        }
        return minimum == Integer.MAX_VALUE ? DEFAULT_REFRESH_SECONDS : minimum;
    }

    private static String describe(Exception exception) {
        String message = exception.getMessage();
        return exception.getClass().getSimpleName()
                + (message == null || message.isBlank() ? "" : ": " + message);
    }

    public enum State {
        DISABLED,
        IDLE,
        REFRESHING,
        READY,
        FAILED,
        CLOSED
    }

    public record Status(
            State state,
            Instant lastAttemptAt,
            Instant lastSuccessAt,
            int consecutiveFailures,
            String error) {

        private static Status disabled() {
            return new Status(State.DISABLED, null, null, 0, null);
        }

        private static Status idle(Instant lastSuccessAt) {
            return new Status(State.IDLE, null, lastSuccessAt, 0, null);
        }

        private static Status refreshing(Instant lastSuccessAt, int failures) {
            return new Status(State.REFRESHING, Instant.now(), lastSuccessAt, failures, null);
        }

        private static Status ready(Instant lastSuccessAt, int failures, String error) {
            return new Status(State.READY, Instant.now(), lastSuccessAt, failures, error);
        }

        private static Status failed(Instant lastSuccessAt, int failures, String error) {
            return new Status(State.FAILED, Instant.now(), lastSuccessAt, failures, error);
        }

        private static Status closed() {
            return new Status(State.CLOSED, null, null, 0, null);
        }
    }

    public record Snapshot(
            CloudModels.VersionInfo version,
            CloudModels.Announcements announcements,
            CloudModels.Manifest manifest,
            String versionEtag,
            String announcementsEtag,
            String manifestEtag,
            Instant lastSuccessAt) {

        private static Snapshot empty() {
            return new Snapshot(null, null, null, null, null, null, null);
        }
    }

    public record ActiveState(Snapshot snapshot, Status status) {
    }

    @FunctionalInterface
    interface MetadataClientFactory {
        MetadataClient create();
    }

    interface MetadataClient extends AutoCloseable {
        CloudClient.FetchResult<CloudModels.VersionInfo> fetchVersion(String etag) throws IOException;

        CloudClient.FetchResult<CloudModels.Announcements> fetchAnnouncements(String etag) throws IOException;

        CloudClient.FetchResult<CloudModels.Manifest> fetchManifest(String etag) throws IOException;

        @Override
        void close();
    }

    private record CloudClientAdapter(CloudClient delegate) implements MetadataClient {
        @Override
        public CloudClient.FetchResult<CloudModels.VersionInfo> fetchVersion(String etag) throws IOException {
            return delegate.fetchVersion(etag);
        }

        @Override
        public CloudClient.FetchResult<CloudModels.Announcements> fetchAnnouncements(String etag) throws IOException {
            return delegate.fetchAnnouncements(etag);
        }

        @Override
        public CloudClient.FetchResult<CloudModels.Manifest> fetchManifest(String etag) throws IOException {
            return delegate.fetchManifest(etag);
        }

        @Override
        public void close() {
            delegate.close();
        }
    }
}
