package top.iencand.translex.client.cloud;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Pure JVM contract tests for the phase-1 Cloud transport and schema boundary. */
public final class CloudClientTest {

    private CloudClientTest() {
    }

    public static void main(String[] args) throws Exception {
        verifyStrictProtocolParsing();
        verifyMetadataAndConditionalRequest();
        verifyPresetIntegrityAndNoCacheHeader();
        verifyErrorRedirectAndOriginRejection();
        System.out.println("All CloudClient tests passed.");
    }

    private static void verifyStrictProtocolParsing() {
        byte[] version = bytes("""
                {"latest":"2.0.0-for26.1.2","minimumSupported":"2.0.0-for26.1.2",
                 "recommended":false,"downloadUrl":"https://example.com/download",
                 "changelogUrl":"https://example.com/changelog","updatedAt":"2026-09-22T00:00:00Z"}
                """);
        CloudModels.VersionInfo parsed = CloudProtocol.parseVersion(version);
        assertEquals("2.0.0-for26.1.2", parsed.latest(), "version latest parsed");

        byte[] announcements = bytes("""
                {"announcements":[{"id":"notice","level":"warning","title":"Title",
                "message":"Message","createdAt":"2026-09-21T00:00:00Z",
                "expiresAt":"2026-09-23T00:00:00Z"}]}
                """);
        CloudModels.Announcements notices = CloudProtocol.parseAnnouncements(announcements);
        assertEquals(1, notices.activeAt(Instant.parse("2026-09-22T00:00:00Z")).size(),
                "active announcement retained");
        assertEquals(0, notices.activeAt(Instant.parse("2026-09-24T00:00:00Z")).size(),
                "expired announcement filtered at display time");

        CloudModels.Announcements permanentNotices = CloudProtocol.parseAnnouncements(bytes("""
                {"announcements":[{"id":"permanent","level":"info","title":"Title",
                "message":"Message","createdAt":"2026-09-21T00:00:00Z"}]}
                """));
        assertEquals(1, permanentNotices.activeAt(Instant.parse("2027-09-22T00:00:00Z")).size(),
                "announcement may omit optional expiry");

        assertThrows(() -> CloudProtocol.parseVersion(bytes("""
                {"latest":"one","latest":"two","minimumSupported":"one","recommended":false,
                "downloadUrl":"https://example.com/d","changelogUrl":"https://example.com/c",
                "updatedAt":"2026-09-22T00:00:00Z"}
                """)), "duplicate keys rejected");
        assertThrows(() -> CloudProtocol.parseVersion(bytes("""
                {"latest":"one","minimumSupported":"one","recommended":false,
                "downloadUrl":"http://example.com/d","changelogUrl":"https://example.com/c",
                "updatedAt":"2026-09-22T00:00:00Z"}
                """)), "non-HTTPS release link rejected");
        assertThrows(() -> CloudProtocol.parseManifest(bytes(
                "{\"schemaVersion\":2,\"presets\":[]}")), "unknown manifest schema rejected");
    }

    private static void verifyMetadataAndConditionalRequest() throws Exception {
        byte[] body = bytes("""
                {"latest":"2.0.0-for26.1.2","minimumSupported":"2.0.0-for26.1.2",
                 "recommended":false,"downloadUrl":"https://example.com/download",
                 "changelogUrl":"https://example.com/changelog","updatedAt":"2026-09-22T00:00:00Z"}
                """);
        AtomicReference<String> receivedEtag = new AtomicReference<>();
        RecordingTransport transport = new RecordingTransport(
                response(200, body, "\"version-tag\"", 300),
                response(304, new byte[0], "\"version-tag\"", 300));
        try (CloudClient client = testClient(transport)) {
            CloudClient.FetchResult<CloudModels.VersionInfo> first = client.fetchVersion(null);
            assertTrue(!first.notModified(), "initial version fetch returns data");
            assertEquals("\"version-tag\"", first.etag(), "opaque ETag retained");
            assertEquals(300, first.maxAgeSeconds(), "metadata max-age parsed");
            assertTrue(transport.requests.getFirst().header("Authorization") == null,
                    "Cloud request sends no authorization header");

            CloudClient.FetchResult<CloudModels.VersionInfo> second = client.fetchVersion(first.etag());
            receivedEtag.set(transport.requests.getLast().header("If-None-Match"));
            assertTrue(second.notModified(), "conditional version fetch handles 304");
            assertEquals("\"version-tag\"", receivedEtag.get(), "If-None-Match sent verbatim");
            assertTrue(second.body() == null, "304 does not replace cached body");
        }
    }

    private static void verifyPresetIntegrityAndNoCacheHeader() throws Exception {
        byte[] preset = bytes("{\"ITEM#ABC\":[\"Name\",\"Damage: +250\"],\"EMPTY\":[]}");
        String digest = CloudProtocol.sha256(preset);
        CloudModels.PresetEntry entry = new CloudModels.PresetEntry(
                "items", "1", digest, preset.length, "/api/v1/presets/items");
        RecordingTransport transport = new RecordingTransport(
                response(200, preset, "\"preset-tag\"", 3600));
        try (CloudClient client = testClient(transport)) {
            CloudClient.FetchResult<CloudModels.PresetData> result =
                    client.fetchPreset(entry, null, true);
            assertEquals("no-cache", transport.requests.getFirst().header("Cache-Control"),
                    "manifest change forces cache revalidation");
            assertEquals("Name", result.value().find("ITEM#ABC").getFirst(),
                    "preset keeps original mixed-case item key");
            assertTrue(result.value().find("EMPTY") == null,
                    "empty arrays are treated as cache misses");
        }

        CloudModels.PresetEntry wrong = new CloudModels.PresetEntry(
                "items", "1", "0".repeat(64), preset.length, "/api/v1/presets/items");
        assertThrows(() -> CloudProtocol.parsePreset(preset, wrong, digest),
                "manifest digest mismatch rejected");
    }

    private static void verifyErrorRedirectAndOriginRejection() throws Exception {
        RecordingTransport serverError = new RecordingTransport(new Response.Builder()
                .request(new Request.Builder().url("http://127.0.0.1/").build())
                .protocol(Protocol.HTTP_1_1)
                .code(503)
                .message("Service Unavailable")
                .body(ResponseBody.create(new byte[0], null))
                .build());
        try (CloudClient client = testClient(serverError)) {
            assertCloudStatus(503, () -> client.fetchVersion(null),
                    "HTTP error is reported before cache headers are validated");
        }

        RecordingTransport transport = new RecordingTransport(new Response.Builder()
                .request(new Request.Builder().url("http://127.0.0.1/").build())
                .protocol(Protocol.HTTP_1_1)
                .code(302)
                .message("Found")
                .header("Location", "https://example.com/elsewhere")
                .body(ResponseBody.create(new byte[0], null))
                .build());
        try (CloudClient client = testClient(transport)) {
            assertThrows(() -> client.fetchVersion(null), "redirect rejected");
        }
        assertThrows(() -> new CloudClient(URI.create("http://example.com")),
                "production client rejects HTTP origin");
        assertThrows(() -> new CloudClient(URI.create("https://example.com/base")),
                "base URI path rejected");
    }

    private static CloudClient testClient(RecordingTransport transport) {
        return new CloudClient(URI.create("http://127.0.0.1"), true, transport);
    }

    private static Response response(int status, byte[] body, String etag, int maxAge) {
        Headers.Builder headers = new Headers.Builder()
                .add("Content-Type", "application/json; charset=utf-8")
                .add("ETag", etag)
                .add("Cache-Control", "public, max-age=" + maxAge);
        if (status != 304) {
            headers.add("X-Content-SHA256", CloudProtocol.sha256(body));
        }
        return new Response.Builder()
                .request(new Request.Builder().url("http://127.0.0.1/").build())
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message(status == 304 ? "Not Modified" : "OK")
                .headers(headers.build())
                .body(ResponseBody.create(body, MediaType.get("application/json")))
                .build();
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static void assertThrows(ThrowingRunnable runnable, String message) {
        try {
            runnable.run();
            throw new AssertionError(message + " (no exception thrown)");
        } catch (AssertionError error) {
            throw error;
        } catch (Exception expected) {
            // Expected.
        }
    }

    private static void assertCloudStatus(
            int expectedStatus, ThrowingRunnable runnable, String message) {
        try {
            runnable.run();
            throw new AssertionError(message + " (no exception thrown)");
        } catch (CloudClient.CloudException exception) {
            assertEquals(expectedStatus, exception.statusCode(), message);
        } catch (Exception exception) {
            throw new AssertionError(message + " (unexpected exception: " + exception + ")", exception);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class RecordingTransport implements CloudClient.Transport {
        private final Deque<Response> responses = new ArrayDeque<>();
        private final Deque<Request> requests = new ArrayDeque<>();

        private RecordingTransport(Response... responses) {
            this.responses.addAll(java.util.List.of(responses));
        }

        @Override
        public Response execute(Request request, java.time.Duration timeout) throws IOException {
            requests.addLast(request);
            Response template = responses.pollFirst();
            if (template == null) {
                throw new IOException("No fake response queued");
            }
            return template.newBuilder().request(request).build();
        }
    }
}
