package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.management.MapManagementService.ListResult;
import com.cdp.codpattern.app.match.management.MapManagementService.MapSummary;
import com.cdp.codpattern.app.match.management.MapManagementService.ModeOption;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.MapAdminResponsePacket.Code;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

public final class MapCatalogSnapshotTest {
    private static final UUID PLAYER = UUID.randomUUID(), GRANT = UUID.randomUUID(), SESSION = UUID.randomUUID();
    private static final List<ModeOption> MODES = List.of(new ModeOption("frontline", "mode"));
    private final MapCatalogSnapshots cache = new MapCatalogSnapshots();
    private final int size;
    private int loads, summaries;
    private long version, now;
    private boolean allowed = true;

    private MapCatalogSnapshotTest(int size) { this.size = size; }

    public static void main(String[] args) {
        for (int n : List.of(32, 33, 256, 1024)) new MapCatalogSnapshotTest(n).count();
        new MapCatalogSnapshotTest(33).scopeChecks();
        System.out.println("MapCatalogSnapshotTest passed");
    }

    private ListResult load(Predicate<String> visible) {
        loads++;
        var rows = new ArrayList<MapSummary>();
        // Also model an unresolved deletion whose mode is missing from the dropdown.
        for (int i = 0; i < size; i++) {
            String mode = i == size - 1 ? "pending" : "frontline";
            if (!visible.test(mode)) continue;
            summaries++;
            rows.add(new MapSummary(RoomId.of(mode, "room-" + i), "mode", "idle", true, true, ""));
        }
        return new ListResult(rows, List.of("partial"));
    }

    private MapAdminResponsePacket page(UUID player, UUID grant, UUID session, int offset, int fingerprint) {
        return cache.page(MapAdminRequestPacket.list(session, offset + 1, offset, fingerprint), player, grant,
                () -> version, MODES, mode -> allowed || !mode.equals("pending"), this::load, now);
    }

    private int begin() {
        var first = page(PLAYER, GRANT, SESSION, 0, 0);
        check(first.code() == Code.PARTIAL && first.errorCount() == 1 && first.maps().size() == 32, "first page");
        return first.fingerprint();
    }

    private void count() {
        int fingerprint = begin();
        for (int start = 32; start < size; start += 32) {
            var page = page(PLAYER, GRANT, SESSION, start, fingerprint);
            check(page.code() == Code.PARTIAL && page.errorCount() == 1 && page.total() == size
                    && page.fingerprint() == fingerprint && page.maps().size() == Math.min(32, size - start)
                    && page.maps().get(0).roomId().mapName().equals("room-" + start), "page contents");
        }
        check(loads == 1 && summaries == size, "summary count");
        System.out.println("catalog maps=" + size + " pages=" + ((size + 31) / 32) + " summaries=" + summaries);
        begin();
        check(loads == 2 && summaries == 2 * size, "explicit refresh always reloads");
    }

    private void scopeChecks() {
        int fp = begin();
        stale(page(UUID.randomUUID(), GRANT, SESSION, 32, fp));
        stale(page(PLAYER, GRANT, UUID.randomUUID(), 32, fp));
        stale(page(PLAYER, GRANT, SESSION, 32, fp + 1));
        stale(page(PLAYER, GRANT, SESSION, Integer.MAX_VALUE, fp));
        stale(page(PLAYER, UUID.randomUUID(), SESSION, 32, fp));
        stale(page(PLAYER, GRANT, SESSION, 32, fp));
        check(loads == 1, "invalid continuations never rebuild");
        fp = begin();
        check(page(PLAYER, null, SESSION, 32, fp).code() == Code.DENIED, "permission revoked");
        stale(page(PLAYER, GRANT, SESSION, 32, fp));
        fp = begin();
        allowed = false;
        stale(page(PLAYER, GRANT, SESSION, 32, fp));
        allowed = true;
        stale(page(PLAYER, GRANT, SESSION, 32, fp));
        fp = begin();
        version++;
        stale(page(PLAYER, GRANT, SESSION, 32, fp));
        fp = begin();
        now = MapCatalogSnapshots.LIFETIME - 1;
        check(page(PLAYER, GRANT, SESSION, 32, fp).maps().size() == 1, "still live");
        now++;
        stale(page(PLAYER, GRANT, SESSION, 32, fp));
        fp = begin();
        for (int i = 0; i < 32; i++) page(PLAYER, GRANT, UUID.randomUUID(), 0, 0);
        stale(page(PLAYER, GRANT, SESSION, 32, fp));
    }

    private static void stale(MapAdminResponsePacket page) {
        check(page.code() == Code.STALE && page.maps().isEmpty() && page.modes().isEmpty() && page.total() == 0,
                "stale data leak");
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
