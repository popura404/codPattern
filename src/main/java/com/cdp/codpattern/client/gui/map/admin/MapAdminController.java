package com.cdp.codpattern.client.gui.map.admin;

import com.cdp.codpattern.app.match.management.MapDeletionCoordinator;
import com.cdp.codpattern.app.match.management.MapNameValidation;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.map.shared.MapSelectionModel;
import com.cdp.codpattern.network.map.MapAdminData;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket.Code;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation.*;

/** Client-thread management state. One owner, one request sequence, no widget references. */
public final class MapAdminController {
    private static final long TIMEOUT_MS = 15_000;
    private static final int DELETE_INTERVAL = 40;
    private static final int END_INTERVAL = 60;

    public record Confirmation(Operation operation, RoomId room, String revision, UUID generation,
                               MapDeletionCoordinator.View preview) {}
    public record Recovery(UUID generation, int online, int offline, int entities) {}

    private final MapCatalogController catalog;
    private final Consumer<MapAdminRequestPacket> send;
    private final LongSupplier millis;
    private record DraftKey(String scope, RoomId room) {}
    private static final Map<DraftKey, String> NAMES = new LinkedHashMap<>();
    private MapAdminRequestPacket action, poll;
    private long actionAt, pollAt;
    private int ticks;
    private Recovery recovery;
    private Confirmation confirmation;
    private MapDeletionCoordinator.View deletion;
    private String message = "";
    private String result = "";

    public MapAdminController(MapSelectionModel recent, Consumer<MapAdminRequestPacket> send) {
        this(recent, send, System::currentTimeMillis);
    }

    public MapAdminController(MapSelectionModel recent, Consumer<MapAdminRequestPacket> send, LongSupplier millis) {
        this.catalog = new MapCatalogController(recent, send, millis);
        this.send = send;
        this.millis = millis;
    }

    public MapCatalogController catalog() { return catalog; }
    public MapDeletionCoordinator.View deletion() { return deletion; }
    public Recovery recovery() { return recovery; }
    public Confirmation confirmation() { return confirmation; }
    public boolean busy() { return action != null; }
    public boolean deleting() { return deletion != null && deletion.id() != null; }
    public String statusKey() { return message.isEmpty() ? catalog.statusKey() : message; }
    public String actionResult() { return result; }
    private DraftKey key(RoomId room) { return new DraftKey(catalog.scope(), room); }
    public String name() {
        RoomId room = catalog.selected();
        return room == null ? "" : NAMES.getOrDefault(key(room), room.mapName());
    }

    public void editName(String value) {
        RoomId room = catalog.selected();
        if (room == null || busy()) return;
        if (value.equals(room.mapName())) discardName();
        else {
            NAMES.put(key(room), value);
            if (NAMES.size() > 256) NAMES.remove(NAMES.keySet().iterator().next());
        }
    }

    public void discardName() { NAMES.remove(key(catalog.selected())); }

    public boolean dirtyName() {
        return catalog.selected() != null && !MapNameValidation.validate(name()).normalized().equals(catalog.selected().mapName());
    }

    public MapNameValidation.Result validation() {
        RoomId room = catalog.selected();
        return MapNameValidation.rename(name(), room == null ? "" : room.mapName(),
                catalog.maps().stream().map(MapAdminData.MapRow::roomId)
                        .filter(id -> room != null && id.gameType().equals(room.gameType())).map(RoomId::mapName));
    }

    public void refresh() {
        if (busy()) return;
        message = result = "";
        confirmation = null;
        catalog.refresh();
    }

    public void mode(String mode) { navigate(() -> catalog.mode(mode)); }
    public void search(String search) { navigate(() -> catalog.search(search)); }
    public void select(RoomId room) { navigate(() -> catalog.select(room)); }

    private void navigate(Runnable change) {
        if (busy()) return;
        RoomId old = catalog.selected();
        change.run();
        if (!Objects.equals(old, catalog.selected())) {
            message = result = "";
            clearTasks();
        }
    }

    private void clearTasks() {
        recovery = null;
        deletion = null;
        confirmation = null;
        poll = null;
        ticks = 0;
    }

    public boolean ready() {
        return !busy() && !catalog.loadingList() && !catalog.loadingDetail() && catalog.detail() != null
                && catalog.detail().summary().roomId().equals(catalog.selected());
    }

    public boolean can(Operation operation) {
        if (!ready()) return false;
        var detail = catalog.detail();
        if (deleting())
            return deletion.stage() != MapDeletionCoordinator.Stage.DELETING
                    && (operation == DELETE_CANCEL || operation == DELETE_RETRY && !detail.revision().isEmpty());
        return switch (operation) {
            case RENAME -> detail.summary().canRename() && validation().valid();
            case DELETE -> detail.summary().canDelete();
            case FORCE_END -> !detail.summary().disabledReason().equals("management_pending");
            case END_POINT_DETAIL -> !detail.revision().isEmpty();
            default -> false;
        };
    }

    public void rename() {
        if (confirmation == null && can(RENAME))
            start(MapAdminRequestPacket.rename(catalog.session(), catalog.nextRequest(), catalog.selected(),
                    catalog.detail().revision(), validation().normalized()));
    }

    public boolean prepare(Operation operation) {
        if (!can(operation) || (operation != DELETE && operation != DELETE_RETRY
                && operation != DELETE_CANCEL && operation != FORCE_END)) return false;
        confirmation = target(operation);
        return true;
    }

    private Confirmation target(Operation operation) {
        var detail = catalog.detail();
        return new Confirmation(operation, catalog.selected(), detail.revision(),
                operation == FORCE_END && recovery != null ? recovery.generation() : detail.generation(), deletion);
    }

    public void confirm(boolean approved) {
        var intent = confirmation;
        confirmation = null;
        if (!approved || intent == null) return;
        Operation operation = intent.operation();
        if (!can(operation) || !intent.equals(target(operation))) {
            error("stale");
            return;
        }
        long id = catalog.nextRequest();
        UUID session = catalog.session();
        start(switch (operation) {
            case DELETE -> MapAdminRequestPacket.delete(session, id, intent.room(), intent.revision(), intent.generation());
            case DELETE_RETRY, DELETE_CANCEL -> MapAdminRequestPacket.deletionControl(operation, session, id,
                    intent.room(), intent.preview().id(), intent.revision());
            case FORCE_END -> MapAdminRequestPacket.forceEnd(session, id, intent.room(), intent.generation());
            default -> throw new IllegalStateException("Unexpected confirmation");
        });
    }

    private void start(MapAdminRequestPacket request) {
        action = request;
        actionAt = millis.getAsLong();
        poll = null;
        ticks = 0;
        result = "";
        message = "loading";
        send.accept(request);
    }

    public boolean accept(MapAdminResponsePacket response) {
        if (!catalog.session().equals(response.session())) return false;
        RoomId old = catalog.selected();
        if (catalog.accept(response)) {
            if (!Objects.equals(old, catalog.selected())) clearTasks();
            if (response.operation() == DETAIL && catalog.detail() != null) {
                deletion = catalog.deletion();
                if (deleting() || recovery != null && !recovery.generation().equals(catalog.detail().generation()))
                    recovery = null;
                poll = null;
                ticks = 0;
            }
            if (response.code() != Code.OK && response.code() != Code.PARTIAL) {
                message = result = "";
                if (response.code() == Code.DENIED || response.code() == Code.MISSING) clearTasks();
            }
            return true;
        }
        boolean status = response.operation() == END_STATUS || response.operation() == DELETE_STATUS;
        var request = status ? poll : action;
        if (request == null || request.requestId() != response.requestId() || request.operation() != response.operation()
                || !request.room().equals(catalog.selected())) return false;
        var reported = response.deletion();
        if (reported != null && (!request.room().equals(reported.room())
                || request.operation() != DELETE && !request.generation().equals(reported.id()))) return false;
        if (status) poll = null;
        else action = null;
        message = result = "";
        switch (request.operation()) {
            case RENAME -> {
                showResult(response);
                if (response.code() == Code.OK && response.newRoom() != null
                        && request.room().gameType().equals(response.newRoom().gameType())
                        && request.newName().equals(response.newRoom().mapName())) {
                    NAMES.remove(key(request.room()));
                    clearTasks();
                    catalog.renamed(request.room(), response.newRoom());
                } else if (response.code() == Code.STALE || response.code() == Code.MISSING)
                    catalog.refresh();
            }
            case FORCE_END, END_STATUS -> {
                showResult(response);
                boolean pending = response.code() == Code.OK
                        && ("PENDING".equals(response.result()) || "IN_PROGRESS".equals(response.result()));
                recovery = pending ? new Recovery(request.generation(), response.onlinePending(),
                        response.offlinePending(), response.entitiesPending()) : null;
                if (!status || !pending) catalog.refresh();
            }
            case DELETE, DELETE_STATUS, DELETE_RETRY, DELETE_CANCEL -> {
                if (response.code() != Code.OK) {
                    showResult(response);
                    if (response.code() == Code.MISSING) catalog.refresh();
                    else if (response.code() != Code.DENIED) catalog.detailRequest();
                    else clearTasks();
                } else if (reported == null) {
                    clearTasks();
                    error("stale");
                    catalog.refresh();
                } else if (reported.stage() == MapDeletionCoordinator.Stage.CANCELLED) {
                    clearTasks();
                    result = "CANCELLED";
                    catalog.refresh();
                } else if (reported.stage() == MapDeletionCoordinator.Stage.DELETED) {
                    clearTasks();
                    NAMES.remove(key(request.room()));
                    result = "DELETED";
                    catalog.deleted(request.room());
                } else {
                    deletion = reported;
                    recovery = null;
                    message = "deletion." + reported.stage().name();
                    if (!status) catalog.detailRequest();
                }
            }
            default -> throw new IllegalStateException("Unexpected management response");
        }
        return true;
    }

    private void showResult(MapAdminResponsePacket response) {
        if (response.result().matches("[A-Z_]+")) result = response.result();
        else error(MapCatalogController.error(response));
    }

    private void error(String key) {
        result = "";
        message = key;
    }

    /** Returns true only when visible state has changed. No polling without a task. */
    public boolean tick() {
        boolean changed = catalog.tick();
        if (changed) error("request_timeout");
        if (action != null && millis.getAsLong() - actionAt >= TIMEOUT_MS) {
            error("request_timeout");
            switch (action.operation()) {
                case DELETE -> {
                    actionAt = millis.getAsLong();
                    send.accept(action); // Same request, same ID. No task ID until the server acknowledges.
                }
                case DELETE_CANCEL, DELETE_RETRY -> {
                    action = null;
                    ticks = DELETE_INTERVAL; // Query the known task. Do not blindly replay its control action.
                }
                case FORCE_END -> {
                    recovery = new Recovery(action.generation(), 0, 0, 0);
                    action = null;
                    ticks = END_INTERVAL;
                }
                case RENAME -> {
                    action = null;
                    catalog.refresh();
                }
                default -> throw new IllegalStateException("Unexpected management action");
            }
            changed = true;
        }
        if (poll != null && millis.getAsLong() - pollAt >= TIMEOUT_MS) {
            error("request_timeout");
            poll = null;
            changed = true;
        }
        if (busy() || poll != null || catalog.selected() == null || catalog.loadingList() || catalog.loadingDetail())
            return changed;
        if (deleting() && ++ticks >= DELETE_INTERVAL)
            poll = MapAdminRequestPacket.deletionControl(DELETE_STATUS, catalog.session(),
                    catalog.nextRequest(), catalog.selected(), deletion.id(), "");
        else if (!deleting() && recovery != null && ++ticks >= END_INTERVAL)
            poll = MapAdminRequestPacket.endStatus(catalog.session(), catalog.nextRequest(),
                    catalog.selected(), recovery.generation());
        if (poll != null) {
            ticks = 0;
            pollAt = millis.getAsLong();
            send.accept(poll);
        }
        return changed;
    }
}
