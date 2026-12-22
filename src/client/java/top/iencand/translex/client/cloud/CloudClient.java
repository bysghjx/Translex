package top.iencand.translex.client.cloud;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Low-level, read-only client for public Translex Cloud resources.
 *
 * <p>This client never accepts an API key or translation text. It rejects
 * redirects and request bodies, and it does not run on a render or tooltip
 * thread by itself; the future Cloud service must call it from its bounded
 * background executor.</p>
 */
public final class CloudClient implements AutoCloseable {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration METADATA_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration PRESET_TIMEOUT = Duration.ofSeconds(10);

    private final URI baseUri;
    private final Transport transport;

    public CloudClient(URI baseUri) {
        this(baseUri, false, new OkHttpTransport());
    }

    CloudClient(URI baseUri, boolean allowHttpLoopback, Transport transport) {
        this.baseUri = validateBaseUri(baseUri, allowHttpLoopback);
        this.transport = Objects.requireNonNull(transport, "transport");
    }

    public FetchResult<CloudModels.VersionInfo> fetchVersion(String etag) throws IOException {
        return fetch("/api/v1/version", etag, false, CloudProtocol.MAX_METADATA_BYTES,
                METADATA_TIMEOUT, (bytes, ignored) -> CloudProtocol.parseVersion(bytes));
    }

    public FetchResult<CloudModels.Announcements> fetchAnnouncements(String etag) throws IOException {
        return fetch("/api/v1/announcements", etag, false, CloudProtocol.MAX_METADATA_BYTES,
                METADATA_TIMEOUT, (bytes, ignored) -> CloudProtocol.parseAnnouncements(bytes));
    }

    public FetchResult<CloudModels.Manifest> fetchManifest(String etag) throws IOException {
        return fetch("/api/v1/presets/manifest", etag, false, CloudProtocol.MAX_METADATA_BYTES,
                METADATA_TIMEOUT, (bytes, ignored) -> CloudProtocol.parseManifest(bytes));
    }

    public FetchResult<CloudModels.PresetData> fetchPreset(
            CloudModels.PresetEntry entry,
            String etag,
            boolean revalidateSharedCaches) throws IOException {
        Objects.requireNonNull(entry, "entry");
        return fetch(entry.url(), etag, revalidateSharedCaches, CloudProtocol.MAX_PRESET_BYTES,
                PRESET_TIMEOUT, (bytes, responseSha256) ->
                        CloudProtocol.parsePreset(bytes, entry, responseSha256));
    }

    private <T> FetchResult<T> fetch(
            String path,
            String etag,
            boolean revalidateSharedCaches,
            int maximumBytes,
            Duration timeout,
            BiFunction<byte[], String, T> parser) throws IOException {
        URI target = baseUri.resolve(path);
        requireSameOrigin(target);
        Request.Builder request = new Request.Builder()
                .url(target.toString())
                .get()
                .header("Accept", "application/json")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", "Translex-Cloud-Client/1");
        if (etag != null && !etag.isBlank()) {
            request.header("If-None-Match", etag);
        }
        if (revalidateSharedCaches) {
            request.header("Cache-Control", "no-cache");
        }

        try (Response response = transport.execute(request.build(), timeout)) {
            if (response.isRedirect()) {
                throw new CloudException("Cloud redirects are not accepted", response.code());
            }
            if (response.code() == 304) {
                String responseEtag = requiredHeader(response, "ETag");
                int maxAge = parseMaxAge(requiredHeader(response, "Cache-Control"), response.code());
                closeQuietly(response.body());
                return FetchResult.notModified(responseEtag, maxAge);
            }
            if (response.code() != 200) {
                throw new CloudException("Cloud returned HTTP " + response.code(), response.code());
            }
            String responseEtag = requiredHeader(response, "ETag");
            int maxAge = parseMaxAge(requiredHeader(response, "Cache-Control"), response.code());
            String contentType = response.header("Content-Type", "");
            if (!contentType.toLowerCase(Locale.ROOT).startsWith("application/json")) {
                throw new CloudException("Cloud returned a non-JSON response", response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new CloudException("Cloud returned no response body", response.code());
            }
            long declaredLength = body.contentLength();
            if (declaredLength > maximumBytes) {
                throw new CloudException("Cloud response exceeds the byte limit", response.code());
            }
            byte[] bytes;
            try (InputStream input = body.byteStream()) {
                bytes = readBounded(input, maximumBytes);
            }
            String contentSha256 = requiredHeader(response, "X-Content-SHA256");
            String actualSha256 = CloudProtocol.sha256(bytes);
            if (!actualSha256.equals(contentSha256)) {
                throw new CloudException("Cloud response digest mismatch", response.code());
            }
            T value;
            try {
                value = parser.apply(bytes, contentSha256);
            } catch (IllegalArgumentException exception) {
                throw new CloudException("Cloud response validation failed: " + exception.getMessage(),
                        response.code(), exception);
            }
            return FetchResult.modified(value, responseEtag, maxAge, contentSha256, bytes);
        }
    }

    private void requireSameOrigin(URI target) {
        if (!Objects.equals(baseUri.getScheme(), target.getScheme())
                || !Objects.equals(baseUri.getHost(), target.getHost())
                || effectivePort(baseUri) != effectivePort(target)) {
            throw new IllegalArgumentException("Cloud resource must remain on the configured origin");
        }
    }

    private static URI validateBaseUri(URI uri, boolean allowHttpLoopback) {
        Objects.requireNonNull(uri, "baseUri");
        String scheme = uri.getScheme();
        boolean secure = "https".equalsIgnoreCase(scheme);
        boolean localTest = allowHttpLoopback
                && "http".equalsIgnoreCase(scheme)
                && ("127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost()));
        if ((!secure && !localTest)
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || uri.getPath().equals("/"))) {
            throw new IllegalArgumentException("Cloud base URI must be an HTTPS origin");
        }
        return URI.create(uri.getScheme() + "://" + uri.getAuthority());
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static String requiredHeader(Response response, String name) throws CloudException {
        String value = response.header(name);
        if (value == null || value.isBlank()) {
            throw new CloudException("Cloud response is missing " + name, response.code());
        }
        return value;
    }

    private static int parseMaxAge(String cacheControl, int statusCode) throws CloudException {
        for (String directive : cacheControl.split(",")) {
            String trimmed = directive.trim();
            if (trimmed.regionMatches(true, 0, "max-age=", 0, 8)) {
                try {
                    int value = Integer.parseInt(trimmed.substring(8));
                    if (value >= 0) {
                        return value;
                    }
                } catch (NumberFormatException ignored) {
                    // Report the common contract error below.
                }
            }
        }
        throw new CloudException("Cloud response has no valid max-age", statusCode);
    }

    private static byte[] readBounded(InputStream input, int maximumBytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream(Math.min(maximumBytes, 8192));
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) >= 0) {
            total += read;
            if (total > maximumBytes) {
                throw new CloudException("Cloud response exceeds the byte limit", 200);
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private static void closeQuietly(ResponseBody body) {
        if (body != null) {
            body.close();
        }
    }

    @Override
    public void close() {
        transport.close();
    }

    interface Transport extends AutoCloseable {
        Response execute(Request request, Duration timeout) throws IOException;

        @Override
        default void close() {
        }
    }

    private static final class OkHttpTransport implements Transport {
        private final OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .build();

        @Override
        public Response execute(Request request, Duration timeout) throws IOException {
            Call call = client.newBuilder().callTimeout(timeout).build().newCall(request);
            return call.execute();
        }

        @Override
        public void close() {
            client.dispatcher().cancelAll();
            client.dispatcher().executorService().shutdown();
            try {
                client.dispatcher().executorService().awaitTermination(1, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            client.connectionPool().evictAll();
        }
    }

    public record FetchResult<T>(
            boolean notModified,
            T value,
            String etag,
            int maxAgeSeconds,
            String sha256,
            byte[] body) {

        public FetchResult {
            body = body == null ? null : body.clone();
        }

        public static <T> FetchResult<T> notModified(String etag, int maxAgeSeconds) {
            return new FetchResult<>(true, null, etag, maxAgeSeconds, null, null);
        }

        public static <T> FetchResult<T> modified(
                T value, String etag, int maxAgeSeconds, String sha256, byte[] body) {
            return new FetchResult<>(false, Objects.requireNonNull(value), etag,
                    maxAgeSeconds, sha256, body);
        }

        @Override
        public byte[] body() {
            return body == null ? null : body.clone();
        }
    }

    public static class CloudException extends IOException {
        private static final long serialVersionUID = 1L;

        private final int statusCode;

        CloudException(String message, int statusCode) {
            super(message);
            this.statusCode = statusCode;
        }

        CloudException(String message, int statusCode, Throwable cause) {
            super(message, cause);
            this.statusCode = statusCode;
        }

        public int statusCode() {
            return statusCode;
        }
    }
}
