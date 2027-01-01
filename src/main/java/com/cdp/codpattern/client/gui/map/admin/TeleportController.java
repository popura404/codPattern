package com.cdp.codpattern.client.gui.map.admin;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.screen.EndTeleportDraft;
import com.cdp.codpattern.network.map.MapAdminData.EndPoint;
import com.cdp.codpattern.network.map.MapAdminData.TeleportSettings;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import net.minecraft.core.BlockPos;

import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation.*;
import static com.cdp.codpattern.network.map.MapAdminResponsePacket.Code.*;

/** Main-thread editor. Never caches a server permission, position or pending request across screens. */
public final class TeleportController {
    private record Key(String scope, RoomId room) {}
    private record Input(String dimension, String x, String y, String z, String yaw, String revision) {}
    private static final LinkedHashMap<Key, Input> INPUTS = new LinkedHashMap<>(16, .75f, true);
    private final MapCatalogController catalog;
    private final Consumer<MapAdminRequestPacket> send;
    private final LongSupplier clock;
    private MapAdminRequestPacket pending;
    private long started;
    private Key key;
    private EndTeleportDraft draft = new EndTeleportDraft();
    private TeleportSettings settings;
    private String status = "loading";
    private boolean verifying;

    public TeleportController(MapCatalogController catalog, Consumer<MapAdminRequestPacket> send) {
        this(catalog, send, System::currentTimeMillis);
    }

    TeleportController(MapCatalogController catalog, Consumer<MapAdminRequestPacket> send, LongSupplier clock) {
        this.catalog = catalog;
        this.send = send;
        this.clock = clock;
    }

    public boolean active() { return key != null; }
    public RoomId room() { return active() ? key.room() : null; }
    public TeleportSettings settings() { return settings; }
    public boolean busy() { return pending != null; }
    public boolean editable() { return active() && !busy() && settings != null && settings.editable(); }
    public boolean dirty() { return active() && INPUTS.containsKey(key); }
    public boolean canSave() { return editable() && dirty() && draft.canSave(); }
    public boolean canClear() {
        return editable() && !dirty() && room() != null && room().equals(catalog.selected())
                && !settings.revision().isBlank() && settings.point().isPresent();
    }
    public boolean canFillDefault() {
        return editable() && room() != null && settings.defaultsAvailable() && settings.defaultPoint().isPresent();
    }
    public String statusKey() { return status; }
    public String dimension() { return draft.dimension(); }
    public String x() { return draft.x(); }
    public String y() { return draft.y(); }
    public String z() { return draft.z(); }
    public String yaw() { return draft.rawYaw(); }

    public void open(RoomId room) {
        if (busy() || (room != null && !room.equals(catalog.selected()))) return;
        close();
        key = new Key(catalog.scope(), room);
        restoreInput();
        request(room == null ? DEFAULTS : END_POINT_DETAIL, null);
    }

    public void close() {
        pending = null;
        key = null;
        settings = null;
        draft = new EndTeleportDraft();
        verifying = false;
    }

    public void discard() {
        if (!active() || busy()) return;
        INPUTS.remove(key);
        if (settings != null) load();
        else draft = new EndTeleportDraft();
    }

    public void edit(String dimension, String x, String y, String z, String yaw) {
        if (!editable()) return;
        draft.fields(dimension, x, y, z, yaw);
        retain();
        status = dirty() && draft.value().isEmpty() ? "invalid_form" : "ready";
    }

    public void current() { if (editable()) request(CURRENT_POSITION, null); }
    public void fillDefault() { if (canFillDefault()) request(DEFAULTS, null); }

    public void save() {
        if (!canSave() || (room() != null && !room().equals(catalog.selected()))) return;
        var value = draft.value().orElseThrow();
        request(room() == null ? SAVE_DEFAULTS : SAVE_END_POINT, new EndPoint(value.dimension(),
                new BlockPos(value.x(), value.y(), value.z()), value.yaw(), 0));
    }

    void clear() {
        if (canClear()) submit(MapAdminRequestPacket.clearEndPoint(
                catalog.session(), catalog.nextRequest(), room(), settings.revision()));
    }

    private void request(Operation op, EndPoint point) {
        submit(MapAdminRequestPacket.teleport(op, catalog.session(), catalog.nextRequest(),
                op == DEFAULTS ? null : room(), settings == null ? "" : settings.revision(), point));
    }

    private void submit(MapAdminRequestPacket packet) {
        started = clock.getAsLong();
        status = "loading";
        pending = packet;
        send.accept(pending);
    }

    public boolean tick() {
        if (!busy() || clock.getAsLong() - started < 15_000) return false;
        boolean unknown = pending.operation() == SAVE_DEFAULTS || pending.operation() == SAVE_END_POINT;
        pending = null;
        if (unknown) {
            verifying = true;
            request(room() == null ? DEFAULTS : END_POINT_DETAIL, null);
        }
        status = "timeout";
        return true;
    }

    public boolean accept(MapAdminResponsePacket reply) {
        if (!busy() || !pending.session().equals(reply.session()) || pending.requestId() != reply.requestId()
                || pending.operation() != reply.operation()) return false;
        var update = reply.teleportSettings();
        if (update != null && !Objects.equals(pending.room(), update.room())) return false;
        var operation = pending.operation();
        pending = null;
        if (reply.code() == OK && operation == CURRENT_POSITION && reply.currentPosition() != null) {
            fill(reply.currentPosition());
        } else if (reply.code() == OK && operation == DEFAULTS && room() != null && update != null) {
            settings = new TeleportSettings(room(), settings.point(), update.point(), settings.currentPosition(),
                    settings.revision(), settings.editable(), settings.reason(), true);
            if (update.point().isPresent()) fill(update.point().get());
            else status = "global_unset";
        } else if (update != null && Objects.equals(room(), update.room())) {
            boolean saving = operation == SAVE_DEFAULTS || operation == SAVE_END_POINT;
            boolean success = saving && reply.code() == OK;
            var previous = INPUTS.get(key);
            settings = update;
            load();
            if (success) {
                INPUTS.remove(key);
                status = "saved";
                if (room() != null && room().equals(catalog.selected())) catalog.detailRequest();
            } else if (previous != null) {
                restoreInput();
                retain();
                if (dirty() && !previous.revision().equals(settings.revision())) status = "stale";
            }
            if (reply.code() == STALE) status = "stale";
            if (!settings.editable()) status = "unsupported".equals(settings.reason()) ? "unsupported" : "error";
            if (verifying && room() != null && room().equals(catalog.selected())) catalog.detailRequest();
        } else {
            status = switch (reply.code()) {
                case DENIED -> "denied";
                case STALE -> "stale";
                case RATE_LIMIT -> "rate_limited";
                case MISSING -> "invalid_target";
                default -> switch (reply.result()) {
                    case "defaults_unavailable", "invalid_target" -> reply.result();
                    default -> "error";
                };
            };
            if (reply.code() == DENIED || verifying) settings = null;
        }
        verifying = false;
        return true;
    }

    private void fill(EndPoint point) {
        draft.fill(value(point));
        retain();
        status = "draft_filled";
    }

    private void load() {
        draft.load(settings.point().map(TeleportController::value).orElse(null), value(settings.currentPosition()));
        status = settings.point().isEmpty() ? "unset" : "ready";
    }

    private void restoreInput() {
        var input = INPUTS.get(key);
        if (input != null) draft.fields(input.dimension(), input.x(), input.y(), input.z(), input.yaw());
    }

    private void retain() {
        if (draft.dirty() || (settings.point().isEmpty() && (!dimension().equals(settings.currentPosition().dimensionId())
                || Float.compare(draft.yaw(), settings.currentPosition().yaw()) != 0))) {
            INPUTS.put(key, new Input(dimension(), x(), y(), z(), yaw(), settings.revision()));
            if (INPUTS.size() > 256) INPUTS.remove(INPUTS.keySet().iterator().next());
        } else INPUTS.remove(key);
    }

    private static EndTeleportDraft.Value value(EndPoint point) {
        var pos = point.position();
        return new EndTeleportDraft.Value(point.dimensionId(), pos.getX(), pos.getY(), pos.getZ(), point.yaw());
    }
}
