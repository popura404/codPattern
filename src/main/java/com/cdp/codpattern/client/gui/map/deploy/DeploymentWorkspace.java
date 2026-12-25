package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;

import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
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

    public DeploymentWorkspace(ToolGrant grant, MapCatalogController catalog,
                               BiFunction<ToolGrant, RoomId, Long> read, LongSupplier millis) {
        this.grant = grant;
        this.catalog = catalog;
        this.read = read;
        this.millis = millis;
    }

    public MapCatalogController catalog() { return catalog; }
    public DeploymentSnapshot snapshot() { return snapshot; }
    public Point selected() { return selected; }
    public String team() { return team; }
    public SpawnPointKind kind() { return kind; }
    public List<Point> layer() { return layer; }
    public String error() { return error; }
    public boolean loading() { return pending != 0 || catalog.loadingList(); }
    public boolean dynamic() {
        return snapshot != null && DeploymentSchema.find(snapshot.room().gameType()).map(DeploymentSchema::dynamic).orElse(false);
    }

    public void refresh() {
        invalidate();
        catalog.refresh();
    }

    public void select(RoomId room) {
        if (catalog.loadingList() || catalog.visible().stream().noneMatch(row -> row.roomId().equals(room))) return;
        catalog.select(room);
        load();
    }

    public void mode(String id) {
        if (catalog.loadingList()) return;
        RoomId before = catalog.selected();
        catalog.mode(id);
        if (!Objects.equals(before, catalog.selected())) load();
    }

    public void accept(MapAdminResponsePacket response) {
        if (!catalog.accept(response) || catalog.loadingList()) return;
        if ("ready".equals(catalog.statusKey()) || "partial_banner".equals(catalog.statusKey())) load();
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
        catalog.tick();
        if (pending != 0 && millis.getAsLong() - started >= 15_000L) {
            pending = 0;
            error = "timeout";
        }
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
