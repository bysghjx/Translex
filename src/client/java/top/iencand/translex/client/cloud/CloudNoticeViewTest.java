package top.iencand.translex.client.cloud;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.List;

/** Pure JVM checks for the read-only Cloud notice view. */
public final class CloudNoticeViewTest {

    private CloudNoticeViewTest() {
    }

    public static void main(String[] args) {
        verifyExpiryFilteringAndVersionFields();
        verifyEmptySnapshot();
        verifyActiveSyncStaticLifecycle();
        System.out.println("All CloudNoticeView tests passed.");
    }

    private static void verifyExpiryFilteringAndVersionFields() {
        Instant now = Instant.parse("2026-09-23T00:00:00Z");
        CloudModels.Announcement active = announcement("active", now.plusSeconds(60));
        CloudModels.Announcement expired = announcement("expired", now);
        CloudMetadataSync.Snapshot snapshot = snapshot(
                new CloudModels.VersionInfo("2.1.0", "2.0.0", true,
                        URI.create("https://example.com/download"),
                        URI.create("https://example.com/changelog"), now),
                new CloudModels.Announcements(List.of(active, expired)));

        CloudNoticeView view = CloudNoticeView.fromSnapshot(snapshot, now);
        assertEquals("2.1.0", view.latestVersion(), "latest version is exposed verbatim");
        assertEquals("2.0.0", view.minimumSupported(), "minimum version is exposed verbatim");
        assertEquals(Boolean.TRUE, view.recommended(), "recommendation flag is exposed verbatim");
        assertEquals(URI.create("https://example.com/download"), view.downloadUrl(),
                "validated download URL is exposed verbatim");
        assertEquals(URI.create("https://example.com/changelog"), view.changelogUrl(),
                "validated changelog URL is exposed verbatim");
        assertEquals(List.of(active), view.announcements(), "expired announcements are filtered");
    }

    private static void verifyEmptySnapshot() {
        CloudNoticeView view = CloudNoticeView.fromSnapshot(null);
        assertEquals(null, view.latestVersion(), "missing snapshot has no latest version");
        assertEquals(List.of(), view.announcements(), "missing snapshot has no announcements");

        CloudMetadataSync.Snapshot emptyParts = snapshot(null, new CloudModels.Announcements(List.of()));
        assertEquals(List.of(), CloudNoticeView.fromSnapshot(emptyParts).announcements(),
                "empty remote announcement list stays empty");
    }

    private static void verifyActiveSyncStaticLifecycle() {
        CloudMetadataSync sync = new CloudMetadataSync(() -> new UnusedClient());
        assertTrue(CloudMetadataSync.currentSnapshot() != null,
                "active sync exposes its in-memory snapshot");
        assertEquals(CloudMetadataSync.State.DISABLED, CloudMetadataSync.currentStatus().state(),
                "active sync exposes its in-memory status");
        assertEquals(null, CloudNoticeView.current().latestVersion(),
                "current notice view is safe before first refresh");
        assertEquals(CloudMetadataSync.State.DISABLED, CloudNoticeView.current().state(),
                "current notice view exposes active sync state");
        sync.close();
        assertEquals(null, CloudMetadataSync.currentSnapshot(), "closed sync has no current snapshot");
        assertEquals(null, CloudMetadataSync.currentStatus(), "closed sync has no current status");
        assertEquals(null, CloudNoticeView.current().state(), "closed sync has no current view state");
    }

    private static CloudMetadataSync.Snapshot snapshot(
            CloudModels.VersionInfo version, CloudModels.Announcements announcements) {
        return new CloudMetadataSync.Snapshot(version, announcements,
                new CloudModels.Manifest(1, List.of()), null, null, null, null);
    }

    private static CloudModels.Announcement announcement(String id, Instant expiresAt) {
        return new CloudModels.Announcement(id, CloudModels.Level.INFO,
                id, id, Instant.parse("2026-09-22T00:00:00Z"), expiresAt);
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }

    private static final class UnusedClient implements CloudMetadataSync.MetadataClient {
        @Override
        public CloudClient.FetchResult<CloudModels.VersionInfo> fetchVersion(String etag) throws IOException {
            throw new IOException("unused");
        }

        @Override
        public CloudClient.FetchResult<CloudModels.Announcements> fetchAnnouncements(String etag)
                throws IOException {
            throw new IOException("unused");
        }

        @Override
        public CloudClient.FetchResult<CloudModels.Manifest> fetchManifest(String etag) throws IOException {
            throw new IOException("unused");
        }

        @Override
        public void close() {
        }
    }
}
