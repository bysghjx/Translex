package top.iencand.translex.client.cloud;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Immutable values published by the public Translex Cloud API. */
public final class CloudModels {

    private CloudModels() {
    }

    public record VersionInfo(
            String latest,
            String minimumSupported,
            boolean recommended,
            URI downloadUrl,
            URI changelogUrl,
            Instant updatedAt) {
    }

    public record Announcement(
            String id,
            Level level,
            String title,
            String message,
            Instant createdAt,
            Instant expiresAt) {

        public boolean isActiveAt(Instant now) {
            return expiresAt == null || now.isBefore(expiresAt);
        }
    }

    public enum Level {
        INFO,
        WARNING,
        ERROR
    }

    public record Announcements(List<Announcement> announcements) {
        public Announcements {
            announcements = List.copyOf(announcements);
        }

        public List<Announcement> activeAt(Instant now) {
            return announcements.stream()
                    .filter(announcement -> announcement.isActiveAt(now))
                    .toList();
        }
    }

    public record PresetEntry(
            String id,
            String version,
            String sha256,
            long size,
            String url) {
    }

    public record Manifest(int schemaVersion, List<PresetEntry> presets) {
        public Manifest {
            presets = List.copyOf(presets);
        }
    }

    public record PresetData(Map<String, List<String>> items) {
        public PresetData {
            items = items.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                    Map.Entry::getKey,
                    entry -> List.copyOf(entry.getValue())));
        }

        /** Empty arrays are valid on the wire but are treated as cache misses. */
        public List<String> find(String key) {
            List<String> lines = items.get(key);
            return lines == null || lines.isEmpty() ? null : lines;
        }
    }
}
