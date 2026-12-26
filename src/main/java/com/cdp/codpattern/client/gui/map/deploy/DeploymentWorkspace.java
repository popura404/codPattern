package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet;
import com.cdp.codpattern.app.match.deployment.DeploymentCreation;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentRange;
import com.cdp.codpattern.app.match.deployment.DeploymentResult;
import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.map.shared.MapToolsClient;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.util.Mth;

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
    private com.cdp.codpattern.app.match.deployment.api.DeploymentView extension;
    public com.cdp.codpattern.app.match.deployment.api.DeploymentView extension() { return extension; }
    private long pending, started;
    private String error = "", team = "";
    private SpawnPointKind kind = SpawnPointKind.INITIAL;
    private List<Point> layer = List.of();
    private Point selected;
    private final DraftStore store;
    private CreationDraft creation;
    private PointDraft draft;
    private float yaw;
    private boolean writing, closed, uncertain, finish;
    private RoomId created;
    private String target = "";
    private String notice = "";
    private long noticeVersion;
    private LegacyDeployment legacy, pendingImport, legacyCreation;
    private boolean legacyChoice;

    @FunctionalInterface interface Registration {
        boolean submit(ToolGrant grant, DeploymentCreation data, Consumer<DeploymentResult> done);
    }
    @FunctionalInterface interface Submission {
        boolean submit(ToolGrant grant, DeploymentChangeSet changes, Consumer<DeploymentResult> done);
    }
    private final Registration registration;

    public DeploymentWorkspace(ToolGrant grant, MapCatalogController catalog,
                               BiFunction<ToolGrant, RoomId, Long> read, LongSupplier millis) {
        this(grant, catalog, read, millis, DraftStore.forGrant(grant), MapToolsClient::create);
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
    void legacy(LegacyDeployment source) { legacy = source; }
    boolean legacyCreator() { return legacyCreation != null; }
    boolean needsLegacyChoice() {
        boolean open = legacyChoice;
        legacyChoice = false;
        return open;
    }
    public DeploymentSnapshot snapshot() { return snapshot; }
    public Point selected() { return selected; }
    public String team() { return team; }
    public SpawnPointKind kind() { return kind; }
    public List<Point> layer() { return layer; }
    public String error() { return error; }
    public boolean loading() { return pending != 0 || catalog.loadingList(); }
    public boolean writing() { return writing; }
    public CreationDraft creation() { return creation; }
    public PointDraft draft() { return draft; }
    public String target() { return target; }
    public boolean finish() { return finish; }
    public boolean dirty() { return draft != null && (draft.dirty() || draft.conflict()); }
    RangeSelection selection() { return draft == null ? null : draft.selection(); }
    public boolean resizing() { return selection() != null; }
    public int corner() { return resizing() ? selection().next() : 0; }
    public DeploymentRange range() { return resizing() ? selection().data() : null; }

    boolean canResize() {
        return editable() && DeploymentSchema.find(snapshot.room().gameType()).filter(DeploymentSchema::resize).isPresent();
    }

    public boolean beginRange() {
        if (!canResize() || !draft.beginRange()) return false;
        selected = null;
        notice("");
        return true;
    }

    public void corner(int index, Hit hit) {
        if (resizing() && !writing && !closed && hit != null && hit.valid() && selection().move(index, hit)) notice("");
    }

    public boolean applyRange() {
        if (!resizing() || writing || closed) return false;
        String issue = selection().validate();
        if (!issue.isEmpty()) {
            notice(issue);
            return false;
        }
        if (!draft.applyRange()) {
            notice(draft.error().isEmpty() ? "no_changes" : draft.error());
            return false;
        }
        updated(true, null);
        return true;
    }

    public void cancelRange() {
        if (resizing() && !writing && draft.cancelRange()) notice("");
    }

    int excluded() {
        return draft == null ? 0 : resizing() ? selection().outsideCount()
                : draft.changes().range() == null ? 0 : draft.outsideCount();
    }

    String saveIssue() {
        if (resizing()) return "range_pending";
        if (!editable()) return blocked();
        return excluded() > 0 ? "outside_range" : "";
    }
    public float yaw() { return yaw; }
    boolean canBind() { return grant.source() == ToolSource.LEGACY_SPAWN && editable(); }
    void bind() { if (canBind()) MapToolsClient.bind(grant, draft.baseline(), team, kind); }
    void bindingResult(String code) { if (canBind()) notice(code); }
    public void yaw(float angle) { if (Float.isFinite(angle)) yaw = Mth.wrapDegrees(angle); }
    boolean beginPlacement() {
        boolean place = created != null && editable() && created.equals(snapshot.room())
                && supports(DeploymentSchema.Action.ADD);
        created = null;
        return place;
    }
    public String dimension() { return grant.dimension(); }
    public String notice() {
        if (writing) return creation == null ? "saving" : "registering";
        if (uncertain) return "unknown_result";
        if (creation == null) {
            if (!notice.isEmpty()) return notice;
            if (draft != null && draft.conflict()) return "conflict";
            return draft != null && draft.memoryOnly() ? "memory_only" : "";
        }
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
        legacyCreation = null;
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
            if (uncertain && catalog.partialErrors() == 0 && (creation == null || creation.operation() == null)) {
                uncertain = false;
                notice("");
            }
            if (legacy != null) openLegacy();
            else if (creation == null) load();
        }
    }

    private void openLegacy() {
        var input = legacy;
        legacy = null;
        if (input.creator()) {
            legacyCreation = input;
            if (newMap(input.mode())) return;
            notice("legacy_partial");
        } else {
            var room = input.room();
            if (room != null && catalog.maps().stream().anyMatch(row -> room.equals(row.roomId()))) {
                catalog.mode(room.gameType());
                catalog.search("");
                select(room);
                if (pending != 0) pendingImport = input;
                return;
            }
            notice("legacy_target");
        }
        legacyChoice = true;
    }

    private void invalidate() {
        if (draft != null) {
            notice(draft.flush() ? "" : "memory_only");
            draft = null;
            uncertain = false;
        }
        pending = 0;
        pendingImport = null;
        snapshot = null;
        extension = null;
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
            if (com.cdp.codpattern.app.match.ModeModules.catalog().deploymentProvider(target.gameType()).isEmpty()) {
                error = "unsupported";
                return;
            }
            started = millis.getAsLong();
            long[] id = new long[1];
            pending = id[0] = com.cdp.codpattern.client.gui.map.shared.DeploymentLink.select(grant, target,
                    (view, failure) -> {
                        if (closed || pending != id[0] || !target.equals(catalog.selected())) return;
                        pending = 0;
                        extension = view;
                        error = view == null ? failure : view.blocked();
                    });
            if (pending <= 0) { pending = 0; error = "unsupported"; }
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
        var input = pendingImport;
        pendingImport = null;
        if (data == null) {
            error = failure == null || failure.isBlank() ? "error" : failure;
            return true;
        }
        if (!data.revision().isBlank() && data.dimension().equals(grant.dimension())) {
            draft = store.points(data);
            if (draft.conflict()) notice("conflict");
            else if (draft.restored()) notice("restored");
        }
        snapshot = draft == null ? data : draft.snapshot();
        if (input != null) importPoint(input);
        else if (!data.teams().isEmpty()) layer(data.teams().get(0), SpawnPointKind.INITIAL);
        return true;
    }

    private void importPoint(LegacyDeployment input) {
        if (!snapshot.room().equals(input.room()) || !snapshot.teams().contains(input.team()) || input.kind() == null
                || input.kind() == SpawnPointKind.DYNAMIC_CANDIDATE && !dynamic()) {
            notice("legacy_target");
            return;
        }
        layer(input.team(), input.kind());
        if (draft == null || !editable() || resizing()) return;
        yaw(input.yaw());
        created = snapshot.room();
        if (!input.warning().isEmpty()) notice(input.warning());
        else if (input.point() == null) notice("legacy_imported");
        else if (place(input.point()).isEmpty()) notice("legacy_pick");
    }

    public void tick() {
        if (creation != null && !writing) creation.tick();
        if (draft != null && !writing) draft.tick();
        catalog.tick();
        if (pending != 0 && millis.getAsLong() - started >= 15_000L) {
            pending = 0;
            error = "timeout";
        }
    }

    public boolean canCreate(String mode) {
        return mode != null && catalog.modes().stream().anyMatch(row -> row.id().equals(mode))
                && (DeploymentSchema.find(mode).filter(DeploymentSchema::create).isPresent()
                || com.cdp.codpattern.client.gui.map.shared.DeploymentLink.allows(mode,
                        com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access.CREATE));
    }

    public boolean newMap(String mode) {
        if (closed || writing || catalog.loadingList() || !canCreate(mode)) return false;
        if (creation != null && mode.equals(creation.mode())) return true;
        if (creation != null) leave(false);
        invalidate();
        creation = store.creation(mode);
        notice(legacyCreation != null ? legacyCreation.fill(creation) : creation.restored() ? "restored" : "");
        legacyCreation = null;
        if (creation.operation() != null) checkCreation(creation);
        return true;
    }

    private void checkCreation(CreationDraft draft) {
        uncertain = true;
        notice("unknown_result");
        var room = RoomId.of(draft.mode(), draft.target());
        com.cdp.codpattern.client.gui.map.shared.DeploymentLink.status(grant, room, draft.operation(),
                draft.digest(), true, result -> {
                    if (closed || creation != draft || !uncertain) return;
                    if (result.success() && room.equals(result.room()) && !result.revision().isBlank()) {
                        if (!draft.validate().isEmpty() || !draft.digest().equals(
                                com.cdp.codpattern.app.match.deployment.api.DeploymentAccess.digest(draft.data()))) {
                            notice("conflict");
                            return;
                        }
                        followCreated(result.room());
                    } else if (result.error().equals("duplicate_map") || result.error().equals("create_failed")) {
                        draft.submitted(null, null);
                        uncertain = false;
                        notice(result.error());
                    }
                });
    }

    private void followCreated(RoomId room) {
        leave(true);
        invalidate();
        created = room;
        catalog.follow(room);
    }

    private void notice(String code) {
        notice = code;
        target = "";
        noticeVersion = creation == null ? 0 : creation.version();
    }

    public void saveDraft() {
        if (closed || writing) return;
        if (creation != null) notice(creation.flush() ? "stashed" : "memory_only");
        else if (draft != null) notice(draft.flush() ? "stashed" : "memory_only");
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
        boolean extended = DeploymentSchema.find(data.mode()).isEmpty();
        if (extended) draft.submitted(java.util.UUID.randomUUID(),
                com.cdp.codpattern.app.match.deployment.api.DeploymentAccess.digest(data));
        Consumer<DeploymentResult> done = result -> {
            if (closed || !writing || creation != draft) return;
            writing = false;
            if (!result.success() || !target.equals(result.room()) || result.revision().isBlank()) {
                String failure = result.success() ? "unknown_result" : result.error();
                uncertain = "unknown_result".equals(failure) || extended && "recovery_required".equals(failure);
                if (extended && !uncertain) draft.submitted(null, null);
                notice(failure);
                return;
            }
            followCreated(result.room());
        };
        boolean sent = extended ? MapToolsClient.extended(grant, draft.operation(), "create",
                com.cdp.codpattern.network.map.DeploymentCommands.create(data), done)
                : registration.submit(grant, data, done);
        if (!sent) {
            writing = false;
            uncertain = extended;
            notice(extended ? "unknown_result" : "expired");
        }
    }

    public void close() {
        if (!closed && creation != null) creation.flush();
        if (!closed && draft != null) draft.flush();
        closed = true;
    }

    public void layer(String name, SpawnPointKind type) {
        if (snapshot == null || !snapshot.teams().contains(name) || type == null
                || type == SpawnPointKind.DYNAMIC_CANDIDATE && !dynamic()) return;
        if (notice.startsWith("legacy_")) notice("");
        team = name;
        kind = type;
        selected = null;
        layer = snapshot.points().stream().filter(p -> p.team().equals(team) && p.kind() == kind).toList();
    }

    public void selectPoint(Point point) {
        if (point == null || layer.contains(point)) selected = point;
    }

    public boolean editable() {
        return draft != null && !closed && !finish && !writing && !uncertain && !draft.conflict() && !resizing()
                && snapshot.blocked().isEmpty() && !team.isEmpty();
    }

    boolean supports(DeploymentSchema.Action action) {
        return snapshot != null && DeploymentSchema.find(snapshot.room().gameType())
                .filter(s -> s.supports(kind, action)).isPresent();
    }

    private String blocked() {
        if (writing) return "saving";
        if (uncertain) return "unknown_result";
        if (draft != null && draft.conflict()) return "conflict";
        if (snapshot != null && !snapshot.blocked().isEmpty()) return snapshot.blocked();
        return "invalid_target";
    }

    private String updated(boolean ok, Point selection) {
        if (!ok) {
            notice(draft.error().isEmpty() ? "invalid_target" : draft.error());
            return notice;
        }
        snapshot = draft.snapshot();
        layer(team, kind);
        selectPoint(selection);
        notice("");
        return "";
    }

    public String place(Hit hit) {
        if (!editable()) return blocked();
        var point = draft.add(team, kind, hit, yaw);
        return updated(point != null, point);
    }

    public String move(Point point, Hit hit) {
        if (!editable()) return blocked();
        if (point == null || !layer.contains(point)) return "invalid_target";
        var moved = draft.move(point, hit);
        return updated(moved != null, moved);
    }

    public String delete(Point point) {
        if (!editable()) return blocked();
        if (point == null || !layer.contains(point)) return "invalid_target";
        return updated(draft.delete(point), null);
    }

    public String rotate(float angle) {
        if (!editable()) return blocked();
        if (selected == null || !Float.isFinite(angle)) return "invalid_target";
        var point = draft.yaw(selected, Mth.wrapDegrees(angle));
        return updated(point != null, point);
    }

    public void clear() { if (editable() && !layer.isEmpty()) updated(draft.clear(team, kind), null); }
    public void merge() { if (editable()) updated(draft.merge(), null); }
    public void undo() { if (editable() && draft.canUndo()) updated(draft.undo(), null); }
    public void redo() { if (editable() && draft.canRedo()) updated(draft.redo(), null); }
    public void jump(int step) { if (editable() && step != draft.step()) updated(draft.jump(step), null); }
    public void reapply() {
        if (draft != null && !writing && draft.canReapply() && snapshot.blocked().isEmpty())
            updated(draft.reapply(), null);
    }

    void keepAndExit() {
        if (draft == null || writing) return;
        if (draft.flush()) finish = true;
        else notice("memory_only");
    }

    public void discard(boolean exit) {
        if (draft == null || writing) return;
        boolean ok = draft.discard();
        if (ok) {
            uncertain = false;
            updated(true, null);
            finish = exit;
        } else notice("discard_failed");
    }

    public void save() { save(false); }
    public void save(boolean exit) { save(exit, MapToolsClient::save); }
    void save(boolean exit, Submission submit) {
        if (draft == null || !draft.dirty()) return;
        String issue = saveIssue();
        if (!issue.isEmpty()) {
            if (!writing) notice(issue);
            return;
        }
        draft.flush();
        var current = draft;
        var changes = current.changes();
        writing = true;
        notice("");
        if (!submit.submit(grant, changes, result -> {
            if (closed || !writing || draft != current) return;
            writing = false;
            if (!result.success() || !changes.room().equals(result.room()) || result.revision().isBlank()) {
                String failure = result.success() ? "unknown_result" : result.error();
                uncertain = "unknown_result".equals(failure);
                if ("stale".equals(failure)) load();
                notice(failure);
                target = result.target();
                return;
            }
            boolean discarded = current.discard();
            draft = null;
            finish = exit && discarded;
            if (!finish) load();
            notice(discarded ? "saved" : "discard_failed");
        })) {
            writing = false;
            notice("expired");
        }
    }
}
