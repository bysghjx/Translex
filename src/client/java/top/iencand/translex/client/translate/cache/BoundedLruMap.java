package top.iencand.translex.client.translate.cache;

import java.util.LinkedHashMap;
import java.util.Map;

/** Small session caches only; callers own synchronization and stale-request checks. */
public final class BoundedLruMap<K, V> extends LinkedHashMap<K, V> {
    private final int capacity;

    public BoundedLruMap(int capacity) {
        super(16, 0.75f, true);
        if (capacity < 1) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
    }

    @Override
    protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
        return size() > capacity;
    }
}
