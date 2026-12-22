package top.iencand.translex.client.cloud;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Pure-JVM checks for separate, digest-bound cache persistence. */
public final class CloudPresetDiskCacheTest {
    private CloudPresetDiskCacheTest() { }

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("translex-cloud-preset-test");
        try {
            byte[] body = "{\"item#hash\":[\"translated\"]}".getBytes(StandardCharsets.UTF_8);
            String sha = CloudProtocol.sha256(body);
            CloudModels.PresetEntry entry = new CloudModels.PresetEntry(
                    "sample", "1", sha, body.length, "/api/v1/presets/sample");
            CloudPresetDiskCache cache = new CloudPresetDiskCache(directory);
            cache.write(entry, body, "\"etag-1\"", 300);

            CloudPresetDiskCache.Cached restored = cache.read(entry);
            assertTrue(restored != null, "cache entry restores");
            assertEquals(List.of("translated"), restored.data().find("item#hash"), "payload restores");
            assertEquals("\"etag-1\"", restored.etag(), "ETag restores");

            CloudModels.PresetEntry changedDigest = new CloudModels.PresetEntry(
                    "sample", "2", "0".repeat(64), body.length, "/api/v1/presets/sample");
            assertEquals(null, cache.read(changedDigest), "old digest is not reused for a new manifest version");
            Files.writeString(directory.resolve("my-notes.json"), "untouched");
            for (int index = 0; index < 5; index++) {
                byte[] data = ("{\"x\":[\"revision " + index + "\"]}").getBytes(StandardCharsets.UTF_8);
                var revision = new CloudModels.PresetEntry("sample", "v" + index, CloudProtocol.sha256(data),
                        data.length, "/api/v1/presets/sample");
                cache.protectManifest(List.of(revision));
                cache.write(revision, data, "etag-" + index, 300);
                assertTrue(cache.read(revision) != null, "new version remains readable");
            }
            try (var files = Files.list(directory)) {
                assertEquals(4L, files.filter(f -> f.getFileName().toString().startsWith("sample.")).count(),
                        "retain at most two versions per package");
            }
            assertEquals("untouched", Files.readString(directory.resolve("my-notes.json")), "unrelated files left intact");
            cache.protectManifest(List.of(entry));
            cache.write(entry, body, "etag-current", 300);
            Path bodyPath = directory.resolve(entry.id() + "." + entry.sha256() + ".json");
            Files.writeString(bodyPath, "{\"item#hash\":[\"tampered\"]}");
            assertEquals(null, cache.read(entry), "modified cache body is rejected");
            try (var files = Files.list(directory)) {
                assertTrue(files.allMatch(path -> path.startsWith(directory)),
                        "cache stays inside its dedicated directory");
            }
            System.out.println("All CloudPresetDiskCache tests passed.");
        } finally {
            try (var files = Files.walk(directory)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (Exception exception) {
                        throw new RuntimeException(exception);
                    }
                });
            }
        }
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
