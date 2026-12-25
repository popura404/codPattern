package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentCreation;
import com.cdp.codpattern.app.match.deployment.DeploymentResult;
import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.map.shared.MapToolsClient;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;

import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** The read baseline and selection belong to one open deployment tool, never to a widget or item stack. */
public final class DeploymentWorkspace {
    private final ToolGrant grant;
    private final MapCatalogController catalog;
    private final BiFunction<ToolGrant, RoomId, Long> read;
    private final LongSupplier millis;
    private DeploymentSnapshot snapshot;
    private long pending, started;
    private String error = "", team = "";
    private SpawnPointKind kind = SpawnPointKind.INITIAL;
    private List<Point> layer = List.of();
    private Point selected;
    private DraftStore store;
    private CreationDraft creation;
    private boolean writing, closed, uncertain;
    private String notice = "";
    private long noticeVersion;

    @FunctionalInterface interface Registration {
        boolean submit(ToolGrant grant, DeploymentCreation data, Consumer<DeploymentResult> done);
    }
    private final Registration registration;

    public DeploymentWorkspace(ToolGrant grant, MapCatalogController catalog,
                               BiFunction<ToolGrant, RoomId, Long> read, LongSupplier millis) {
        this(grant, catalog, read, millis, null, MapToolsClient::create);
    }

    DeploymentWorkspace(ToolGrant grant, MapCatalogController catalog, BiFunction<ToolGrant, RoomId, Long> read,
                        LongSupplier millis, DraftStore store, Registration registration) {
        this.grant = grant;
        this.catalog = catalog;
        this.read = read;
        this.millis = millis;
        this.store = store;
        this.registration = registration;
    }

    public MapCatalogController catalog() { return catalog; }
    public DeploymentSnapshot snapshot() { return snapshot; }
    public Point selected() { return selected; }
    public String team() { return team; }
    public SpawnPointKind kind() { return kind; }
    public List<Point> layer() { return layer; }
    public String error() { return error; }
    public boolean loading() { return pending != 0 || catalog.loadingList(); }
    public boolean writing() { return writing; }
    public CreationDraft creation() { return creation; }
    public String dimension() { return grant.dimension(); }
    public String notice() {
        if (writing) return "registering";
        if (creation == null) return notice;
        if (uncertain) return "unknown_result";
        if (noticeVersion == creation.version() && !notice.isEmpty()) return notice;
        return creation.memoryOnly() ? "memory_only" : "";
    }
    public boolean dynamic() {
        return snapshot != null && DeploymentSchema.find(snapshot.room().gameType()).map(DeploymentSchema::dynamic).orElse(false);
    }

    public void refresh() {
        if (writing) return;
        if (creation != null) creation.flush();
        invalidate();
        catalog.refresh();
    }

    public void select(RoomId room) {
        if (writing || catalog.loadingList() || catalog.visible().stream().noneMatch(row -> row.roomId().equals(room))) return;
        if (creation != null) leave(false);
        catalog.select(room);
        load();
    }

    public void mode(String id) {
        if (writing || catalog.loadingList()) return;
        if (creation != null) {
            catalog.mode(id);
            return;
        }
        RoomId before = catalog.selected();
        catalog.mode(id);
        if (!Objects.equals(before, catalog.selected())) load();
    }

    public void accept(MapAdminResponsePacket response) {
        if (!catalog.accept(response) || catalog.loadingList()) return;
        if ("ready".equals(catalog.statusKey()) || "partial_banner".equals(catalog.statusKey())) {
            if (uncertain && catalog.partialErrors() == 0) {
                uncertain = false;
                notice("");
            }
            if (creation == null) load();
        }
    }

    private void invalidate() {
        pending = 0;
        snapshot = null;
        selected = null;
        team = "";
        kind = SpawnPointKind.INITIAL;
        layer = List.of();
        error = "";
    }

    private void load() {
        invalidate();
        var target = catalog.selected();
        if (target == null) return;
        if (DeploymentSchema.find(target.gameType()).isEmpty()) {
            error = "unsupported";
            return;
        }
        started = millis.getAsLong();
        pending = read.apply(grant, target);
        if (pending <= 0) {
            pending = 0;
            error = "expired";
        }
    }

    public boolean receive(long request, RoomId room, DeploymentSnapshot data, String failure) {
        if (pending == 0 || request != pending || !Objects.equals(catalog.selected(), room)
                || data != null && !room.equals(data.room())) return false;
        pending = 0;
        if (data == null) {
            error = failure == null || failure.isBlank() ? "error" : failure;
            return true;
        }
        snapshot = data;
        if (!data.teams().isEmpty()) layer(data.teams().get(0), SpawnPointKind.INITIAL);
        return true;
    }

    public void tick() {
        if (creation != null && !writing) creation.tick();
        catalog.tick();
        if (pending != 0 && millis.getAsLong() - started >= 15_000L) {
            pending = 0;
            error = "timeout";
        }
    }

    public boolean canCreate(String mode) {
        return mode != null && catalog.modes().stream().anyMatch(row -> row.id().equals(mode))
                && DeploymentSchema.find(mode).filter(DeploymentSchema::create).isPresent();
    }

    public boolean newMap(String mode) {
        if (closed || writing || catalog.loadingList() || !canCreate(mode)) return false;
        if (creation != null && mode.equals(creation.mode())) return true;
        if (creation != null) leave(false);
        invalidate();
        if (store == null) store = DraftStore.forGrant(grant);
        creation = store.creation(mode);
        notice(creation.restored() ? "restored" : "");
        return true;
    }

    private void notice(String code) {
        notice = code;
        noticeVersion = creation == null ? 0 : creation.version();
    }

    public void saveDraft() {
        if (!closed && !writing && creation != null) notice(creation.flush() ? "stashed" : "memory_only");
    }

    private boolean leave(boolean discard) {
        boolean ok = discard ? creation.discard() : creation.flush();
        creation = null;
        uncertain = false;
        notice(ok ? "" : discard ? "discard_failed" : "memory_only");
        return ok;
    }

    boolean finishCreation(boolean discard) {
        if (closed || writing || creation == null) return false;
        if (!discard && !creation.flush()) {
            notice("memory_only");
            return false;
        }
        return leave(discard);
    }

    public void stopCreation(boolean discard) {
        if (closed || writing || creation == null) return;
        leave(discard);
        if (!catalog.loadingList()) load();
    }

    public String issue() {
        if (creation == null) return "incomplete";
        if (uncertain) return "unknown_result";
        String issue = creation.validate();
        if (!issue.isEmpty()) return issue;
        String name = creation.name().trim();
        for (var row : catalog.maps()) {
            var id = row.roomId();
            if (creation.mode().equals(id.gameType()) && id.mapName().equalsIgnoreCase(name)) return "duplicate_map";
        }
        return "";
    }

    public void register() {
        if (closed || writing || catalog.loadingList() || creation == null || !issue().isEmpty()) return;
        creation.flush();
        var draft = creation;
        var data = draft.data();
        var target = RoomId.of(data.mode(), data.name());
        writing = true;
        if (!registration.submit(grant, data, result -> {
            if (closed || !writing || creation != draft) return;
            writing = false;
            if (!result.success() || !target.equals(result.room()) || result.revision().isBlank()) {
                String failure = result.success() ? "unknown_result" : result.error();
                uncertain = "unknown_result".equals(failure);
                notice(failure);
                return;
            }
            leave(true);
            invalidate();
            catalog.follow(result.room());
        })) {
            writing = false;
            notice("expired");
        }
    }

    public void close() {
        if (!closed && creation != null) creation.flush();
        closed = true;
    }

    public void layer(String name, SpawnPointKind type) {
        if (snapshot == null || !snapshot.teams().contains(name) || type == null
                || type == SpawnPointKind.DYNAMIC_CANDIDATE && !dynamic()) return;
        team = name;
        kind = type;
        selected = null;
        layer = snapshot.points().stream().filter(p -> p.team().equals(team) && p.kind() == kind).toList();
    }

    public void selectPoint(Point point) {
        if (point == null || layer.contains(point)) selected = point;
    }
}
