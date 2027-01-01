package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.client.gui.map.shared.DeploymentLink;
import com.cdp.codpattern.network.map.DeploymentCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import java.util.UUID;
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
    private DeploymentView extension;
    private ElementDraft elements;
    // A draft frame owns immutable values and bounds. Selection changes reuse both, edits replace one.
    private record Checked(List<DeploymentData.Element> values, DeploymentRange bounds, List<DeploymentProblem> issues) {
        Checked(ElementDraft draft, List<DeploymentProblem> issues) {
            this(draft.elements(), draft.bounds(), List.copyOf(issues));
        }
        boolean matches(ElementDraft draft) {
            return draft != null && values == draft.elements() && bounds == draft.bounds();
        }
    }
    private Checked checked;
    private record Replacement(long version, String layer, BlockPos pos, long until) {}
    private Replacement replacement;
    private boolean waitingForFeet;
    private long placementSequence;

    boolean cancelPending() {
        boolean active = waitingForFeet || replacement != null && millis.getAsLong() <= replacement.until();
        if (waitingForFeet) DeploymentLink.cancelFeet(grant);
        placementSequence++;
        waitingForFeet = false;
        replacement = null;
        return active;
    }
    public DeploymentView extension() { return extension; }
    public ToolGrant grant() { return grant; }
    public ElementDraft elements() { return elements; }
    public List<DeploymentProblem> problems() {
        if (checked != null && !checked.matches(elements)) checked = null;
        return checked == null ? List.of() : checked.issues();
    }
    public void message(String code) { notice(code); }
    private long pending, started;
    private String error = "", team = "";
    private SpawnPointKind kind = SpawnPointKind.INITIAL;
    private List<Point> layer = List.of();
    private Point selected;
    private final DraftStore store;
    private CreationDraft creation;
    private PointDraft draft;
    private float yaw;
    private boolean writing, opening, closed, uncertain, finish;
    private record Remembered(RoomId room, String layer, String scope, String id) {}
    private record AfterRead(RoomId room, String revision, Runnable action) {}
    private Remembered remembered;
    private Runnable afterWrite;
    private AfterRead afterRead;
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
    public boolean writing() { return writing || opening || afterRead != null; }
    boolean uncertain() { return uncertain; }
    void opening(boolean value) {
        opening = value;
        if (value) cancelPending();
    }

    void rememberSelection() {
        if (elements == null) return;
        var selected = elements.selected();
        remembered = new Remembered(elements.base().room(), elements.layer().id(), elements.scope(),
                selected == null ? "" : selected.id());
    }

    private void readFinished(RoomId room, String revision) {
        var selection = remembered;
        remembered = null;
        if (selection != null && elements != null && selection.room().equals(room)) {
            elements.layer(selection.layer(), selection.scope());
            elements.select(selection.id());
            if (!selection.id().isEmpty() && elements.selected() == null) notice("selection_lost");
        }
        var next = afterRead;
        afterRead = null;
        if (next == null) return;
        if (!closed && next.room().equals(room) && (next.revision().isEmpty() || next.revision().equals(revision))
                && !dirty() && !uncertain) next.action().run();
        else notice("stale");
    }

    /** Navigation is released only by a confirmed save and its matching authoritative read. */
    void transition(boolean save, Runnable action) {
        if (closed || writing() || uncertain || loading()) return;
        if (save) {
            afterWrite = action;
            if (creation != null) register();
            else save(false);
            if (!writing) afterWrite = null;
        } else if (creation != null) {
            if (finishCreation(true)) action.run();
        } else if (elements != null) {
            var previous = elements.base();
            rememberSelection();
            if (!elements.discard()) { cancelNavigation(); notice("discard_failed"); return; }
            elements = null;
            afterRead = new AfterRead(previous.room(), "", action);
            load();
        } else if (draft != null) {
            discard(false);
            if (!dirty()) action.run();
        }
    }

    private void published(DeploymentResult result) {
        if (afterWrite != null) afterRead = new AfterRead(result.room(), result.revision(), afterWrite);
        afterWrite = null;
    }

    private void cancelNavigation() {
        remembered = null;
        afterWrite = null;
        afterRead = null;
    }
    public CreationDraft creation() { return creation; }
    public PointDraft draft() { return draft; }
    public String target() { return target; }
    public boolean finish() { return finish; }
    public boolean dirty() {
        return elements != null ? elements.dirty() || elements.conflict() || elements.uncertain()
                : draft != null && (draft.dirty() || draft.conflict());
    }
    RangeSelection selection() {
        return elements != null ? elements.selection() : draft == null ? null : draft.selection();
    }
    public boolean resizing() { return selection() != null; }
    public int corner() { return resizing() ? selection().next() : 0; }
    public DeploymentRange range() { return resizing() ? selection().data() : null; }

    boolean canResize() {
        if (elements != null) return editable() && elements.descriptor().resize()
                && DeploymentLink.allows(extension.room().gameType(), Access.RESIZE);
        return editable() && DeploymentSchema.find(snapshot.room().gameType()).filter(DeploymentSchema::resize).isPresent();
    }

    public boolean beginRange() {
        if (!canResize() || !(elements != null ? elements.beginRange() : draft.beginRange())) return false;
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
        if (elements != null) {
            boolean changed = elements.applyRange();
            notice(changed ? "" : "no_changes");
            return changed;
        }
        if (!draft.applyRange()) {
            notice(draft.error().isEmpty() ? "no_changes" : draft.error());
            return false;
        }
        updated(true, null);
        return true;
    }

    public void cancelRange() {
        if (!resizing() || writing) return;
        if (elements != null) { elements.cancelRange(); notice(""); }
        else if (draft.cancelRange()) notice("");
    }

    int excluded() {
        if (elements != null) {
            var r = resizing() ? selection().data() : elements.bounds();
            if (r == null || r.first() == null || r.second() == null) return 0;
            return elements.outside(r);
        }
        return draft == null ? 0 : resizing() ? selection().outsideCount()
                : draft.changes().range() == null ? 0 : draft.outsideCount();
    }

    String saveIssue() {
        if (resizing()) return "range_pending";
        if (!editable()) return blocked();
        if (elements != null) return elements.issue();
        return excluded() > 0 ? "outside_range" : "";
    }
    public float yaw() { return yaw; }
    boolean canBind() { return grant.source() == ToolSource.LEGACY_SPAWN && editable(); }
    void bind() { if (canBind()) MapToolsClient.bind(grant, draft.baseline(), team, kind); }
    void bindingResult(String code) { if (canBind()) notice(code); }
    public void yaw(float angle) { if (Float.isFinite(angle)) yaw = Mth.wrapDegrees(angle); }
    boolean beginPlacement() {
        if (elements != null) {
            boolean place = editable() && extension.room().equals(created) && elements.allowed(Action.ADD);
            created = null;
            return place;
        }
        boolean place = created != null && editable() && created.equals(snapshot.room())
                && supports(DeploymentSchema.Action.ADD);
        created = null;
        return place;
    }
    public String dimension() { return grant.dimension(); }
    public String notice() {
        if (opening) return "page_opening";
        if (writing) return creation == null ? "saving" : "registering";
        if (uncertain) return "unknown_result";
        if (creation == null) {
            if (!notice.isEmpty()) return notice;
            if (elements != null) {
                if (elements.conflict()) return "conflict";
                if (elements.memoryOnly()) return "memory_only";
                if (!DeploymentComponents.supports(elements.layer())) return "component_missing";
            }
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
        if (closed || writing()) return;
        if (creation != null) {
            if (creation.operation() != null) {
                checkCreation(creation);
                return;
            }
            creation.flush();
        }
        if (invalidate()) catalog.refresh();
    }

    public void select(RoomId room) {
        if (writing || catalog.loadingList() || catalog.visible().stream().noneMatch(row -> row.roomId().equals(room))) return;
        if (!stashElements()) return;
        legacyCreation = null;
        if (creation != null && !leave(false)) return;
        catalog.select(room);
        load();
    }

    public void mode(String id) {
        if (writing || catalog.loadingList() || !stashElements()) return;
        if (creation != null) {
            catalog.mode(id);
            return;
        }
        RoomId before = catalog.selected();
        catalog.mode(id);
        if (!Objects.equals(before, catalog.selected()) || snapshot == null && extension == null) load();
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
        } else cancelNavigation();
    }

    private void openLegacy() {
        var input = legacy;
        legacy = null;
        if (input.creator()) {
            var original = DeploymentSchema.find(input.mode()).filter(DeploymentSchema::create);
            if (input.mode().isBlank() || original.isPresent()) legacyCreation = input;
            if (original.isPresent() && newMap(original.get().mode())) return;
            notice(original.isEmpty() && !input.mode().isBlank() ? "legacy_target" : "legacy_partial");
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

    private boolean stashElements() {
        if (elements == null || elements.stashForNavigation()) return true;
        notice("memory_only");
        return false;
    }

    private boolean invalidate() {
        if (!stashElements()) return false;
        if (elements != null) {
            elements = null;
            uncertain = false;
            notice("");
        }
        cancelPending();
        checked = null;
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
        return true;
    }

    private void load() {
        load("", List.of());
    }

    private void load(String checkedRevision, List<DeploymentProblem> savedIssues) {
        if (!invalidate()) return;
        var target = catalog.selected();
        if (target == null) {
            if (remembered != null && !remembered.id().isEmpty()) notice("selection_lost");
            cancelNavigation();
            return;
        }
        if (DeploymentSchema.find(target.gameType()).isEmpty()) {
            if (com.cdp.codpattern.app.match.ModeModules.catalog().deploymentProvider(target.gameType()).isEmpty()) {
                error = "unsupported";
                cancelNavigation();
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
                        if (view == null) { cancelNavigation(); return; }
                        var descriptor = ModeModules.catalog().deploymentProvider(target.gameType()).orElseThrow().descriptor();
                        elements = new ElementDraft(descriptor,view,store);
                        if (!savedIssues.isEmpty() && view.revision().equals(checkedRevision) && !elements.dirty())
                            checked = new Checked(elements, savedIssues);
                        if (elements.uncertain()) {
                            uncertain = true;
                            verifySave();
                        } else if (elements.conflict()) notice("conflict");
                        else if (elements.dirty()) notice("restored");
                        readFinished(target, view.revision());
                    });
            if (pending <= 0) { pending = 0; error = "unsupported"; cancelNavigation(); }
            return;
        }
        started = millis.getAsLong();
        pending = read.apply(grant, target);
        if (pending <= 0) {
            pending = 0;
            cancelNavigation();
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
            cancelNavigation();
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
        readFinished(room, data.revision());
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
        if (elements != null && !writing) elements.tick();
        if (catalog.tick()) cancelNavigation();
        if (pending != 0 && millis.getAsLong() - started >= 15_000L) {
            pending = 0;
            cancelNavigation();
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
        if (creation != null && !leave(false)) return false;
        if (!invalidate()) return false;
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
                                com.cdp.codpattern.network.map.DeploymentCommands.digest(draft.data()))) {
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
        if (!leave(true) || !invalidate()) { cancelNavigation(); return; }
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
        else if (elements != null) { elements.flush(); notice(elements.memoryOnly() ? "memory_only" : "stashed"); }
        else if (draft != null) notice(draft.flush() ? "stashed" : "memory_only");
    }

    private boolean leave(boolean discard) {
        boolean ok = discard ? creation.discard() : creation.flush();
        if (ok) {
            creation = null;
            uncertain = false;
        }
        notice(ok ? "" : discard ? "discard_failed" : "memory_only");
        return ok;
    }

    boolean finishCreation(boolean discard) {
        if (closed || writing() || creation == null || discard && uncertain) return false;
        if (!discard && !creation.flush()) {
            notice("memory_only");
            return false;
        }
        return leave(discard);
    }

    public void stopCreation(boolean discard) {
        if (!finishCreation(discard)) return;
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
        var draft = creation;
        var data = draft.data();
        var target = RoomId.of(data.mode(), data.name());
        boolean extended = DeploymentSchema.find(data.mode()).isEmpty();
        if (extended) {
            if (!draft.submitted(java.util.UUID.randomUUID(),
                    com.cdp.codpattern.network.map.DeploymentCommands.digest(data))) {
                notice("memory_only");
                return;
            }
        } else draft.flush();
        writing = true;
        Consumer<DeploymentResult> done = result -> {
            if (closed || !writing || creation != draft) return;
            writing = false;
            if (!result.success() || !target.equals(result.room()) || result.revision().isBlank()) {
                String failure = result.success() ? "unknown_result" : result.error();
                uncertain = "unknown_result".equals(failure) || extended && "recovery_required".equals(failure);
                cancelNavigation();
                if (extended && !uncertain) draft.submitted(null, null);
                notice(failure);
                return;
            }
            published(result);
            followCreated(result.room());
        };
        boolean sent = extended ? MapToolsClient.create(grant, draft.operation(), data, done)
                : registration.submit(grant, data, done);
        if (!sent) {
            writing = false;
            uncertain = extended;
            notice(extended ? "unknown_result" : "expired");
        }
    }

    boolean memoryOnly() {
        return (creation != null && creation.memoryOnly()) || (draft != null && draft.memoryOnly())
                || (elements != null && elements.memoryOnly());
    }

    public void close() {
        cancelNavigation();
        if (!closed && creation != null) creation.flush();
        if (!closed && draft != null) draft.flush();
        if (!closed && elements != null) elements.flush();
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
        if (elements != null) return !closed && !finish && !writing && !uncertain && !elements.uncertain()
                && !elements.conflict() && !resizing() && extension.blocked().isEmpty()
                && DeploymentComponents.supports(elements.layer())
                && DeploymentLink.allows(extension.room().gameType(),Access.SAVE);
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
        if (elements != null) {
            if (elements.conflict()) return "conflict";
            if (!extension.blocked().isEmpty()) return extension.blocked();
            if (!DeploymentComponents.supports(elements.layer())) return "component_missing";
        }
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

    public String moveElement(String id, String anchor, Hit hit) {
        if (elements == null || !editable()) return blocked();
        return pickElement(id,anchor,hit);
    }

    private String pickElement(String id, String anchor, Hit hit) {
        var current = elements;
        var layer = current.layer();
        var pick = layer.anchors().get(anchor);
        if (pick == null) return "invalid_target";
        if (waitingForFeet) return "rate_limited";
        if (pick == Pick.FEET) {
            long version = current.version();
            long sequence = ++placementSequence;
            waitingForFeet = true;
            if (!DeploymentLink.feet(grant,current.base().room(),layer.id(),anchor,(feet,failure) -> {
                if (closed || current != elements || sequence != placementSequence) return;
                waitingForFeet = false;
                if (!editable() || version != current.version()) return;
                notice(feet == null ? failure : placeAt(current,id,anchor,pick,null,feet));
            })) {
                waitingForFeet = false;
                return "expired";
            }
            return "";
        }
        if (hit == null || !hit.valid()) return hit == null ? "miss" : hit.error();
        return placeAt(current,id,anchor,pick,hit,null);
    }

    private String placeAt(ElementDraft current, String id, String anchor, Pick pick, Hit hit, DeploymentCommands.Feet feet) {
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().toString().equals(grant.dimension())) return "wrong_dimension";
        var pos = DeploymentPicking.target(pick,hit,feet == null ? null : feet.position());
        var layer = current.layer();
        if (level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4) == null) return "unloaded";
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) return "border";
        if (!level.getFluidState(pos).isEmpty()) return "fluid";
        if (pick == Pick.ADJACENT || pick == Pick.ABOVE) {
            var state = level.getBlockState(pos);
            if (!state.canBeReplaced() || state.hasBlockEntity()) return "changed";
        }
        if (pick == Pick.STANDING) {
            String reason = DeploymentPicking.spawnError(level,hit,null);
            if (!reason.isEmpty()) return reason;
        }
        try {
            var policy = ModeModules.catalog().deploymentProvider(extension.room().gameType()).orElseThrow().picking();
            var reason = policy.check(level,layer,anchor,pos,hit);
            if (!reason.isEmpty()) return reason;
        } catch (RuntimeException | LinkageError invalid) { return "component_failed"; }
        if (id == null && layer.cardinality() == Cardinality.SINGLE
                && !current.visible().isEmpty() && current.pending().isEmpty()) {
            var prior = replacement;
            long now = millis.getAsLong();
            if (prior == null || prior.version() != current.version() || !pos.equals(prior.pos())
                    || !layer.id().equals(prior.layer()) || prior.until() < now) {
                replacement = new Replacement(current.version(),layer.id(),pos,now + 5000);
                return "replace_again";
            }
        }
        replacement = null;
        String code = id == null ? current.place(hit,feet,yaw) : current.move(id,anchor,hit,feet);
        if (code.isEmpty()) {
            checked = null;
            notice("");
        }
        return code;
    }

    public String place(Hit hit) {
        if (!editable()) return blocked();
        if (elements != null) return pickElement(null,elements.anchor(),hit);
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
        if (elements != null) {
            String result = elements.delete();
            notice(result);
            return result;
        }
        if (point == null || !layer.contains(point)) return "invalid_target";
        return updated(draft.delete(point), null);
    }

    public String rotate(float angle) {
        if (!editable()) return blocked();
        if (elements != null && elements.selected() != null)
            return elements.rotate(Mth.wrapDegrees(angle),elements.selected().pitch());
        if (selected == null || !Float.isFinite(angle)) return "invalid_target";
        var point = draft.yaw(selected, Mth.wrapDegrees(angle));
        return updated(point != null, point);
    }

    public void clear() {
        if (!editable()) return;
        if (elements != null) notice(elements.clear());
        else if (!layer.isEmpty()) updated(draft.clear(team, kind), null);
    }
    public void merge() { if (editable() && draft != null) updated(draft.merge(), null); }
    public void undo() {
        if (!editable()) return;
        if (elements != null) { elements.undo(); notice(""); }
        else if (draft.canUndo()) updated(draft.undo(), null);
    }
    public void redo() {
        if (!editable()) return;
        if (elements != null) { elements.redo(); notice(""); }
        else if (draft.canRedo()) updated(draft.redo(), null);
    }
    public void jump(int step) { if (editable() && draft != null && step != draft.step()) updated(draft.jump(step), null); }
    public void reapply() {
        if (draft != null && !writing && draft.canReapply() && snapshot.blocked().isEmpty())
            updated(draft.reapply(), null);
    }

    void keepAndExit() {
        if (elements != null && !writing) {
            elements.flush();
            if (elements.memoryOnly()) { notice("memory_only"); return; }
            finish = true;
            return;
        }
        if (draft == null || writing) return;
        if (draft.flush()) finish = true;
        else notice("memory_only");
    }

    public void discard(boolean exit) {
        if (elements != null && !writing) {
            if (!elements.discard()) { notice("discard_failed"); return; }
            elements = null;
            uncertain = false;
            finish = exit;
            if (!finish) load();
            return;
        }
        if (draft == null || writing) return;
        boolean ok = draft.discard();
        if (ok) {
            uncertain = false;
            updated(true, null);
            finish = exit;
        } else notice("discard_failed");
    }

    public void save() { save(false); }
    public void save(boolean exit) {
        if (elements != null) saveElements(exit);
        else save(exit, MapToolsClient::save);
    }
    private void saveElements(boolean exit) {
        if (writing || closed || waitingForFeet) return;
        if (elements.uncertain()) { verifySave(); return; }
        var invalid = saveIssue();
        if (!invalid.isEmpty()) { notice(invalid); return; }
        if (!elements.dirty()) { notice("no_changes"); return; }
        var current = elements;
        var op = UUID.randomUUID();
        String digest;
        DeploymentDelta delta;
        try {
            delta = current.delta();
            for (var e : delta.edits())
                if (!DeploymentComponents.supports(current.descriptor().layer(e.key().layer()))) {
                    notice("component_missing"); return;
                }
            digest = DeploymentCommands.digest(delta);
        } catch (IndexOutOfBoundsException e) {
            notice("too_large");
            return;
        } catch (IllegalArgumentException | IllegalStateException invalidDraft) {
            notice("invalid_target");
            return;
        }
        if (!current.submitting(op,digest)) { notice("memory_only"); return; }
        writing = true;
        checked = null;
        notice("");
        if (!MapToolsClient.save(grant,op,delta,r -> complete(current,op,r,exit,false))) {
            writing = false;
            uncertain = true;
            current.failed(true);
            notice("unknown_result");
        }
    }

    public void verifySave() {
        var current = elements;
        if (closed || writing || current == null || current.operation() == null) return;
        var operation = current.operation();
        writing = true;
        uncertain = true;
        if (!DeploymentLink.status(grant,current.base().room(),operation,current.digest(),false,
                result -> complete(current,operation,result,false,true))) {
            writing = false;
            notice("unknown_result");
        }
    }

    private void complete(ElementDraft current, UUID operation, DeploymentResult result, boolean exit, boolean checking) {
        if (closed || !writing || current != elements || !operation.equals(current.operation())) return;
        boolean success = result.success() && current.base().room().equals(result.room()) && !result.revision().isBlank();
        if (!success) {
            writing = false;
            var code = result.success() ? "unknown_result" : result.error();
            uncertain = checking && !"save_failed".equals(code) || "unknown_result".equals(code)
                    || "queued".equals(code) || "recovery_required".equals(code);
            if ("feet_again".equals(code)) current.expireFeet();
            current.failed(uncertain);
            cancelNavigation();
            if (("stale".equals(code) || "source_conflict".equals(code)) && !uncertain) load();
            notice(code);
            target = result.target();
            if (current == elements && !uncertain) {
                var request = new Checked(current, List.of());
                checked = request;
                DeploymentLink.problems(grant,operation,issues -> {
                    if (closed || writing || current != elements || checked != request || !request.matches(current)) return;
                    // Only an explicit click on a problem may change selection or interrupt text entry.
                    checked = new Checked(current, issues);
                });
            }
            return;
        }
        // confirmed() clears the draft, including layer, scope and selection.
        rememberSelection();
        boolean cleared = current.confirmed();
        uncertain = false;
        if (!cleared) {
            writing = false;
            current.failed(true);
            cancelNavigation();
            uncertain = true;
            notice("discard_failed");
            return;
        }
        if (exit) { writing = false; finish = true; return; }
        // Query issues before selecting the new revision. Selecting invalidates the old problem list.
        Consumer<List<DeploymentProblem>> show = list -> {
            if (closed || elements != current) return;
            writing = false;
            published(result);
            elements = null;
            load(result.revision(), list);
            notice(result.target().equals("no_changes") ? "no_changes" : list.isEmpty() ? "saved" : "saved_not_ready");
        };
        if (checking || !DeploymentLink.problems(grant,operation,show)) show.accept(List.of());
    }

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
                cancelNavigation();
                if ("stale".equals(failure) || "source_conflict".equals(failure)) load();
                notice(failure);
                target = result.target();
                return;
            }
            boolean discarded = current.discard();
            if (discarded) published(result);
            else cancelNavigation();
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
