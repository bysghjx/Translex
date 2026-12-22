package top.iencand.translex.client.cloud;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Pure-JVM checks for bounded background work and immediate disable behavior. */
public final class CloudPresetSyncTest {
    private CloudPresetSyncTest() { }

    public static void main(String[] args) throws Exception {
        testBoundedConcurrentDownloadsAndDisable();
        testPublishAndManifestRemoval();
        System.out.println("All CloudPresetSync tests passed.");
    }

    private static void testBoundedConcurrentDownloadsAndDisable() throws Exception {
        Path directory = Files.createTempDirectory("translex-cloud-sync-test");
        BlockingClient client = new BlockingClient();
        try (CloudPresetSync sync = new CloudPresetSync(client, directory)) {
            List<CloudModels.PresetEntry> entries = new ArrayList<>();
            for (String id : List.of("one", "two", "three")) entries.add(client.entry(id));
            sync.configure(false, List.of("one"));
            sync.onMetadataSnapshot(new CloudMetadataSync.Snapshot(null, null,
                    new CloudModels.Manifest(1, entries), null, null, "manifest-etag", Instant.now()));

            assertEquals(List.of("one", "three", "two"), CloudPresetSync.availablePackageIds(),
                    "metadata is visible with downloads disabled");
            assertEquals(0, client.active.get(), "no unsolicited package downloads");
            sync.configure(true, List.of("one", "two", "three"));
            assertTrue(client.twoRequestsStarted.await(3, TimeUnit.SECONDS),
                    "two workers start downloads concurrently");
            assertEquals(2, client.maximumActive.get(), "download concurrency is capped at two");
            assertEquals(List.of("one", "three", "two"), CloudPresetSync.availablePackageIds(),
                    "available IDs follow deterministic order");

            sync.configure(false, List.of());
            assertEquals(null, CloudPresetSync.find("key#hash"), "disable hides Cloud data immediately");
            sync.onMetadataSnapshot(new CloudMetadataSync.Snapshot(null, null,
                    new CloudModels.Manifest(1, List.of()), null, null, "removed", Instant.now()));
            assertEquals(List.of(), CloudPresetSync.availablePackageIds(), "removals update without downloads");
            client.release.countDown();
        } finally {
            client.release.countDown();
            try (var files = Files.walk(directory)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (IOException exception) {
                        throw new RuntimeException(exception);
                    }
                });
            }
        }
    }

    private static void testPublishAndManifestRemoval() throws Exception {
        Path directory = Files.createTempDirectory("translex-cloud-sync-publish-test");
        BlockingClient client = new BlockingClient();
        client.release.countDown();
        try (CloudPresetSync sync = new CloudPresetSync(client, directory)) {
            sync.configure(true, List.of("one"));
            sync.onMetadataSnapshot(new CloudMetadataSync.Snapshot(null, null,
                    new CloudModels.Manifest(1, List.of(client.entry("one"))),
                    null, null, "manifest-etag", Instant.now()));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (CloudPresetSync.find("key#hash") == null && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(List.of("one"), CloudPresetSync.find("key#hash"),
                    "downloaded package becomes available to tooltip lookup");
            sync.onMetadataSnapshot(new CloudMetadataSync.Snapshot(null, null,
                    new CloudModels.Manifest(1, List.of()),
                    null, null, "empty-manifest-etag", Instant.now()));
            assertEquals(null, CloudPresetSync.find("key#hash"),
                    "removed manifest package is hidden immediately");
        } finally {
            try (var files = Files.walk(directory)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (IOException exception) {
                        throw new RuntimeException(exception);
                    }
                });
            }
        }
    }

    private static final class BlockingClient implements CloudPresetSync.PresetClient {
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger maximumActive = new AtomicInteger();
        private final CountDownLatch twoRequestsStarted = new CountDownLatch(2);
        private final CountDownLatch release = new CountDownLatch(1);

        CloudModels.PresetEntry entry(String id) {
            byte[] body = ("{\"key#hash\":[\"" + id + "\"]}").getBytes(StandardCharsets.UTF_8);
            return new CloudModels.PresetEntry(id, "1", CloudProtocol.sha256(body), body.length,
                    "/api/v1/presets/" + id);
        }

        @Override
        public CloudClient.FetchResult<CloudModels.PresetData> fetchPreset(
                CloudModels.PresetEntry entry, String etag, boolean revalidateSharedCaches) throws IOException {
            int nowActive = active.incrementAndGet();
            maximumActive.accumulateAndGet(nowActive, Math::max);
            twoRequestsStarted.countDown();
            try {
                if (!release.await(3, TimeUnit.SECONDS)) throw new IOException("test release timed out");
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("test request interrupted", exception);
            } finally {
                active.decrementAndGet();
            }
            byte[] body = ("{\"key#hash\":[\"" + entry.id() + "\"]}").getBytes(StandardCharsets.UTF_8);
            return CloudClient.FetchResult.modified(
                    CloudProtocol.parsePreset(body, entry, CloudProtocol.sha256(body)),
                    "\"" + entry.id() + "\"", 300, entry.sha256(), body);
        }

        @Override public void close() { release.countDown(); }
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
