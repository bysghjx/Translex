package top.iencand.translex.client.screen.floating;

// Adapted from BazaarFill FloatingUI. Kept in the Translex namespace for co-installation.

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;

/** Local properties persistence for the Translex configuration window. */
public final class WindowStore {

    private static final List<String> KEYS = List.of("settings", "wardrobe");
    private final Path file;

    public WindowStore(Path file) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath();
    }

    /** Missing/unreadable files and malformed entries leave callers' defaults unchanged. */
    public Map<String, Rect> load() {
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (IOException | IllegalArgumentException ignored) {
            return Map.of();
        }
        Map<String, Rect> result = new LinkedHashMap<>();
        for (String key : KEYS) {
            String value = properties.getProperty(key);
            if (value == null) continue;
            String[] parts = value.split(",", -1);
            if (parts.length != 4) continue;
            try {
                Rect rect = new Rect(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()),
                        Integer.parseInt(parts[2].trim()), Integer.parseInt(parts[3].trim()));
                if (rect.width() > 0 && rect.height() > 0) result.put(key, rect);
            } catch (IllegalArgumentException ignored) {
                // A bad layout must not prevent other layouts from being restored.
            }
        }
        return Map.copyOf(result);
    }

    /** Replaces the saved layouts. Values use x,y,width,height; unknown or empty layouts are omitted. */
    public void save(Map<String, Rect> layouts) throws IOException {
        Objects.requireNonNull(layouts, "layouts");
        Properties properties = new Properties();
        for (String key : KEYS) {
            Rect rect = layouts.get(key);
            if (rect != null && rect.width() > 0 && rect.height() > 0) {
                properties.setProperty(key, rect.x() + "," + rect.y() + "," + rect.width() + "," + rect.height());
            }
        }
        Path parent = file.getParent();
        Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, ".floating-ui-", ".tmp");
        try {
            try (OutputStream output = Files.newOutputStream(temporary)) {
                properties.store(output, "Floating UI window layouts");
            }
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
