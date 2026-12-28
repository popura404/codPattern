package com.cdp.codpattern.client.gui.map.shared;

import com.cdp.codpattern.app.match.management.MapDeletionCoordinator;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.MapAdminData.DetailRow;
import com.cdp.codpattern.network.map.MapAdminData.MapRow;
import com.cdp.codpattern.network.map.MapAdminData.ModeRow;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Client-thread catalog. A partial page chain is never published or used to retarget a selection. */
public final class MapCatalogController {
    private final UUID session = UUID.randomUUID();
    private final MapSelectionModel selection;
    private final Consumer<MapAdminRequestPacket> send;
    private final LongSupplier clock;
    private final boolean autoDetail;
    private final List<MapRow> staging = new ArrayList<>();
    private final Set<RoomId> seen = new HashSet<>();
    private List<ModeRow> modes = List.of(), stagedModes = List.of();
    private List<MapRow> maps = List.of(), visible = List.of();
    private RoomId selected, requested;
    private DetailRow detail;
    private MapDeletionCoordinator.View deletion;
    private long serial, listId, detailId, started;
    private int fingerprint, total, partialErrors;
    private boolean initial = true;
    private String filter = "", search = "", statusKey = "loading";

    public MapCatalogController(MapSelectionModel selection, Consumer<MapAdminRequestPacket> send) {
        this(selection, send, System::currentTimeMillis);
    }

    public MapCatalogController(MapSelectionModel selection, Consumer<MapAdminRequestPacket> send, LongSupplier clock) {
        this(selection, send, clock, true);
    }

    public MapCatalogController(MapSelectionModel selection, Consumer<MapAdminRequestPacket> send, boolean autoDetail) {
        this(selection, send, System::currentTimeMillis, autoDetail);
    }

    private MapCatalogController(MapSelectionModel selection, Consumer<MapAdminRequestPacket> send, LongSupplier clock, boolean autoDetail) {
        this.autoDetail = autoDetail;
        this.selection = selection;
        this.send = send;
        this.clock = clock;
    }

    public String scope() { return selection.key(); }
    public UUID session() { return session; }
    public long nextRequest() { return ++serial; }
    public List<ModeRow> modes() { return modes; }
    public List<MapRow> maps() { return maps; }
    public List<MapRow> visible() { return visible; }
    public RoomId selected() { return selected; }
    public DetailRow detail() { return detail; }
    public MapDeletionCoordinator.View deletion() { return deletion; }
    public boolean loadingList() { return listId != 0; }
    public boolean loadingDetail() { return detailId != 0; }
    public String filter() { return filter; }
    public String search() { return search; }
    public String statusKey() { return statusKey; }
    public int partialErrors() { return partialErrors; }

    public void refresh() {
        cancelReads();
        statusKey = "loading";
        page();
    }

    private void page() {
        started = clock.getAsLong();
        listId = nextRequest();
        send.accept(MapAdminRequestPacket.list(session, listId, staging.size(), staging.isEmpty() ? 0 : fingerprint));
    }

    public void detailRequest() {
        if (!autoDetail || selected == null || loadingList()) return;
        started = clock.getAsLong();
        requested = selected;
        detailId = nextRequest();
        send.accept(MapAdminRequestPacket.detail(session, detailId, requested));
    }

    public boolean tick() {
        if (!(loadingList() || loadingDetail()) || clock.getAsLong() - started < 15_000) return false;
        cancelReads();
        statusKey = "request_timeout";
        return true;
    }

    private void cancelReads() {
        listId = detailId = 0;
        detail = null;
        requested = null;
        deletion = null;
        staging.clear();
        seen.clear();
    }

    public void select(RoomId id) {
        if (loadingList() || id == null || visible.stream().noneMatch(row -> row.roomId().equals(id))) return;
        cancelReads();
        selected = id;
        selection.remember(id);
        detailRequest();
    }

    public void mode(String id) {
        if (loadingList() || (!id.isEmpty() && modes.stream().noneMatch(row -> row.id().equals(id)))) return;
        filter = id;
        updateVisible();
        if (!id.isEmpty()) selection.mode(id);
        if (contains(visible, selected)) return;
        cancelReads();
        selected = null;
        chooseDefault();
    }

    public void search(String query) {
        search = Objects.requireNonNullElse(query, "");
        updateVisible();
    }

    private void updateVisible() {
        String term = search.trim().toLowerCase(Locale.ROOT);
        visible = maps.stream().filter(row -> filter.isEmpty() || filter.equals(row.roomId().gameType()))
                .filter(row -> term.isEmpty() || row.roomId().mapName().toLowerCase(Locale.ROOT).contains(term)).toList();
    }

    private static boolean contains(List<MapRow> rows, RoomId id) {
        return id != null && rows.stream().anyMatch(row -> row.roomId().equals(id));
    }

    private void chooseDefault() {
        var preferred = selection.preferred(filter);
        if (contains(visible, preferred)) select(preferred);
        else if (!visible.isEmpty()) select(visible.get(0).roomId());
    }

    public void renamed(RoomId old, RoomId next) {
        if (!Objects.equals(old, selected) || old == null || next == null || !old.gameType().equals(next.gameType())) return;
        follow(next);
    }

    /** Explicit server acknowledgement of creation or rename. */
    public void follow(RoomId next) {
        selected = Objects.requireNonNull(next);
        initial = false;
        filter = next.gameType();
        search = "";
        selection.remember(next);
        refresh();
    }

    public void deleted(RoomId old) {
        if (old == null || !old.equals(selected)) return;
        selection.remove(old);
        selected = null;
        refresh();
    }

    public boolean accept(MapAdminResponsePacket response) {
        if (!session.equals(response.session()) || response.requestId() <= 0) return false;
        return switch (response.operation()) {
            case LIST -> {
                if (listId != response.requestId()) yield false;
                listId = 0;
                acceptPage(response);
                yield true;
            }
            case DETAIL -> {
                if (detailId != response.requestId() || !Objects.equals(requested, selected)) yield false;
                detailId = 0;
                acceptDetail(response);
                yield true;
            }
            default -> false;
        };
    }

    private void acceptPage(MapAdminResponsePacket response) {
        if (response.code() != MapAdminResponsePacket.Code.OK && response.code() != MapAdminResponsePacket.Code.PARTIAL) {
            fail(response.code() == MapAdminResponsePacket.Code.STALE ? "list_changed" : error(response));
            return;
        }
        if (staging.isEmpty()) {
            fingerprint = response.fingerprint();
            total = response.total();
            stagedModes = response.modes();
        }
        if (response.offset() != staging.size() || response.fingerprint() != fingerprint || response.total() != total
                || !stagedModes.equals(response.modes()) || total < staging.size() + response.maps().size()
                || (response.maps().isEmpty() && staging.size() < total)
                || response.maps().stream().anyMatch(row -> !seen.add(row.roomId()))) {
            fail("list_changed");
            return;
        }
        staging.addAll(response.maps());
        if (staging.size() < total) {
            page();
            return;
        }
        maps = List.copyOf(staging);
        modes = stagedModes;
        staging.clear();
        seen.clear();
        partialErrors = response.errorCount();
        statusKey = partialErrors > 0 ? "partial_banner" : "ready";
        if (initial) filter = selection.mode();
        if (modes.stream().noneMatch(mode -> mode.id().equals(filter))) filter = "";
        updateVisible();
        if (selected != null && !contains(maps, selected)) {
            selection.remove(selected);
            selected = null;
            statusKey = "missing";
        } else if (selected != null) detailRequest();
        else if (initial) chooseDefault();
        initial = false;
    }

    private void acceptDetail(MapAdminResponsePacket response) {
        if (response.code() != MapAdminResponsePacket.Code.OK || response.detail() == null
                || !response.detail().summary().roomId().equals(selected)
                || (response.deletion() != null && !response.deletion().room().equals(selected))) {
            fail(error(response));
            if (response.code() == MapAdminResponsePacket.Code.MISSING) selected = null;
            return;
        }
        detail = response.detail();
        deletion = response.deletion();
        statusKey = partialErrors > 0 ? "partial_banner" : "ready";
    }

    private void fail(String key) {
        cancelReads();
        statusKey = key;
    }

    public static String error(MapAdminResponsePacket response) {
        return switch (response.code()) {
            case DENIED -> "denied";
            case MISSING -> "missing";
            case STALE -> "stale";
            case RATE_LIMIT -> "rate_limited";
            case ERROR -> switch (response.result()) {
                case "deletion_active_limit", "deletion_history_limit" -> response.result();
                default -> "error";
            };
            default -> "error";
        };
    }
}
