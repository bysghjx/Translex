package top.iencand.translex.client.translate.cache;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Replacement for single-file caches. A failed backup or rename leaves the target intact. */
public final class AtomicCacheFile {
    private AtomicCacheFile() {}

    public static void write(Path path, String json, boolean preserveUnreadable) throws IOException {
        Path target = path.toAbsolutePath();
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), target.getFileName() + "-", ".tmp");
        try {
            Files.writeString(temp, json, StandardCharsets.UTF_8);
            sync(temp);
            if (preserveUnreadable && !Files.notExists(target)) {
                if (!Files.isRegularFile(target)) throw new IOException("Cache is not a regular file: " + target);
                Path backup = target.resolveSibling(target.getFileName() + ".corrupt-" + UUID.randomUUID() + ".bak");
                Files.copy(target, backup);
                sync(backup);
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void sync(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }
}
