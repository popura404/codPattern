package com.cdp.codpattern.client.gui.map;

import com.cdp.codpattern.app.match.management.MapDeletionCoordinator;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.map.shared.MapSelectionModel;
import com.cdp.codpattern.network.map.MapAdminData;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation.DETAIL;
import static com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation.LIST;

/** Drives the same correlated request stream used by the two independent tools. */
public final class MapCatalogTest {
    private static final RoomId FTL = RoomId.of("frontline", "北港");
    private static final RoomId TDM = RoomId.of("teamdeathmatch", "北港");
    private static final List<MapAdminData.ModeRow> MODES = List.of(
            new MapAdminData.ModeRow(FTL.gameType(), "ftl"),
            new MapAdminData.ModeRow(TDM.gameType(), "tdm"));
    private static final List<MapAdminData.MapRow> ROWS = List.of(row(FTL), row(TDM));

    private final AtomicLong clock = new AtomicLong(1_000);
    private final ArrayDeque<MapAdminRequestPacket> outbound = new ArrayDeque<>();
    private final MapCatalogController catalog;

    private MapCatalogTest(String scope) {
        catalog = new MapCatalogController(new MapSelectionModel(scope), outbound::add, clock::get);
    }

    public static void main(String[] args) {
        sessionsAndSelection();
        repeatedNavigation();
        emptyModeAndMissingTarget();
        pagingAndRefresh();
        rejectMixedTargets();
        timeoutAndLateResponse();
        System.out.println("MapCatalogTest passed");
    }

    private static void rejectMixedTargets() {
        var tool = new MapCatalogTest(UUID.randomUUID().toString());
        tool.load(ROWS);
        var first = tool.take(DETAIL);
        var wrongTarget = MapAdminRequestPacket.detail(first.session(), first.requestId(), TDM);
        tool.catalog.accept(details(wrongTarget));
        check(tool.catalog.detail() == null && FTL.equals(tool.catalog.selected()), "wrong room in detail");
        tool.catalog.detailRequest();
        var retry = tool.take(DETAIL);
        var task = new MapDeletionCoordinator.View(UUID.randomUUID(), TDM,
                MapDeletionCoordinator.Stage.RECONFIRM_REQUIRED, "restart", 1, 0, 0, 1, 0);
        tool.catalog.accept(details(retry).withDeletion(task));
        check(tool.catalog.detail() == null && tool.catalog.deletion() == null, "wrong room in deletion task");
        tool.catalog.refresh();
        tool.catalog.accept(MapAdminResponsePacket.list(tool.take(LIST), MODES, List.of(row(FTL), row(FTL)), 2, 6, 0));
        check("list_changed".equals(tool.catalog.statusKey()) && tool.catalog.maps().equals(ROWS),
                "duplicate identity invalidates a page even when the response fingerprint matches");
    }

    /** Simulated request stream with no network, renderer, files or server. */
    private static void repeatedNavigation() {
        String scope = "benchmark/" + UUID.randomUUID();
        for (int count : new int[]{1, 32, 33, 256}) {
            var rows = IntStream.range(0, count).mapToObj(i -> row(RoomId.of("frontline", "map-" + i))).toList();
            long[] samples = new long[50];
            for (int run = -20; run < samples.length; run++) {
                long start = System.nanoTime();
                var tool = new MapCatalogTest(scope);
                tool.catalog.refresh();
                for (int offset = 0; offset < count; offset += 32) {
                    var list = tool.take(LIST);
                    check(list.offset() == offset, "page order");
                    tool.catalog.accept(MapAdminResponsePacket.list(list, MODES,
                            rows.subList(offset, Math.min(count, offset + 32)), count, 13, 0));
                }
                tool.catalog.accept(details(tool.take(DETAIL)));
                tool.catalog.search("MAP-0");
                check(tool.catalog.visible().size() == 1, "case insensitive filter");
                tool.catalog.search("");
                for (int i = 0; i < 200; ++i) tool.catalog.tick();
                check(tool.outbound.isEmpty(), "no per-row or idle network traffic");
                if (run >= 0) samples[run] = System.nanoTime() - start;
            }
            java.util.Arrays.sort(samples);
            System.out.printf("catalog controller %d maps / 50 sessions p50/p95/p99 %d/%d/%d us%n",
                    count, samples[24] / 1000, samples[47] / 1000, samples[49] / 1000);
        }
    }

    private static void sessionsAndSelection() {
        String scope = "world-A/" + UUID.randomUUID();
        var admin = new MapCatalogTest(scope);
        admin.load(ROWS);
        var old = admin.take(DETAIL);
        check(old.room().equals(FTL), "default selection");
        admin.catalog.select(TDM);
        var target = admin.take(DETAIL);
        check(target.room().equals(TDM) && old.requestId() < target.requestId(), "same name, distinct mode");
        admin.catalog.accept(details(old));
        check(admin.catalog.detail() == null && admin.catalog.loadingDetail(), "ignore previous target");
        var response = details(target);
        var task = new MapDeletionCoordinator.View(UUID.randomUUID(), TDM,
                MapDeletionCoordinator.Stage.RECONFIRM_REQUIRED, "restart", 2, 1, 0, 1, 0);
        admin.catalog.accept(response.withDeletion(task));
        check(response.detail().equals(admin.catalog.detail()) && task.equals(admin.catalog.deletion()),
                "selected detail includes offline recovery");
        admin.catalog.search("北");
        var editor = new MapCatalogTest(scope);
        editor.load(ROWS);
        var current = editor.take(DETAIL);
        check(!admin.catalog.session().equals(editor.catalog.session()) && TDM.equals(current.room()),
                "share recent RoomId, isolate sessions");
        check(editor.catalog.search().isEmpty() && admin.catalog.search().equals("北"), "independent filter state");
        var wrongSession = MapAdminRequestPacket.detail(admin.catalog.session(), current.requestId(), TDM);
        editor.catalog.accept(details(wrongSession));
        check(editor.catalog.loadingDetail() && editor.catalog.detail() == null, "ignore another host's packet");
        var other = new MapCatalogTest("world-B/" + UUID.randomUUID());
        other.load(ROWS);
        check(FTL.equals(other.take(DETAIL).room()), "unrelated scope");
        editor.catalog.accept(details(current));
        editor.catalog.mode(FTL.gameType());
        check(TDM.equals(admin.catalog.selected()) && task.equals(admin.catalog.deletion()),
                "changing the editor cannot mutate the open management tool");
        editor.catalog.mode(TDM.gameType());
        var next = RoomId.of(TDM.gameType(), "南港");
        admin.catalog.renamed(TDM, next);
        var reopened = new MapCatalogTest(scope);
        reopened.load(List.of(row(FTL), row(next)));
        check(next.equals(reopened.take(DETAIL).room()), "explicit rename updates recent identity");
        reopened.catalog.deleted(next);
        check(reopened.catalog.selected() == null, "deletion cannot retarget another map");
    }

    private static void emptyModeAndMissingTarget() {
        var tool = new MapCatalogTest(UUID.randomUUID().toString());
        tool.load(List.of());
        check(tool.catalog.modes().equals(MODES) && tool.catalog.selected() == null && tool.outbound.isEmpty(),
                "zero maps still expose creatable modes, without a detail request");
        tool.catalog.mode(TDM.gameType());
        check(tool.catalog.filter().equals(TDM.gameType()) && tool.catalog.visible().isEmpty(),
                "mode with no map can be selected");
        tool.catalog.mode("");
        var populated = new MapCatalogTest(UUID.randomUUID().toString());
        populated.load(ROWS);
        populated.catalog.accept(details(populated.take(DETAIL)));
        populated.catalog.mode(FTL.gameType());
        check(populated.catalog.visible().equals(List.of(row(FTL))), "filter by canonical mode");
        populated.catalog.mode("");
        populated.catalog.search("不存在");
        check(populated.catalog.visible().isEmpty(), "search without a match");
        var removed = new MapCatalogTest(UUID.randomUUID().toString());
        removed.load(ROWS);
        removed.catalog.accept(details(removed.take(DETAIL)));
        removed.load(List.of(row(TDM)));
        check(removed.catalog.selected() == null && removed.catalog.detail() == null && removed.outbound.isEmpty(),
                "losing the selected room must not switch silently to the same name in another mode");
    }

    private static void pagingAndRefresh() {
        var tool = new MapCatalogTest(UUID.randomUUID().toString());
        tool.load(ROWS);
        var expired = tool.take(DETAIL);
        var page = IntStream.range(0, 32).mapToObj(i -> row(RoomId.of("frontline", "map-" + i))).toList();
        tool.catalog.refresh();
        var first = tool.take(LIST);
        tool.catalog.accept(details(expired));
        check(tool.catalog.detail() == null, "refresh invalidates the old detail request");
        tool.catalog.accept(MapAdminResponsePacket.list(first, MODES, page, 33, 37, 0));
        var second = tool.take(LIST);
        check(second.offset() == 32 && second.expectedFingerprint() == 37 && tool.outbound.isEmpty(),
                "continue with offset and fingerprint, no requests per row");
        tool.catalog.accept(MapAdminResponsePacket.list(second, MODES, List.of(row(FTL)), 33, 38, 0));
        check(!tool.catalog.loadingList() && tool.catalog.maps().equals(ROWS)
                        && "list_changed".equals(tool.catalog.statusKey()),
                "rename during pagination must not publish a mixture of two catalogs");
        tool.catalog.refresh();
        var stale = tool.take(LIST);
        tool.catalog.refresh();
        var fresh = tool.take(LIST);
        tool.catalog.accept(MapAdminResponsePacket.list(stale, MODES, List.of(), 0, 38, 0));
        check(tool.catalog.loadingList() && tool.catalog.maps().equals(ROWS), "ignore replaced list");
        tool.catalog.accept(MapAdminResponsePacket.list(fresh, MODES, page, 33, 39, 2));
        tool.catalog.accept(MapAdminResponsePacket.list(tool.take(LIST), MODES, List.of(row(FTL)), 33, 39, 2));
        check(tool.catalog.maps().size() == 33 && tool.catalog.partialErrors() == 2
                        && tool.take(DETAIL).room().equals(FTL) && tool.outbound.isEmpty(),
                "publish a consistent partial result and request the selected detail only once");
    }

    private static void timeoutAndLateResponse() {
        var tool = new MapCatalogTest(UUID.randomUUID().toString());
        tool.catalog.refresh();
        var lost = tool.take(LIST);
        tool.clock.addAndGet(14_999);
        check(!tool.catalog.tick() && tool.catalog.loadingList(), "15 second timeout cannot fire early");
        tool.clock.addAndGet(2);
        check(tool.catalog.tick() && !tool.catalog.loadingList() && !tool.catalog.tick(), "timeout once");
        tool.catalog.accept(MapAdminResponsePacket.list(lost, MODES, ROWS, ROWS.size(), 1, 0));
        check(tool.catalog.maps().isEmpty() && tool.outbound.isEmpty(), "ignore a late list after timeout");
        tool.load(ROWS);
        var previous = tool.take(DETAIL);
        tool.clock.addAndGet(15_001);
        check(tool.catalog.tick() && !tool.catalog.loadingDetail(), "independent detail timeout");
        tool.catalog.detailRequest();
        var retry = tool.take(DETAIL);
        tool.catalog.accept(details(previous));
        check(tool.catalog.loadingDetail() && tool.catalog.detail() == null, "retry supersedes stale response");
        tool.catalog.accept(details(retry));
        check(tool.catalog.detail() != null && !tool.catalog.loadingDetail(), "explicit retry recovers");
    }

    private void load(List<MapAdminData.MapRow> rows) {
        catalog.refresh();
        var list = take(LIST);
        check(list.offset() == 0 && list.session().equals(catalog.session()), "first page");
        catalog.accept(MapAdminResponsePacket.list(list, MODES, rows, rows.size(), 11, 0));
    }

    private MapAdminRequestPacket take(MapAdminRequestPacket.Operation operation) {
        var request = outbound.poll();
        check(request != null && request.operation() == operation, "expected " + operation + ", got " + request);
        return request;
    }

    private static MapAdminData.MapRow row(RoomId room) {
        return new MapAdminData.MapRow(room, room.gameType(), "idle", true, true, "");
    }

    private static MapAdminResponsePacket details(MapAdminRequestPacket request) {
        return MapAdminResponsePacket.detail(request, new MapAdminData.DetailRow(row(request.room()),
                "minecraft:overworld", "idle", BlockPos.ZERO, new BlockPos(2, 2, 2),
                3, 3, 3, Optional.empty(), true, UUID.randomUUID(), "revision"));
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
