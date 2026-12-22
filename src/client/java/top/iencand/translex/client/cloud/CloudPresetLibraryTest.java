package top.iencand.translex.client.cloud;

import java.util.List;
import java.util.Map;

/** Focused pure-JVM checks for immutable lookup and deterministic package precedence. */
public final class CloudPresetLibraryTest {
    private CloudPresetLibraryTest() { }

    public static void main(String[] args) {
        CloudPresetLibrary library = new CloudPresetLibrary();
        library.publish(Map.of(
                "z-last", data(Map.of("item#hash", List.of("z"))),
                "a-first", data(Map.of("item#hash", List.of("a"), "empty#hash", List.of()))));

        assertEquals(List.of("a"), library.find("item#hash"), "package ID order wins conflicts");
        assertEquals(null, library.find("empty#hash"), "empty arrays are misses");
        assertEquals(null, library.find("absent"), "unknown key is a miss");
        assertEquals(List.of("a-first", "z-last"), library.packageIds(), "package IDs are sorted");

        library.clear();
        assertEquals(null, library.find("item#hash"), "clear hides all package data");
        System.out.println("All CloudPresetLibrary tests passed.");
    }

    private static CloudModels.PresetData data(Map<String, List<String>> items) {
        return new CloudModels.PresetData(items);
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
