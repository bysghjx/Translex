package top.iencand.translex.client.cloud;

import java.net.URI;
import java.time.Instant;
import java.util.List;

/** Immutable, read-only view of the public version and announcement metadata. */
public record CloudNoticeView(
        String latestVersion,
        String minimumSupported,
        Boolean recommended,
        URI downloadUrl,
        URI changelogUrl,
        Instant updatedAt,
        List<CloudModels.Announcement> announcements,
        CloudMetadataSync.State state) {

    public CloudNoticeView {
        announcements = List.copyOf(announcements);
    }

    /** Builds a view from the active sync snapshot, or an empty view when sync is not active. */
    public static CloudNoticeView current() {
        CloudMetadataSync.ActiveState active = CloudMetadataSync.currentState();
        return fromSnapshot(active == null ? null : active.snapshot(), Instant.now(),
                active == null ? null : active.status().state());
    }

    /** Copies remote version fields and only announcements that have not expired at read time. */
    public static CloudNoticeView fromSnapshot(CloudMetadataSync.Snapshot snapshot) {
        return fromSnapshot(snapshot, Instant.now());
    }

    static CloudNoticeView fromSnapshot(CloudMetadataSync.Snapshot snapshot, Instant now) {
        return fromSnapshot(snapshot, now, null);
    }

    private static CloudNoticeView fromSnapshot(
            CloudMetadataSync.Snapshot snapshot, Instant now, CloudMetadataSync.State state) {
        if (snapshot == null) {
            return empty(state);
        }

        CloudModels.VersionInfo version = snapshot.version();
        CloudModels.Announcements source = snapshot.announcements();
        List<CloudModels.Announcement> activeAnnouncements = source == null
                ? List.of()
                : source.activeAt(now);
        return new CloudNoticeView(
                version == null ? null : version.latest(),
                version == null ? null : version.minimumSupported(),
                version == null ? null : version.recommended(),
                version == null ? null : version.downloadUrl(),
                version == null ? null : version.changelogUrl(),
                version == null ? null : version.updatedAt(),
                activeAnnouncements,
                state);
    }

    private static CloudNoticeView empty(CloudMetadataSync.State state) {
        return new CloudNoticeView(null, null, null, null, null, null, List.of(), state);
    }
}
