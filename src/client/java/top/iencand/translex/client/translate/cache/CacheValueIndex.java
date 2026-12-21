package top.iencand.translex.client.translate.cache;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Disposable L2 data. Only the owner reads or modifies a published index, under
 * its cache lock. An uncommitted build is private to the loading thread.
 */
final class CacheValueIndex implements AutoCloseable {
    record Location(long offset, int length, int rawLength, int capacity) {}
    record Encoded(byte[] bytes, int length, int rawLength) {}

    /** Reuse a compressor, but never a dictionary or compression stream between records. */
    static final class Encoder implements AutoCloseable {
        private Deflater deflater;

        Encoded encode(String key, String value) {
            byte[] raw = value.getBytes(StandardCharsets.UTF_8);
            if (raw.length >= 512 && key.startsWith("translex:v")) {
                if (deflater == null) deflater = new Deflater(Deflater.BEST_SPEED, true);
                else deflater.reset();
                deflater.setDictionary(key.getBytes(StandardCharsets.UTF_8));
                deflater.setInput(raw);
                deflater.finish();
                byte[] compressed = new byte[raw.length];
                int written = deflater.deflate(compressed);
                if (deflater.finished() && written < raw.length) {
                    return new Encoded(compressed, written, raw.length);
                }
            }
            return new Encoded(raw, raw.length, raw.length);
        }

        @Override public void close() {
            if (deflater != null) deflater.end();
        }
    }

    /** Sequential startup build avoids seeking and asking for the file length per entry. */
    static final class Builder implements AutoCloseable {
        private final OutputStream out;
        private final Encoder encoder = new Encoder();
        private long position;

        Builder(Path path) throws IOException {
            out = new BufferedOutputStream(Files.newOutputStream(path), 128 * 1024);
        }

        Location append(String key, String text) throws IOException {
            Encoded value = encoder.encode(key, text);
            out.write(value.bytes, 0, value.length);
            Location result = new Location(position, value.length, value.rawLength, value.length);
            position += value.length;
            return result;
        }

        @Override public void close() throws IOException {
            encoder.close();
            out.close();
        }
    }

    private final RandomAccessFile file;
    private final Inflater inflater = new Inflater(true);
    record Mapping(Arena arena, MemorySegment bytes) implements AutoCloseable {
        @Override public void close() { arena.close(); }
    }

    private Mapping view;
    private boolean mappingEnabled;
    private long end;

    CacheValueIndex(Path path, boolean allowMapping) throws IOException {
        end = Files.size(path);
        file = new RandomAccessFile(path.toFile(), "rw");
        mappingEnabled = allowMapping;
        view = buildMapping();
    }

    /** Only the serialized save worker may grow the file. Never map on the read path. */
    Mapping prepareGrowth() {
        long oldSize = view == null ? 0 : view.bytes.byteSize();
        return end - oldSize >= Math.max(64 * 1024L, oldSize) ? buildMapping() : null;
    }

    private Mapping buildMapping() {
        if (!mappingEnabled || end == 0) return null;
        Arena arena = Arena.ofShared();
        try {
            return new Mapping(arena, file.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, end, arena));
        } catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            arena.close();
            mappingEnabled = false; // Fall back to random access for this session.
            return null;
        }
    }

    Mapping publish(Mapping replacement) {
        Mapping old = view;
        view = replacement;
        return old;
    }

    Location write(Encoded value, Location previous) throws IOException {
        boolean reuse = previous != null && value.length <= previous.capacity;
        long offset = reuse ? previous.offset : end;
        MemorySegment mapped = view == null ? null : view.bytes;
        if (mapped != null && offset + value.length <= mapped.byteSize()) {
            MemorySegment.copy(value.bytes, 0, mapped, ValueLayout.JAVA_BYTE, offset, value.length);
        } else {
            file.seek(offset);
            file.write(value.bytes, 0, value.length);
        }
        if (!reuse) end += value.length;
        return new Location(offset, value.length, value.rawLength, reuse ? previous.capacity : value.length);
    }

    String read(String key, Location location) throws IOException {
        boolean compressed = location.rawLength != location.length;
        // Raw DEFLATE needs an extra zero byte at the end.
        byte[] bytes = new byte[location.length + (compressed ? 1 : 0)];
        MemorySegment mapped = view == null ? null : view.bytes;
        if (mapped != null && location.offset + location.length <= mapped.byteSize()) {
            MemorySegment.copy(mapped, ValueLayout.JAVA_BYTE, location.offset, bytes, 0, location.length);
        } else {
            file.seek(location.offset);
            file.readFully(bytes, 0, location.length);
        }
        if (!compressed) return new String(bytes, StandardCharsets.UTF_8);
        byte[] decoded = new byte[location.rawLength];
        try {
            inflater.setDictionary(key.getBytes(StandardCharsets.UTF_8));
            inflater.setInput(bytes);
            if (inflater.inflate(decoded) != decoded.length || !inflater.finished()) {
                throw new IOException("Incomplete cached record");
            }
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (DataFormatException invalid) {
            throw new IOException("Invalid cached record", invalid);
        } finally {
            inflater.reset();
        }
    }

    @Override public void close() throws IOException {
        inflater.end();
        if (view != null) view.close();
        file.close();
    }
}
