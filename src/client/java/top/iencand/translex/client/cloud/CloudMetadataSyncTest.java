package top.iencand.translex.client.cloud;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Pure JVM lifecycle tests for opt-in metadata synchronization. */
public final class CloudMetadataSyncTest {

    private CloudMetadataSyncTest() {
    }

    public static void main(String[] args) throws Exception {
        verifyDisabledDoesNotCreateClientOrRequest();
        verifyEnabledRefreshPublishesOneCompleteSnapshot();
        verifyDisableClosesClientAndPreventsFurtherRefreshes();
        verifyFailedRefreshOnlyPublishesFailureState();
        System.out.println("All CloudMetadataSync tests passed.");
    }

    private static void verifyDisabledDoesNotCreateClientOrRequest() throws Exception {
        AtomicInteger created = new AtomicInteger();
        AtomicInteger requests = new AtomicInteger();
        try (CloudMetadataSync sync = new CloudMetadataSync(() -> {
            created.incrementAndGet();
            return new FakeClient(requests, false);
        })) {
            Thread.sleep(80);
            assertEquals(0, created.get(), "disabled sync does not create a Cloud client");
            assertEquals(0, requests.get(), "disabled sync does not make requests");
            assertEquals(CloudMetadataSync.State.DISABLED, sync.status().state(),
                    "disabled state is visible");
        }
    }

    private static void verifyEnabledRefreshPublishesOneCompleteSnapshot() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AtomicReference<FakeClient> clientRef = new AtomicReference<>();
        try (CloudMetadataSync sync = new CloudMetadataSync(() -> {
            FakeClient client = new FakeClient(requests, false);
            clientRef.set(client);
            return client;
        })) {
            sync.setEnabled(true);
            await(() -> sync.status().state() == CloudMetadataSync.State.READY,
                    "metadata refresh reaches ready state");
            CloudMetadataSync.Snapshot snapshot = sync.snapshot();
            assertTrue(snapshot.version() != null, "version is retained in snapshot");
            assertTrue(snapshot.announcements() != null, "announcements are retained in snapshot");
            assertTrue(snapshot.manifest() != null, "manifest is retained in snapshot");
            assertEquals(3, requests.get(), "one refresh fetches exactly three metadata resources");
            assertEquals("etag-version", snapshot.versionEtag(), "version ETag is retained");
            assertTrue(clientRef.get() != null, "enabled sync creates a client lazily");
        }
    }

    private static void verifyDisableClosesClientAndPreventsFurtherRefreshes() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AtomicReference<FakeClient> clientRef = new AtomicReference<>();
        CloudMetadataSync sync = new CloudMetadataSync(() -> {
            FakeClient client = new FakeClient(requests, false);
            clientRef.set(client);
            return client;
        });
        sync.setEnabled(true);
        await(() -> sync.status().state() == CloudMetadataSync.State.READY,
                "refresh completes before disable");
        int beforeDisable = requests.get();
        sync.setEnabled(false);
        Thread.sleep(80);
        assertTrue(clientRef.get().closed, "disabling closes the metadata client");
        assertEquals(beforeDisable, requests.get(), "disabled sync makes no later requests");
        assertEquals(CloudMetadataSync.State.DISABLED, sync.status().state(),
                "disabled state replaces refreshing state");
        sync.close();
    }

    private static void verifyFailedRefreshOnlyPublishesFailureState() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        try (CloudMetadataSync sync = new CloudMetadataSync(
                () -> new FakeClient(requests, true))) {
            sync.setEnabled(true);
            await(() -> sync.status().state() == CloudMetadataSync.State.FAILED,
                    "failed refresh reaches failure state");
            assertTrue(sync.snapshot().version() == null,
                    "failed refresh does not publish a partial snapshot");
            assertEquals(1, sync.status().consecutiveFailures(),
                    "failed refresh increments the failure count");
        }
    }

    private static void await(Check check, String message) throws Exception {
        long deadline = System.nanoTime() + 2_000_000_000L;
        while (System.nanoTime() < deadline) {
            if (check.ok()) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError(message + " (timed out)");
    }

    private static byte[] emptyBody() {
        return new byte[] {'{', '}'};
    }

    private static CloudClient.FetchResult<CloudModels.VersionInfo> version() {
        return CloudClient.FetchResult.modified(
                new CloudModels.VersionInfo(
                        "2.0.0-for26.1.2", "2.0.0-for26.1.2", false,
                        URI.create("https://example.com/download"),
                        URI.create("https://example.com/changelog"),
                        Instant.parse("2026-09-22T00:00:00Z")),
                "etag-version", 3600, "sha-version", emptyBody());
    }

    private static CloudClient.FetchResult<CloudModels.Announcements> announcements() {
        return CloudClient.FetchResult.modified(
                new CloudModels.Announcements(java.util.List.of()),
                "etag-announcements", 3600, "sha-announcements", emptyBody());
    }

    private static CloudClient.FetchResult<CloudModels.Manifest> manifest() {
        return CloudClient.FetchResult.modified(
                new CloudModels.Manifest(1, java.util.List.of()),
                "etag-manifest", 3600, "sha-manifest", emptyBody());
    }

    private static final class FakeClient implements CloudMetadataSync.MetadataClient {
        private final AtomicInteger requests;
        private final boolean fail;
        private volatile boolean closed;

        private FakeClient(AtomicInteger requests, boolean fail) {
            this.requests = requests;
            this.fail = fail;
        }

        @Override
        public CloudClient.FetchResult<CloudModels.VersionInfo> fetchVersion(String etag)
                throws IOException {
            ensureOpen();
            requests.incrementAndGet();
            if (fail) {
                throw new IOException("synthetic failure");
            }
            return version();
        }

        @Override
        public CloudClient.FetchResult<CloudModels.Announcements> fetchAnnouncements(String etag)
                throws IOException {
            ensureOpen();
            requests.incrementAndGet();
            return announcements();
        }

        @Override
        public CloudClient.FetchResult<CloudModels.Manifest> fetchManifest(String etag)
                throws IOException {
            ensureOpen();
            requests.incrementAndGet();
            return manifest();
        }

        @Override
        public void close() {
            closed = true;
        }

        private void ensureOpen() throws IOException {
            if (closed) {
                throw new IOException("client closed");
            }
        }
    }

    @FunctionalInterface
    private interface Check {
        boolean ok();
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }
}
