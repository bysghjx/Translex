package top.iencand.translex.client.rune;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

/** Local sources for the editor. Never interpret a JSON value as a path or command. */
final class RuneDesigns {
    static final String SUFFIX = ".effect.json";
    static final String EXAMPLE = """
            {
              "format": "translex:effect/1",
              "name": "Orbit",
              "slot": "chest",
              "duration": 60,
              "emitters": [
                {
                  "shape": "ring",
                  "particle": "minecraft:dust_color_transition",
                  "color": "#52F5E5",
                  "toColor": "#967AFF",
                  "scale": 0.7,
                  "offset": [0, 1.15, 0],
                  "radius": 0.72,
                  "count": 8,
                  "spin": 3,
                  "every": 2
                },
                {
                  "shape": "point",
                  "particle": "minecraft:end_rod",
                  "offset": [0.72, 1.15, 0],
                  "velocity": [0, 0.012, 0],
                  "spin": 6,
                  "every": 3
                }
              ]
            }
            """;

    private RuneDesigns() {}

    static String read(Path file) throws IOException {
        if (file.getFileName() == null || !file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json")
                || file.toAbsolutePath().toString().startsWith("\\\\")
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Expected a local JSON file");
        try (var stream = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = stream.readNBytes(RuneDesign.MAX_BYTES + 1);
            if (bytes.length > RuneDesign.MAX_BYTES) throw new IOException("JSON exceeds 64 KiB");
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        }
    }
}
