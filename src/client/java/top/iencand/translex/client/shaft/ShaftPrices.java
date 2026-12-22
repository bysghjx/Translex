package top.iencand.translex.client.shaft;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import static top.iencand.translex.client.shaft.ShaftConfig.Feature.BAZAAR;
import static top.iencand.translex.client.shaft.ShaftConfig.Feature.TALLY;

/** A single optional, cancellable public price fetch; never sends chat, player data or API keys. */
final class ShaftPrices implements AutoCloseable {
    private static final URI BAZAAR_URI = URI.create("https://api.hypixel.net/v2/skyblock/bazaar");
    interface Fetcher { String fetch() throws IOException, InterruptedException; }
    /** Only public quotes may survive a world change. Never carry over a pending action or HTTP worker. */
    private record Snapshot(long fetched, Map<String, Double> prices) {}
    static final class Book {
        private volatile Snapshot snapshot;
    }

    private final ShaftConfig config;
    private final Book book;
    private final Fetcher fetcher;
    private final LongSupplier clock;
    private final Map<String, Double> manual = new HashMap<>();
    private Thread worker;
    private boolean closed;

    ShaftPrices(ShaftConfig cfg, Book book) {
        this(cfg, book, ShaftPrices::request, () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    ShaftPrices(ShaftConfig cfg, Fetcher fetcher) {
        this(cfg, new Book(), fetcher, () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    ShaftPrices(ShaftConfig cfg, Book book, Fetcher fetcher, LongSupplier clock) {
        this.config = cfg;
        this.book = book;
        this.fetcher = fetcher;
        this.clock = clock;
        if (!cfg.fallbackPrices.isBlank()) for (String pair : cfg.fallbackPrices.split("[,，]")) {
            String[] fields = pair.strip().split("=");
            manual.put(fields[0].toUpperCase(Locale.ROOT), Double.parseDouble(fields[1]));
        }
    }

    private boolean fresh(Snapshot snapshot, long now) {
        return snapshot != null && now - snapshot.fetched() < config.refreshMinutes * 60_000L;
    }

    private Map<String, Double> current() {
        var snapshot = book.snapshot;
        return !closed && config.on(TALLY) && config.on(BAZAAR) && fresh(snapshot, clock.getAsLong())
                ? snapshot.prices() : Map.of();
    }

    synchronized void refresh() {
        if (!config.on(TALLY) || !config.on(BAZAAR) || closed || worker != null) return;
        long now = clock.getAsLong();
        if (fresh(book.snapshot, now)) return;
        worker = Thread.ofVirtual().name("Translex-ShaftPrices").unstarted(() -> {
            Map<String, Double> update = Map.of();
            try {
                update = parse(fetcher.fetch());
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException unavailable) {
                // Keep the tally available using only explicitly entered local prices.
            } finally {
                synchronized (this) {
                    if (!closed) book.snapshot = new Snapshot(now, update);
                    worker = null;
                }
            }
        });
        worker.start();
    }

    private static String request() throws IOException, InterruptedException {
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            var req = HttpRequest.newBuilder(BAZAAR_URI).GET().timeout(Duration.ofSeconds(10)).build();
            var body = HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8),
                    16L * 1024 * 1024);
            var response = http.send(req, body);
            if (response.statusCode() != 200) throw new IOException("Price feed unavailable");
            return response.body();
        }
    }

    /** Stream past order books and unrelated items. Bind each price to its own product only. */
    static Map<String, Double> parse(String json) throws IOException {
        Map<String, Double> values = new HashMap<>();
        boolean success = false;
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.beginObject();
            while (reader.hasNext()) {
                switch (reader.nextName()) {
                    case "success" -> success = reader.nextBoolean();
                    case "products" -> {
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String product = reader.nextName();
                            if (!product.endsWith("_GEM") || reader.peek() != JsonToken.BEGIN_OBJECT) {
                                reader.skipValue();
                                continue;
                            }
                            String id = product.substring(0, product.length() - 4);
                            reader.beginObject();
                            while (reader.hasNext()) {
                                if (!"quick_status".equals(reader.nextName()) || reader.peek() != JsonToken.BEGIN_OBJECT) {
                                    reader.skipValue();
                                    continue;
                                }
                                reader.beginObject();
                                while (reader.hasNext()) {
                                    if ("sellPrice".equals(reader.nextName()) && reader.peek() == JsonToken.NUMBER) {
                                        double price = reader.nextDouble();
                                        if (price > 0 && Double.isFinite(price)) values.put(id, price);
                                    } else reader.skipValue();
                                }
                                reader.endObject();
                            }
                            reader.endObject();
                        }
                        reader.endObject();
                    }
                    default -> reader.skipValue();
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("Trailing price data");
        }
        return success ? Map.copyOf(values) : Map.of();
    }

    record Quote(double coins, boolean bazaar, boolean local) {
        boolean known() { return Double.isFinite(coins); }
    }

    Quote value(String gem, long[] amounts) {
        Map<String, Double> snapshot = current();
        double total = 0;
        boolean bazaar = false, local = false;
        for (int i = 0; i < amounts.length; i++) {
            if (amounts[i] == 0) continue;
            String id = (ShaftMessages.TIERS.get(i) + "_" + gem).toUpperCase(Locale.ROOT);
            Double price = snapshot.get(id);
            if (price != null) bazaar = true;
            else {
                price = manual.get(id);
                if (price == null) return new Quote(Double.NaN, false, false);
                local = true;
            }
            total += price * amounts[i];
        }
        return new Quote(bazaar || local ? total : Double.NaN, bazaar, local);
    }

    boolean live() { return !current().isEmpty(); }

    @Override public synchronized void close() {
        closed = true;
        if (worker != null) worker.interrupt();
    }
}
