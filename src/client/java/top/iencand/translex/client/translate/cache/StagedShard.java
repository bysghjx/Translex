package top.iencand.translex.client.translate.cache;

import com.google.gson.Gson;

import java.io.IOException;
import java.io.Writer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

/**
 * A complete, unpublished JSON shard. Only file forcing is concurrent: no worker
 * holds the shard contents, mutates the cache or replaces a live file.
 */
final class StagedShard implements AutoCloseable {
    private final Path target;
    private final Path temporary;
    private IOException failure;
    private boolean durable;

    StagedShard(Path target, Map<String, String> contents, Gson gson) throws IOException {
        this.target = target;
        Path parent = target.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        temporary = Files.createTempFile(parent, target.getFileName() + "-", ".tmp");
        try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            gson.toJson(contents, writer);
        } catch (IOException | RuntimeException error) {
            close();
            throw error;
        }
    }

    static void flushAll(Collection<StagedShard> files) {
        if (files.size() < 2) {
            files.forEach(StagedShard::flush);
            return;
        }
        // At most one job per shard (16 in the on-disk format). No idle thread pool.
        try (var workers = Executors.newFixedThreadPool(Math.min(16, files.size()),
                Thread.ofPlatform().name("Translex-CacheFlush-", 0).daemon(true).factory())) {
            var tasks = files.stream().map(file -> CompletableFuture.runAsync(file::flush, workers)).toList();
            tasks.forEach(CompletableFuture::join);
        }
    }

    void flush() {
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
            channel.force(true);
        } catch (IOException | RuntimeException error) {
            failure = new IOException("Could not flush " + target.getFileName(), error);
            return;
        }
        durable = true;
    }

    void publish(TranslationCache owner) throws IOException {
        if (failure != null) throw failure;
        if (!durable) throw new IOException("Shard has not been flushed");
        owner.replaceShard(temporary, target);
    }

    @Override public void close() {
        try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
    }
}
