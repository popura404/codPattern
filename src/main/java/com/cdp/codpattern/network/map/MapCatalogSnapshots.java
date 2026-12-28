package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.management.MapManagementService.ListResult;
import com.cdp.codpattern.app.match.management.MapManagementService.MapSummary;
import com.cdp.codpattern.app.match.management.MapManagementService.ModeOption;
import com.cdp.codpattern.network.map.MapAdminResponsePacket.Code;

import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Server-thread only. No world, live map, player, tool or callback is retained in a snapshot.
 * Authorization and mode visibility are checked on every page. Writes and details never read this cache. */
final class MapCatalogSnapshots {
    static final long LIFETIME = Duration.ofSeconds(30).toNanos();
    private static final int MAX_SNAPSHOTS = 32;
    private record Key(UUID player, UUID grant, UUID correlation) {}
    private record Snapshot(long created, long revision, int fingerprint, List<ModeOption> modes,
                            Map<String, Boolean> visibility, List<MapSummary> maps, int errors) {}

    private final Map<Key, Snapshot> snapshots = new LinkedHashMap<>();

    void invalidate(UUID player) {
        snapshots.keySet().removeIf(key -> key.player.equals(player));
    }

    MapAdminResponsePacket page(MapAdminRequestPacket request, UUID player, UUID grant, LongSupplier revision,
                                List<ModeOption> modes, Predicate<String> visible,
                                Function<Predicate<String>, ListResult> load, long now) {
        int offset = request.offset();
        if (offset < 0) return MapAdminResponsePacket.status(request, Code.ERROR, "invalid_page");
        if (grant == null) {
            invalidate(player);
            return MapAdminResponsePacket.status(request, Code.DENIED, "permission");
        }
        if (modes.size() > MapAdminResponsePacket.MAX_MODES)
            return MapAdminResponsePacket.status(request, Code.ERROR, "too_many_modes");
        long version = revision.getAsLong();
        snapshots.entrySet().removeIf(entry -> now - entry.getValue().created >= LIFETIME
                || entry.getValue().revision != version
                || entry.getKey().player.equals(player) && !entry.getKey().grant.equals(grant));
        Key key = new Key(player, grant, request.session());
        Snapshot snapshot;
        if (offset == 0) {
            snapshots.remove(key);
            Map<String, Boolean> scope = new HashMap<>();
            var listed = load.apply(mode -> scope.computeIfAbsent(mode, visible::test));
            if (revision.getAsLong() != version) return stale(request);
            int fingerprint = Objects.hash(modes, listed.maps(), listed.errors());
            snapshot = new Snapshot(now, version, fingerprint, List.copyOf(modes), Map.copyOf(scope),
                    listed.maps(), listed.errors().size());
            if (listed.maps().size() > MapAdminResponsePacket.PAGE_SIZE) {
                if (snapshots.size() >= MAX_SNAPSHOTS) snapshots.remove(snapshots.keySet().iterator().next());
                snapshots.put(key, snapshot);
            }
        } else {
            snapshot = snapshots.get(key);
            if (snapshot == null || request.expectedFingerprint() != snapshot.fingerprint
                    || offset > snapshot.maps.size()) return stale(request);
            // Pending deletions can belong to modes that are no longer in the provider dropdown.
            if (!snapshot.modes.equals(modes) || snapshot.visibility.entrySet().stream()
                    .anyMatch(e -> visible.test(e.getKey()) != e.getValue())) {
                snapshots.remove(key);
                return stale(request);
            }
        }
        int end = Math.min(snapshot.maps.size(), offset + MapAdminResponsePacket.PAGE_SIZE);
        return MapAdminResponsePacket.list(request, snapshot.modes.stream().map(MapAdminData.ModeRow::from).toList(),
                snapshot.maps.subList(offset, end).stream().map(MapAdminData.MapRow::from).toList(),
                snapshot.maps.size(), snapshot.fingerprint, snapshot.errors);
    }

    private static MapAdminResponsePacket stale(MapAdminRequestPacket request) {
        return MapAdminResponsePacket.status(request, Code.STALE, "list_changed");
    }
}
