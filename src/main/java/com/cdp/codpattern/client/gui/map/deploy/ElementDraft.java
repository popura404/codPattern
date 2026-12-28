package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentBatch;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentRange;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentAccess.Feet;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDelta.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.network.map.DeploymentDeltaWire;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import static com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action.*;

/** Immutable elements, one cross-layer timeline and an independent unfinished placement or range. */
final class ElementDraft {
    private record Frame(List<Element> values, DeploymentRange bounds, int count, String layer, String scope, String id) {}
    private final DeploymentDescriptor d;
    private final DeploymentView view;
    private final DraftStore store;
    private final DraftStore.Slot slot;
    private final DeploymentRange original;
    private final ArrayList<Frame> timeline = new ArrayList<>();
    private final ArrayList<Edit> edits = new ArrayList<>();
    private final Map<String,BlockPos> positions = new LinkedHashMap<>();
    private final Map<String,Hit> hits = new LinkedHashMap<>();
    private final Map<String,UUID> proofs = new LinkedHashMap<>();
    private RangeSelection range;
    private Layer layer;
    private String scope, selected = "";
    private long version, due = Long.MAX_VALUE, checked = -1;
    private int step;
    private String issue = "", digest = "", conflict = "";
    private UUID operation;
    private boolean uncertain, submitting;
    private CompletableFuture<Void> saving;
    private List<Element> visible;

    ElementDraft(DeploymentDescriptor descriptor, DeploymentView view, DraftStore store) {
        this.d = descriptor;
        this.view = view;
        this.store = store;
        slot = store.elements(view);
        if (!descriptor.mode().equals(view.room().gameType()) || !view.fingerprint().equals(d.fingerprint()))
            throw new IllegalArgumentException("Deployment descriptor changed");
        original = new DeploymentRange(view.first(), view.second(), null, null);
        reset();
        restore();
    }

    private void reset() {
        edits.clear();
        timeline.clear();
        step = 0;
        layer = d.layers().stream().filter(l -> !l.keys().isEmpty() && !l.actions().isEmpty() && supports(l))
                .findFirst().orElseGet(() -> d.layers().stream().filter(l -> !l.keys().isEmpty()).findFirst()
                        .orElse(d.layers().get(0)));
        scope = layer.keys().isEmpty() ? "" : layer.keys().get(0);
        selected = "";
        timeline.add(new Frame(view.elements(), original, 0, layer.id(), scope, selected));
        resetPending();
        range = null;
        operation = null;
        digest = conflict = "";
        uncertain = submitting = false;
        visible = null;
        version++;
        due = Long.MAX_VALUE;
    }

    private static boolean supports(Layer layer) {
        return layer.component().isEmpty() || DeploymentComponents.supports(layer);
    }

    private Frame frame() { return timeline.get(step); }
    DeploymentView base() { return view; }
    DeploymentDescriptor descriptor() { return d; }
    Layer layer() { return layer; }
    String scope() { return scope; }
    List<Element> elements() { return frame().values; }
    DeploymentRange bounds() { return frame().bounds; }
    RangeSelection selection() { return range; }
    long version() { return version; }
    UUID operation() { return operation; }
    String digest() { return digest; }
    boolean uncertain() { return uncertain; }
    boolean conflict() { return !conflict.isEmpty(); }
    boolean dirty() {
        return operation != null || conflict() || frame().count != 0 || !bounds().equals(original)
                || !positions.isEmpty() || range != null && range.dirty();
    }
    private boolean editable() { return view.blocked().isEmpty() && !conflict() && !submitting && !uncertain; }
    boolean allowed(Action action) {
        return editable() && range == null && !scope.isEmpty() && layer.actions().contains(action) && supports(layer);
    }

    List<Element> visible() {
        if (visible == null) visible = elements().stream().filter(e -> e.layer().equals(layer.id())
                && e.scope().equals(scope)).toList();
        return visible;
    }

    private Element find(String id) {
        if (id == null || id.isEmpty()) return null;
        for (var e : elements()) if (e.id().equals(id)) return e;
        return null;
    }

    Element selected() { return find(selected); }

    void select(String id) {
        var e = find(id);
        if (e != null) layer(e.layer(), e.scope());
        String next = e == null ? "" : e.id();
        if (!selected.equals(next)) {
            selected = next;
            version++;
        }
    }

    void layer(String id, String key) {
        if (layer.id().equals(id) && scope.equals(key)) return;
        var next = d.layer(id);
        if (!next.keys().contains(key)) return;
        if (!positions.isEmpty()) cancel();
        layer = next;
        scope = key;
        selected = "";
        visible = null;
        version++;
    }

    private void changed() {
        version++;
        visible = null;
        due = store.now() + 750;
    }

    private void resetPending() {
        hits.clear();
        positions.clear();
        proofs.clear();
    }

    String anchor() {
        for (var name : layer.anchors().keySet()) if (!positions.containsKey(name)) return name;
        return "";
    }

    Map<String,BlockPos> pending() { return Collections.unmodifiableMap(positions); }

    boolean cancel() {
        if (range != null) { cancelRange(); return true; }
        if (positions.isEmpty()) return false;
        resetPending();
        changed();
        return true;
    }

    private String target(String name, Hit hit, Feet feet, Map<String, BlockPos> coords,
                          Map<String, Hit> rays, Map<String, UUID> tokens) {
        var pick = layer.anchors().get(name);
        if (pick == null) return "invalid_target";
        if (pick == Pick.FEET) {
            if (feet == null || feet.proof() == null || feet.position() == null) return "miss";
            coords.put(name, feet.position().immutable());
            tokens.put(name, feet.proof());
        } else {
            if (hit == null || !hit.valid()) return hit == null ? "miss" : hit.error();
            if (pick == Pick.STANDING && hit.face() != Direction.UP) return "top_face";
            try { DraftStore.Surface.from(hit).hit(); }
            catch (RuntimeException bad) { return "invalid_target"; }
            coords.put(name, DeploymentPicking.target(pick, hit, null));
            rays.put(name, hit);
        }
        return "";
    }

    private static String newId() { return UUID.randomUUID().toString(); }

    String place(Hit hit, Feet feet, float yaw) {
        var single = layer.cardinality() == Cardinality.SINGLE && !visible().isEmpty() ? visible().get(0) : null;
        if (!allowed(single == null ? ADD : MOVE)) return "readonly";
        if (!Float.isFinite(yaw)) return "invalid_yaw";
        if (single == null && (visible().size() >= layer.max() || elements().size() >= 8192)) return "too_large";
        String reason = target(anchor(), hit, feet, positions, hits, proofs);
        if (!reason.isEmpty()) return reason;
        if (!anchor().isEmpty()) { changed(); return ""; }
        if (single != null) {
            boolean renewed = false;
            for (var key : positions.keySet()) if (positions.get(key).equals(single.anchors().get(key))) {
                hits.remove(key);
                if (proofs.containsKey(key) && needsProof(single.id(),key)) renewed = true;
                else proofs.remove(key);
            }
            if (!renewed && single.anchors().equals(positions)) { resetPending(); changed(); select(single.id()); return ""; }
        }
        var fields = new LinkedHashMap<String,List<String>>();
        for (var field : layer.fields()) if (!field.initial().isEmpty()) fields.put(field.id(), List.of(field.initial()));
        var value = single == null ? new Element(newId(), layer.id(), scope, positions, yaw % 360, 0, fields)
                : copy(single, positions, single.yaw(), single.pitch(), single.fields());
        var edit = new Edit(single == null ? ADD : MOVE, Key.of(layer, value), value, "", -1, hits, proofs);
        resetPending();
        return record(edit);
    }

    private static Element copy(Element e, Map<String,BlockPos> anchors, float yaw, float pitch,
                                Map<String,List<String>> fields) {
        return new Element(e.id(), e.layer(), e.scope(), anchors, yaw, pitch, fields);
    }

    String move(String id, String name, Hit hit, Feet feet) {
        var e = find(id);
        if (e == null || !visible().contains(e)) return "invalid_target";
        if (!allowed(MOVE)) return "readonly";
        var a = new LinkedHashMap<>(e.anchors());
        var rays = new LinkedHashMap<String,Hit>();
        var tokens = new LinkedHashMap<String,UUID>();
        String reason = target(name, hit, feet, a, rays, tokens);
        if (!reason.isEmpty()) return reason;
        if (e.anchors().equals(a) && (tokens.isEmpty() || !needsProof(id,name))) return "";
        return record(new Edit(MOVE, Key.of(layer,e), copy(e,a,e.yaw(),e.pitch(),e.fields()), "", -1, rays,tokens));
    }

    private boolean needsProof(String id, String name) {
        return effective().stream().anyMatch(edit -> id.equals(edit.key().id()) && EXPIRED.equals(edit.feet().get(name)));
    }

    String rotate(float yaw, float pitch) {
        var e = selected();
        if (e == null) return "invalid_target";
        if (!allowed(ROTATE)) return "readonly";
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch) || Math.abs(pitch)>90) return "invalid_yaw";
        yaw %= 360;
        if (e.yaw() == yaw && e.pitch() == pitch) return "";
        return record(Edit.put(ROTATE, layer, copy(e,e.anchors(),yaw,pitch,e.fields()), Map.of()));
    }

    String edit(Map<String,List<String>> fields) {
        var e = selected();
        if (e == null) return "invalid_target";
        if (!allowed(EDIT)) return "readonly";
        if (fields.equals(e.fields())) return "";
        try {
            var changed = copy(e, e.anchors(), e.yaw(), e.pitch(), fields);
            String invalid = validateFields(changed);
            if (!invalid.isEmpty()) return invalid;
            return record(Edit.put(EDIT, layer, changed, Map.of()));
        } catch (IllegalArgumentException invalid) { return "invalid_target"; }
    }

    String delete() { return simple(DELETE); }
    String repair() { return simple(REPAIR); }

    private String simple(Action action) {
        var e = selected();
        if (e == null) return "invalid_target";
        if (!allowed(action)) return "readonly";
        return record(new Edit(action, Key.of(layer,e), null, "", -1, Map.of(),Map.of()));
    }

    String clear() {
        if (!allowed(CLEAR)) return "readonly";
        return record(new Edit(CLEAR, new Key(layer.section(),layer.id(),scope,""), null, "", visible().size(),
                Map.of(), Map.of()));
    }

    String merge(String donorId) {
        if (!allowed(MERGE)) return "readonly";
        var e = find(donorId);
        if (e == null || !e.layer().equals(layer.id()) || e.scope().equals(scope)) return "invalid_target";
        if (visible().size() >= layer.max() || elements().size() >= 8192) return "too_large";
        var next = new Element(newId(), layer.id(), scope, e.anchors(), e.yaw(), e.pitch(), e.fields());
        return record(new Edit(MERGE, Key.of(layer,next), next, e.id(), visible().size(), Map.of(), Map.of()));
    }

    String reorder(int offset) {
        var e = selected();
        if (!allowed(REORDER) || layer.cardinality() != Cardinality.ORDERED) return "readonly";
        int index = visible().indexOf(e);
        int next = index + offset;
        if (index < 0 || next < 0 || next >= visible().size()) return "invalid_target";
        if (offset == 0) return "";
        int before = next > index ? next+1 : next;
        String relative = before >= visible().size() ? "" : visible().get(before).id();
        return record(new Edit(REORDER, Key.of(layer,e), null, relative, -1, Map.of(), Map.of()));
    }

    private String record(Edit edit) {
        if (frame().count >= 32768) return "too_large";
        if (!positions.isEmpty()) return "incomplete";
        var values = new ArrayList<>(elements());
        var key = edit.key();
        var old = find(key.id());
        var group = visible();
        if (!key.layer().equals(layer.id()) || !key.section().equals(layer.section()) || !key.scope().equals(scope)
                || !layer.actions().contains(edit.action()) || edit.expected() >= 0 && group.size() != edit.expected())
            return "stale";
        if (old != null && !group.contains(old)) return "stale";
        String id = key.id();
        switch (edit.action()) {
            case ADD, MERGE -> {
                if (old != null || group.size() >= layer.max() || elements().size() >= 8192) return "too_large";
                int end = group.isEmpty() ? values.size() : values.indexOf(group.get(group.size()-1))+1;
                values.add(end, edit.value());
            }
            case CLEAR -> values.removeIf(e -> e.layer().equals(key.layer()) && e.scope().equals(key.scope()));
            default -> {
                if (old == null) return "stale";
                int index = values.indexOf(old);
                if (edit.action() == DELETE) {
                    values.remove(index);
                    id = "";
                } else if (edit.action() == REORDER) {
                    var before = find(edit.relative());
                    var order = new ArrayList<>(group);
                    order.remove(old);
                    int next = edit.relative().isEmpty() ? order.size() : order.indexOf(before);
                    if (next < 0) return "invalid_target";
                    order.add(next,old);
                    int i = 0;
                    for (int p=0; p<values.size(); p++) {
                        var e = values.get(p);
                        if (e.layer().equals(key.layer()) && e.scope().equals(key.scope())) values.set(p,order.get(i++));
                    }
                } else if (edit.action() != REPAIR) values.set(index, edit.value());
            }
        }
        append(List.copyOf(values), bounds(), edit, id);
        return "";
    }

    private void append(List<Element> values, DeploymentRange area, Edit edit, String id) {
        timeline.subList(step+1, timeline.size()).clear();
        edits.subList(frame().count, edits.size()).clear();
        if (edit != null) edits.add(edit);
        selected = id;
        timeline.add(new Frame(values, area, edits.size(), layer.id(), scope, selected));
        if (timeline.size() > 257) timeline.remove(0);
        step = timeline.size()-1;
        changed();
    }

    int step() { return step; }
    List<String> history() {
        var names = new ArrayList<String>();
        for (int i=1; i<timeline.size(); i++) {
            int n = timeline.get(i).count;
            names.add(n == timeline.get(i-1).count ? "range_resize" : edits.get(n-1).action().name().toLowerCase(Locale.ROOT));
        }
        return names;
    }
    private boolean historyEnabled() { return editable() && range == null && positions.isEmpty(); }
    boolean canUndo() { return historyEnabled() && step > 0; }
    boolean canRedo() { return historyEnabled() && step+1 < timeline.size(); }
    void undo() { if (canUndo()) jump(step-1); }
    void redo() { if (canRedo()) jump(step+1); }
    void jump(int target) {
        if (!historyEnabled() || target == step || target < 0 || target >= timeline.size()) return;
        step = target;
        layer = d.layer(frame().layer);
        scope = frame().scope;
        selected = frame().id;
        changed();
    }

    boolean beginRange() {
        if (!editable() || !positions.isEmpty() || !d.resize()) return false;
        if (range == null) openRange(null);
        return true;
    }
    private void openRange(RangeSelection.State saved) {
        range = new RangeSelection(original,bounds(),this::outside,saved, r -> { if (r == range) changed(); });
        version++;
    }
    private int outside(DeploymentRange area) {
        var a = area.first();
        var b = area.second();
        int count = 0;
        for (var e : elements()) for (var p : e.anchors().values()) {
            if (p.getX() < Math.min(a.getX(),b.getX()) || p.getX() > Math.max(a.getX(),b.getX())
                    || p.getY() < Math.min(a.getY(),b.getY()) || p.getY() > Math.max(a.getY(),b.getY())
                    || p.getZ() < Math.min(a.getZ(),b.getZ()) || p.getZ() > Math.max(a.getZ(),b.getZ())) {
                count++;
                break;
            }
        }
        return count;
    }
    void cancelRange() {
        if (range == null) return;
        range = null;
        changed();
    }
    boolean applyRange() {
        if (!editable() || !d.resize() || range == null || !range.validate().isEmpty()) return false;
        var next = range.data();
        cancelRange();
        if (next.first().equals(bounds().first()) && next.second().equals(bounds().second())) return true;
        if (next.first().equals(original.first()) && next.second().equals(original.second())) next = original;
        append(elements(), next, null, selected);
        return true;
    }

    static final UUID EXPIRED = new UUID(0,0);

    private record Group(String layer, String scope) {}
    private static final class Evidence {
        final Map<String,Hit> rays = new LinkedHashMap<>();
        final Map<String,UUID> feet = new LinkedHashMap<>();
        void inherit(Evidence other) {
            if (other != null) { rays.putAll(other.rays); feet.putAll(other.feet); }
        }
        void record(Edit edit) {
            rays.putAll(edit.hits());
            feet.putAll(edit.feet());
        }
    }

    private List<Edit> effective() {
        var active = edits.subList(0,frame().count);
        if (active.stream().noneMatch(e -> e.feet().containsValue(EXPIRED))) {
            if (active.stream().noneMatch(e -> e.action()==REPAIR)) return active;
            var ids = new HashSet<String>();
            for (var e : elements()) ids.add(e.id());
            return active.stream().filter(e -> e.action()!=REPAIR || ids.contains(e.key().id())).toList();
        }
        return renew(active);
    }

    /** Rebuild only layers containing stale feet proofs. Keep native donor chains to preserve opaque
     * fields. Draft-only donors have no native data and a surviving copy can be placed directly. */
    private List<Edit> renew(List<Edit> active) {
        var affected = new HashSet<String>();
        var live = new LinkedHashMap<String,Element>();
        var geometry = new HashMap<String,Map<String,BlockPos>>();
        var evidence = new HashMap<String,Evidence>();
        var born = new HashSet<String>();
        for (var e : elements()) live.put(e.id(),e);
        for (var edit : active) {
            var id = edit.key().id();
            if (edit.feet().containsValue(EXPIRED)) affected.add(edit.key().layer());
            if (edit.action()==ADD || edit.action()==MERGE && born.contains(edit.relative())) born.add(id);
            if (edit.action()==MERGE || edit.action()==ADD || edit.action()==MOVE) {
                var marks = evidence.computeIfAbsent(id,ignored -> new Evidence());
                if (edit.action()==MERGE) marks.inherit(evidence.get(edit.relative()));
                marks.record(edit);
            }
        }

        var pruned = new HashSet<>(born);
        pruned.removeAll(live.keySet());
        var groups = new HashMap<Group,List<String>>();
        var counts = new HashMap<Group,Integer>();
        for (var e : view.elements()) {
            if (!affected.contains(e.layer())) continue;
            geometry.put(e.id(),e.anchors());
            var group = new Group(e.layer(),e.scope());
            groups.computeIfAbsent(group,ignored -> new ArrayList<>()).add(e.id());
            counts.merge(group,1,Integer::sum);
        }
        var result = new ArrayList<Edit>();
        for (var edit : active) {
            var key = edit.key();
            var id = key.id();
            var action = edit.action();
            if (action==REPAIR && !live.containsKey(id)) continue;
            if (!affected.contains(key.layer())) { result.add(edit); continue; }
            var group = new Group(key.layer(),key.scope());
            var order = groups.computeIfAbsent(group,ignored -> new ArrayList<>());
            int count = counts.getOrDefault(group,0);
            if (action==CLEAR) {
                result.add(new Edit(CLEAR,key,null,"",count,Map.of(),Map.of()));
                order.clear();
                counts.put(group,0);
                continue;
            }
            if (action==ADD || action==MERGE) order.add(id);
            if (action==DELETE) order.remove(id);
            if (action==REORDER) {
                order.remove(id);
                int at = edit.relative().isEmpty() ? order.size() : order.indexOf(edit.relative());
                order.add(at,id);
                if (!pruned.contains(id)) {
                    int next = at+1;
                    while (next<order.size() && pruned.contains(order.get(next))) next++;
                    String before = next==order.size() ? "" : order.get(next);
                    result.add(new Edit(REORDER,key,null,before,-1,Map.of(),Map.of()));
                }
                continue;
            }
            if (pruned.contains(id) || action==MOVE) continue;
            var value = edit.value();
            if (action==ADD || action==MERGE) {
                counts.put(group,count+1);
                if (action==ADD || pruned.contains(edit.relative())) {
                    var anchors = live.get(id).anchors();
                    geometry.put(id,anchors);
                    var marks = evidence.get(id);
                    result.add(new Edit(ADD,key,copy(value,anchors,value.yaw(),value.pitch(),value.fields()),
                            "",-1,marks.rays,marks.feet));
                } else {
                    var donor = geometry.get(edit.relative());
                    geometry.put(id,donor);
                    result.add(new Edit(MERGE,key,copy(value,donor,value.yaw(),value.pitch(),value.fields()),
                            edit.relative(),count,Map.of(),Map.of()));
                }
            } else if (action==ROTATE || action==EDIT) {
                result.add(new Edit(action,key,copy(value,geometry.get(id),value.yaw(),value.pitch(),value.fields()),
                        "",-1,Map.of(),Map.of()));
            } else {
                if (action==DELETE) counts.put(group,count-1);
                result.add(edit);
            }
        }
        // A move after all copies needs evidence only for anchors that differ from the copied geometry.
        for (var e : live.values()) {
            if (!affected.contains(e.layer())) continue;
            var old = geometry.get(e.id());
            if (e.anchors().equals(old)) continue;
            var marks = evidence.get(e.id());
            for (var name : old.keySet()) if (old.get(name).equals(e.anchors().get(name))) {
                marks.rays.remove(name);
                marks.feet.remove(name);
            }
            result.add(new Edit(MOVE,Key.of(d.layer(e.layer()),e),e,"",-1,marks.rays,marks.feet));
        }
        return result;
    }

    DeploymentDelta delta() {
        return new DeploymentDelta(view.room(), view.revision(), view.fingerprint(),
                original.equals(bounds()) ? null : bounds(), effective());
    }

    String issue() {
        if (checked == version) return issue;
        checked = version;
        return issue = check();
    }
    private String check() {
        if (uncertain) return "unknown_result";
        if (conflict()) return "stale";
        if (!view.blocked().isEmpty()) return view.blocked();
        if (submitting) return "write_blocked";
        if (range != null) return "range_pending";
        if (!positions.isEmpty()) return "incomplete";
        if (!dirty()) return "no_changes";
        try {
            var batch = delta();
            for (var e : batch.edits()) {
                if (!supports(d.layer(e.key().layer()))) return "readonly";
                if (e.feet().containsValue(EXPIRED)) return "feet_again";
            }
            DeploymentBatch.apply(d, view, batch, (l, previous, edit) -> {});
            DeploymentDeltaWire.encode(batch);
            return "";
        } catch (DeploymentBatch.Rejected invalid) { return invalid.getMessage(); }
        catch (RuntimeException invalid) { return "too_large"; }
    }

    String differences() {
        if (conflict()) return conflict;
        return view.elements().size() + " → " + elements().size();
    }

    // Incomplete new objects are editable one field at a time. The complete batch still validates
    // mandatory values and all cross-element references before it can be submitted.
    private String validateFields(Element changed) {
        for (var entry : changed.fields().entrySet()) {
            var f = layer.fields().stream().filter(field -> field.id().equals(entry.getKey())).findFirst().orElse(null);
            if (f == null) return "invalid_target";
            var values = entry.getValue();
            if (values.isEmpty()) continue;
            if (f.kind() != Kind.TABLE && f.kind() != Kind.REFERENCES && values.size() != 1) return "invalid_target";
            String first = values.get(0);
            boolean valid = switch (f.kind()) {
                case BOOLEAN -> first.equals("true") || first.equals("false");
                case INTEGER -> {
                    long n = Long.parseLong(first);
                    yield n >= f.min() && n <= f.max();
                }
                case DECIMAL -> {
                    double n = new java.math.BigDecimal(first).doubleValue();
                    yield Double.isFinite(n) && n >= f.min() && n <= f.max();
                }
                case ENUM, RESOURCE -> f.options().contains(first);
                case TEXT -> first.codePoints().noneMatch(Character::isISOControl)
                        && (f.max() <= 0 || first.codePointCount(0,first.length()) <= f.max());
                case REFERENCE, REFERENCES -> values.size() <= f.collectionLimit() && new HashSet<>(values).size() == values.size()
                        && values.stream().allMatch(id -> find(id) != null && find(id).layer().equals(f.target()));
                case TABLE -> values.size() % f.options().size() == 0 && values.size()/f.options().size() <= f.collectionLimit();
            };
            if (!valid) return f.target().isEmpty() ? "invalid_target" : "reference";
        }
        return "";
    }

    boolean submitting(UUID op, String sum) {
        if (op == null || !issue().isEmpty() || !DeploymentAccess.digest(delta()).equals(sum)) return false;
        operation = op;
        digest = sum;
        submitting = true;
        changed();
        flush();
        if (!memoryOnly()) return true;
        failed(false);
        return false;
    }

    boolean memoryOnly() { return encodingFailed || slot.memoryOnly(); }

    boolean stashForNavigation() {
        flush();
        return !memoryOnly() || !dirty() && !canRedo();
    }

    void expireFeet() {
        edits.replaceAll(Snapshot::withoutTokens);
        proofs.replaceAll((name, proof) -> EXPIRED);
        changed();
    }

    boolean confirmed() {
        await();
        if (!slot.save(null)) return false;
        encodingFailed = false;
        reset();
        return true;
    }

    void failed(boolean unknown) {
        if (operation == null) return;
        uncertain = unknown;
        submitting = false;
        if (!unknown) { operation = null; digest = ""; }
        changed();
        flush();
    }

    boolean discard() { return !submitting && confirmed(); }

    private record Pending(String name, long pos, DraftStore.Surface ray) {}
    private record Mark(int count, RangeSelection.Shape bounds, String layer, String scope, String id) {}
    private record Saved(int format, String layer, String scope, String id, List<String> pages, String preview,
                         List<Mark> history, int step, List<Pending> pending, RangeSelection.State range,
                         UUID operation, String digest) {}

    private record Snapshot(DeploymentView preview, List<Edit> edits, List<Mark> history, int step,
                            String layer, String scope, String id, List<Pending> pending,
                            RangeSelection.State range, UUID operation, String digest) {
        private static Edit withoutTokens(Edit e) {
            if (e.feet().isEmpty()) return e;
            var expired = new LinkedHashMap<String,UUID>();
            e.feet().keySet().forEach(key -> expired.put(key,EXPIRED));
            return new Edit(e.action(),e.key(),e.value(),e.relative(),e.expected(),e.hits(),expired);
        }

        Snapshot forRecovery() {
            return new Snapshot(preview, edits.stream().map(Snapshot::withoutTokens).toList(), history,
                    step, layer, scope, id, List.copyOf(pending), range, operation, digest);
        }

        Saved metadata(List<String> pages, String image) {
            return new Saved(2,layer,scope,id,pages,image,history,step,pending,range,operation,digest);
        }

        Saved encode() {
            var pages = new ArrayList<String>();
            var encoder = Base64.getEncoder();
            // Local pages are independent of the 2 MiB atomic upload. Never post a subset to the server.
            int size = 0;
            for (int i=0; i<edits.size() || i==0; i+=48) {
                var slice = edits.subList(i,Math.min(edits.size(),i+48)).stream().map(Snapshot::withoutTokens).toList();
                var page = new DeploymentDelta(preview.room(),preview.revision(),preview.fingerprint(),null,slice);
                var encoded = encoder.encodeToString(DeploymentDeltaWire.encode(page));
                size += encoded.length();
                if (size > 16 << 20) throw new IllegalArgumentException("Draft memory limit");
                pages.add(encoded);
            }
            String image;
            try { image = encoder.encodeToString(com.cdp.codpattern.network.map.DeploymentPayload.encode(preview)); }
            catch (IndexOutOfBoundsException oversized) { image = ""; }
            return metadata(pages, image);
        }
    }

    private Snapshot snapshot() {
        var anchors = new ArrayList<Pending>();
        positions.forEach((key,p) -> anchors.add(new Pending(key,p.asLong(),DraftStore.Surface.from(hits.get(key)))));
        var marks = timeline.stream().map(f -> new Mark(f.count,RangeSelection.Shape.of(f.bounds),
                f.layer,f.scope,f.id)).toList();
        var preview = new DeploymentView(view.room(),view.revision(),view.fingerprint(),view.dimension(),
                bounds().first(),bounds().second(),"",elements());
        return new Snapshot(preview,List.copyOf(edits),marks,step,layer.id(),scope,selected,anchors,
                range == null ? null : range.state(),operation,digest);
    }

    private static String shortKey(String key) { return key.substring(0,Math.min(8,key.length())); }

    private void showConflict(Saved saved, DeploymentDelta delta, DeploymentView desired) {
        boolean schema = view.fingerprint().equals(delta.fingerprint());
        conflict = schema ? shortKey(delta.revision()) + " → " + shortKey(view.revision())
                : shortKey(delta.fingerprint()) + " → " + shortKey(view.fingerprint());
        if (desired == null) {
            if (saved.preview.isEmpty()) return;
            desired = com.cdp.codpattern.network.map.DeploymentPayload.decode(Base64.getDecoder().decode(saved.preview));
        }
        if (!desired.room().equals(view.room()) || !desired.dimension().equals(view.dimension())) throw new IllegalArgumentException();
        conflict += "   " + desired.elements().size() + " / " + view.elements().size();
        if (schema) {
            // Read-only comparison against the latest map. Never replay edits over this revision.
            for (var e : desired.elements()) d.layer(e.layer());
            var area = saved.history.get(saved.step).bounds.range();
            timeline.set(0,new Frame(desired.elements(),area,0,layer.id(),scope,""));
        }
    }

    private void restore() {
        final int limit = 24 << 20;
        var memory = slot.unencoded(Snapshot.class, limit);
        var saved = memory != null ? memory.metadata(List.of(), "") : slot.read(Saved.class,limit,v -> v.format==2 && !v.pages.isEmpty() && v.pages.size()<=683
                && v.pending.size()<=32 && v.history.size()<=257 && v.step>=0 && v.step<v.history.size());
        if (saved == null) return;
        try {
            var decoder = Base64.getDecoder();
            var first = memory == null ? DeploymentDeltaWire.decode(decoder.decode(saved.pages.get(0)))
                    : new DeploymentDelta(memory.preview.room(), memory.preview.revision(),
                            memory.preview.fingerprint(), null, memory.edits);
            if (memory != null && !view.dimension().equals(memory.preview.dimension())) throw new IllegalArgumentException();
            if (!view.room().equals(first.room()) || saved.operation != null && !saved.digest.matches("[a-f0-9]{64}"))
                throw new IllegalArgumentException();
            operation = saved.operation;
            digest = saved.digest;
            uncertain = operation != null;
            if (!view.revision().equals(first.revision()) || !view.fingerprint().equals(first.fingerprint())) {
                showConflict(saved, first, memory == null ? null : memory.preview);
                return;
            }
            var all = new ArrayList<Edit>();
            if (memory != null) all.addAll(first.edits());
            for (var page : saved.pages) {
                var batch = DeploymentDeltaWire.decode(decoder.decode(page));
                if (!first.room().equals(batch.room()) || !first.revision().equals(batch.revision())
                        || !first.fingerprint().equals(batch.fingerprint()) || batch.edits().size()>48)
                    throw new IllegalArgumentException("Draft page mismatch");
                batch.edits().forEach(e -> all.add(Snapshot.withoutTokens(e)));
            }
            int consumed = 0;
            for (int i=0;i<saved.history.size();i++) {
                var m = saved.history.get(i);
                if (m.count<consumed || m.count>all.size() || i>0 && m.count-consumed>1)
                    throw new IllegalArgumentException("Draft history mismatch");
                var bounds = m.bounds.range();
                if (!bounds.equals(original) && (!d.resize() || !RangeSelection.validate(original,bounds).isEmpty()))
                    throw new IllegalArgumentException("Invalid draft range");
                if (i>0 && m.count==consumed) append(elements(),bounds,null,m.id);
                while (consumed<m.count) {
                    var edit = all.get(consumed++);
                    layer(edit.key().layer(),edit.key().scope());
                    if (!record(edit).isEmpty()) throw new IllegalArgumentException("Invalid draft operation");
                }
                var values = elements();
                if (i==0) { timeline.clear(); step=0; }
                else timeline.remove(step);
                timeline.add(new Frame(values,bounds,m.count,m.layer,m.scope,m.id));
            }
            if (consumed != all.size()) throw new IllegalArgumentException();
            step = saved.step;
            visible = null;
            layer(saved.layer,saved.scope);
            select(saved.id);
            for (var part : saved.pending) {
                if (!anchor().equals(part.name)) throw new IllegalArgumentException();
                var p = BlockPos.of(part.pos);
                var pick = layer.anchors().get(part.name);
                if (pick == Pick.FEET) proofs.put(part.name,EXPIRED);
                else {
                    var hit = part.ray.hit();
                    if (!p.equals(DeploymentPicking.target(pick,hit,null))) throw new IllegalArgumentException();
                    hits.put(part.name,hit);
                }
                positions.put(part.name,p);
            }
            if (saved.range != null) {
                saved.range.preview();
                openRange(saved.range);
            }
            due = Long.MAX_VALUE;
        } catch (RuntimeException malformed) { reset(); slot.reject(); }
    }

    private volatile boolean encodingFailed;
    private void save(Snapshot snapshot) {
        try {
            slot.save(snapshot == null ? null : snapshot.encode());
            encodingFailed = false;
        } catch (RuntimeException malformed) {
            // Forced closure may bypass the normal navigation guard. Store immutable data only,
            // never the editor, world, session, or reusable feet proofs. Keep the disk file intact.
            if (snapshot != null) slot.retainUnencoded(snapshot.forRecovery());
            encodingFailed = true;
        }
    }
    private void await() {
        if (saving != null) { saving.join(); saving = null; }
    }
    void tick() {
        if (due > store.now() || conflict() || saving != null && !saving.isDone()) return;
        await();
        var snapshot = dirty() || canRedo() ? snapshot() : null;
        due = Long.MAX_VALUE;
        saving = CompletableFuture.runAsync(() -> save(snapshot));
    }
    void flush() {
        await();
        if (conflict() || due == Long.MAX_VALUE && !memoryOnly()) return;
        due = Long.MAX_VALUE;
        save(dirty() || canRedo() ? snapshot() : null);
    }
}
