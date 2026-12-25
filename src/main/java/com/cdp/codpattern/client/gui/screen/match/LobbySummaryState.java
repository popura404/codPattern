package com.cdp.codpattern.client.gui.screen.match;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiPredicate;

public class LobbySummaryState {
    private static final long STALE_THRESHOLD_MS = 3000L;
    private static final long APPLY_DEBOUNCE_MS = 60L;

    private record PendingSnapshot(Map<String, ModeRoomData> rooms, long version, long applyAtMs) {}
    private PendingSnapshot pending;

    private Map<String, ModeRoomData> rooms = new HashMap<>();
    private long snapshotVersion = 0L;
    private long lastUpdatedAtMs = 0L;
    private boolean loading = true;
    private boolean loaded = false;
    private boolean closed;
    private long lastRequestAtMs = -1L;

    public void beginLoading() {
        beginLoading(System.currentTimeMillis());
    }

    void beginLoading(long nowMs) {
        closed = false;
        lastRequestAtMs = nowMs;
        loading = true;
        if (!loaded) {
            rooms = new HashMap<>();
            snapshotVersion = 0L;
            lastUpdatedAtMs = 0L;
        }
    }

    boolean needsRenewal(long nowMs) {
        return !closed && pending == null && lastRequestAtMs >= 0
                && nowMs - Math.max(lastRequestAtMs, lastUpdatedAtMs) >= STALE_THRESHOLD_MS;
    }

    public void close() {
        closed = true;
        pending = null;
        rooms = new HashMap<>();
        snapshotVersion = lastUpdatedAtMs = 0L;
        lastRequestAtMs = -1L;
        loading = loaded = false;
    }

    public void applySnapshot(Map<String, ModeRoomData> nextRooms, long nextSnapshotVersion, long nowMs) {
        if (!accepts(nextSnapshotVersion)) return;
        pending = null;
        publish(copy(nextRooms), nextSnapshotVersion, nowMs);
    }

    public void queueSnapshot(Map<String, ModeRoomData> nextRooms, long version, long nowMs) {
        if (!accepts(version)) return;
        long applyAt = isEmpty() || loading ? nowMs : nowMs + APPLY_DEBOUNCE_MS;
        if (pending != null && version == pending.version()) applyAt = Math.min(applyAt, pending.applyAtMs());
        pending = new PendingSnapshot(copy(nextRooms), version, applyAt);
    }

    private boolean accepts(long version) {
        return !closed && version >= snapshotVersion && (pending == null || version >= pending.version());
    }

    public void discardPending() {
        pending = null;
    }

    boolean applyPending(long nowMs, BiPredicate<String, ModeRoomData> filter) {
        if (pending == null || nowMs < pending.applyAtMs()) return false;
        PendingSnapshot next = pending;
        pending = null;
        // Only the pending copy is private. Renderers use published map identity to invalidate sorted rows.
        if (filter != null) next.rooms().entrySet().removeIf(entry -> !filter.test(entry.getKey(), entry.getValue()));
        // Protocol 20 also allows legacy servers to refresh changed content at the same version.
        if (loaded && snapshotVersion == next.version() && sameContent(next.rooms())) {
            lastUpdatedAtMs = nowMs;
            loading = false;
            return false;
        }
        publish(next.rooms(), next.version(), nowMs);
        return true;
    }

    private boolean sameContent(Map<String, ModeRoomData> next) {
        if (rooms.size() != next.size()) return false;
        for (var entry : next.entrySet()) {
            if (!entry.getValue().sameSummary(rooms.get(entry.getKey()))) return false;
        }
        return true;
    }

    private static Map<String, ModeRoomData> copy(Map<String, ModeRoomData> rooms) {
        return rooms == null ? new HashMap<>() : new HashMap<>(rooms);
    }

    private void publish(Map<String, ModeRoomData> nextRooms, long nextSnapshotVersion, long nowMs) {
        rooms = nextRooms;
        snapshotVersion = Math.max(0L, nextSnapshotVersion);
        lastUpdatedAtMs = nowMs;
        loading = false;
        loaded = true;
    }

    public Map<String, ModeRoomData> rooms() {
        return rooms;
    }

    public long snapshotVersion() {
        return snapshotVersion;
    }

    public long lastUpdatedAtMs() {
        return lastUpdatedAtMs;
    }

    public boolean isLoading() {
        return loading;
    }

    public boolean hasLoaded() {
        return loaded;
    }

    public boolean isEmpty() {
        return rooms.isEmpty();
    }

    public boolean isStale(long nowMs) {
        return loaded && lastUpdatedAtMs > 0L && nowMs - lastUpdatedAtMs >= STALE_THRESHOLD_MS;
    }

    public int secondsSinceLastUpdate(long nowMs) {
        if (lastUpdatedAtMs <= 0L || nowMs <= lastUpdatedAtMs) {
            return 0;
        }
        return (int) ((nowMs - lastUpdatedAtMs) / 1000L);
    }
}
