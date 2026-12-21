package top.iencand.translex.client.cloud;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Immutable, in-memory view of enabled public Cloud presets. */
public final class CloudPresetLibrary {
    private volatile Map<String, CloudModels.PresetData> packages = Map.of();

    public List<String> find(String key) {
        if (key == null || key.isEmpty()) return null;
        for (CloudModels.PresetData data : packages.values()) {
            List<String> lines = data.find(key);
            if (lines != null) return lines;
        }
        return null;
    }

    public List<String> find(String key, String language) {
        return top.iencand.translex.client.translate.TranslationPrompts.usesChineseTerms(language)
                ? find(key) : null;
    }

    public List<String> packageIds() {
        return List.copyOf(packages.keySet());
    }

    void publish(Map<String, CloudModels.PresetData> next) {
        TreeMap<String, CloudModels.PresetData> sorted = new TreeMap<>(next);
        packages = Collections.unmodifiableMap(sorted);
    }

    void clear() {
        packages = Map.of();
    }
}
