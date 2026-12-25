package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Entry;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Layer;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

import static com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.MAX_POINTS;

/** One room and one authoritative revision. History shares unchanged layers between edits. */
public final class PointDraft {
    public record Delta(String team, SpawnPointKind kind, int before, int after, int changed,
                        boolean conflict, int current) {}
    record Key(String team, SpawnPointKind kind) {
        static Key of(Point point) { return new Key(point.team(), point.kind()); }
    }
    private record Edit(String action, Map<Key, List<Entry>> layers) {}
    private static final int HISTORY_LIMIT = 256;
    private final DeploymentSnapshot baseline;
    private final DraftStore.Slot slot;
    private final LongSupplier millis;
    private final Map<Key, List<Entry>> original;
    private final List<Edit> edits = new ArrayList<>();
    private final PointDraftFile file;
    private Map<Key, List<Entry>> current;
    private PointDraftFile.Recovery conflict;
    private DeploymentSnapshot snapshot;
    private DeploymentChangeSet changes;
    private List<Delta> summary = List.of();
    private List<String> history = List.of();
    private PointMerge preview;
    private boolean restored;
    private int step, count;
    private int nextSource = -1;
    private long version;
    private long due = Long.MAX_VALUE;
    private CompletableFuture<Void> saving;
    private String error = "";

    PointDraft(DeploymentSnapshot baseline, DraftStore.Slot slot, LongSupplier millis) {
        this.baseline = baseline;
        this.slot = slot;
        this.millis = millis;
        var layers = new LinkedHashMap<Key, List<Entry>>();
        var schema = DeploymentSchema.find(baseline.room().gameType()).orElseThrow();
        for (var team : baseline.teams()) {
            for (var layer : schema.layers()) layers.put(new Key(team, layer.kind()), new ArrayList<>());
        }
        for (var point : baseline.points()) layers.get(Key.of(point)).add(new Entry(point, null));
        layers.replaceAll((key, list) -> List.copyOf(list));
        original = Collections.unmodifiableMap(layers);
        file = new PointDraftFile(baseline, original);
        activate(original);
        var saved = file.load(slot);
        if (saved != null) {
            restored = true;
            nextSource = saved.nextSource();
            if (saved.stale()) {
                conflict = saved;
                summary = saved.summary();
                count = summary.stream().mapToInt(Delta::changed).sum();
            } else record("point_restore", saved.candidate());
        }
        due = Long.MAX_VALUE;
    }

    public DeploymentSnapshot baseline() { return baseline; }
    public DeploymentSnapshot snapshot() { return snapshot; }
    public DeploymentChangeSet changes() { return changes; }
    public long version() { return version; }
    public int count() { return count; }
    public boolean dirty() { return count != 0 || conflict(); }
    public boolean restored() { return restored; }
    public boolean memoryOnly() { return slot.memoryOnly(); }
    public boolean conflict() { return conflict != null; }
    public boolean canReapply() { return conflict() && conflict.candidate() != null && baseline.blocked().isEmpty(); }
    public String error() { return error; }
    public List<Delta> summary() { return summary; }
    public List<String> history() { return history; }
    public int step() { return step; }
    public boolean canUndo() { return !conflict() && step > 0; }
    public boolean canRedo() { return !conflict() && step < edits.size(); }

    private boolean editable() {
        error = conflict() ? "stale" : baseline.blocked();
        return error.isEmpty();
    }

    private boolean target(Hit hit) {
        if (hit == null || !hit.valid()) error = hit == null ? "invalid_target" : hit.error();
        else if (hit.face() != Direction.UP) error = "top_face";
        else if (hit.origin() == null || hit.direction() == null || !Double.isFinite(hit.origin().lengthSqr())
                || !Double.isFinite(hit.direction().lengthSqr()) || Math.abs(hit.direction().lengthSqr() - 1) > 1e-5)
            error = "invalid_target";
        else {
            var p = hit.block().above();
            var a = baseline.first();
            var b = baseline.second();
            if (outside(p.getX(), a.getX(), b.getX())) error = "outside_x";
            else if (outside(p.getY(), a.getY(), b.getY())) error = "outside_y";
            else if (outside(p.getZ(), a.getZ(), b.getZ())) error = "outside_z";
        }
        return error.isEmpty();
    }

    private static boolean outside(int n, int a, int b) { return n < Math.min(a, b) || n >= Math.max(a, b); }

    public Point add(String team, SpawnPointKind kind, Hit hit, float yaw) {
        if (!editable() || !target(hit)) return null;
        var key = new Key(team, kind);
        if (!current.containsKey(key)) return fail("unsupported");
        if (snapshot.points().size() >= MAX_POINTS) return fail("too_many_points");
        if (!Float.isFinite(yaw)) return fail("invalid_target");
        var point = new Point(nextSource, team, kind, baseline.dimension(), hit.block().above(), yaw, 0);
        if (duplicate(point, -1)) return fail("duplicate_point");
        nextSource--;
        var layer = new ArrayList<>(current.get(key));
        layer.add(new Entry(point, hit));
        update("point_add", key, layer);
        return point;
    }

    public Point move(Point point, Hit hit) {
        if (!editable() || !target(hit)) return null;
        return replace(point, hit.block().above(), hit, null);
    }

    public Point yaw(Point point, float yaw) {
        if (!editable()) return null;
        if (!Float.isFinite(yaw)) return fail("invalid_target");
        return replace(point, null, null, yaw);
    }

    private Point replace(Point point, BlockPos feet, Hit hit, Float yaw) {
        int index = index(point);
        if (index < 0) return fail("invalid_target");
        if (!baseline.dimension().equals(point.dimension())) return fail("wrong_dimension");
        var key = Key.of(point);
        var existing = current.get(key);
        boolean moving = feet != null;
        // Moving a copied candidate independently creates a new placement. Only original sources own legacy pitch.
        float pitch = moving && point.source() < 0 && !feet.equals(point.pos()) ? 0 : point.pitch();
        var value = new Point(point.source(), point.team(), point.kind(), point.dimension(),
                moving ? feet : point.pos(), moving ? point.yaw() : yaw, pitch);
        if (point.equals(value)) return point;
        if (duplicate(value, index)) return fail("duplicate_point");
        if (!moving) hit = existing.get(index).hit();
        if (value.source() >= 0) {
            var base = original.get(key).get(value.source()).point();
            if (base.pos().equals(value.pos()) && base.dimension().equals(value.dimension())) hit = null;
        }
        var layer = new ArrayList<>(existing);
        layer.set(index, new Entry(value, hit));
        update(moving ? "point_move" : "point_yaw", key, layer);
        return value;
    }

    private Point fail(String code) {
        error = code;
        return null;
    }

    private int index(Point point) {
        if (point == null) return -1;
        var entries = current.get(Key.of(point));
        if (entries != null) {
            for (int i = 0; i < entries.size(); i++) if (entries.get(i).point().equals(point)) return i;
        }
        return -1;
    }

    private boolean duplicate(Point value, int skip) {
        var layer = current.get(Key.of(value));
        for (int i = 0; i < layer.size(); i++) {
            if (i == skip) continue;
            var p = layer.get(i).point();
            if (p.pos().equals(value.pos()) && p.dimension().equals(value.dimension())
                    && Float.compare(p.yaw(), value.yaw()) == 0) {
                var base = original.get(Key.of(value));
                if (p.source() < 0 || value.source() < 0 || !p.equals(base.get(p.source()).point())
                        || !value.equals(base.get(value.source()).point())) return true;
            }
        }
        return false;
    }

    public boolean delete(Point point) {
        if (!editable()) return false;
        int index = index(point);
        if (index < 0) {
            error = "invalid_target";
            return false;
        }
        var key = Key.of(point);
        var layer = new ArrayList<>(current.get(key));
        layer.remove(index);
        return update("point_delete", key, layer);
    }

    public boolean clear(String team, SpawnPointKind kind) {
        if (!editable()) return false;
        var key = new Key(team, kind);
        if (!current.containsKey(key)) error = "unsupported";
        return error.isEmpty() && !current.get(key).isEmpty() && update("point_clear", key, List.of());
    }

    public List<Delta> mergeSummary() {
        if (preview == null) preview = PointMerge.plan(current, baseline.teams(), nextSource);
        return preview.summary();
    }

    public boolean merge() {
        if (!editable()) return false;
        mergeSummary();
        error = preview.error();
        if (!error.isEmpty() || current.equals(preview.layers())) return false;
        nextSource = preview.nextSource();
        return record("point_merge", preview.layers());
    }

    public boolean reapply() {
        if (!canReapply()) return false;
        var candidate = conflict.candidate();
        conflict = null;
        return record("point_restore", candidate);
    }

    public boolean undo() { return jump(step - 1); }
    public boolean redo() { return jump(step + 1); }
    public boolean jump(int target) {
        if (!editable() || target < 0 || target > edits.size() || target == step) return false;
        step = target;
        activate(step == 0 ? original : edits.get(step - 1).layers);
        return true;
    }

    private boolean update(String action, Key key, List<Entry> layer) {
        var next = new LinkedHashMap<>(current);
        next.put(key, List.copyOf(layer));
        return record(action, next);
    }

    private boolean record(String action, Map<Key, List<Entry>> next) {
        if (step < edits.size()) edits.subList(step, edits.size()).clear();
        if (edits.size() == HISTORY_LIMIT) edits.remove(0);
        edits.add(new Edit(action, Collections.unmodifiableMap(next)));
        history = edits.stream().map(Edit::action).toList();
        step = edits.size();
        activate(edits.get(step - 1).layers);
        return true;
    }

    static Delta delta(Key key, List<Entry> before, List<Entry> after) {
        int changed = before.size();
        for (var entry : after) {
            var point = entry.point();
            if (point.source() < 0) changed++;
            else if (before.get(point.source()).point().equals(point)) changed--;
        }
        // Reordering a merged layer is a real change even with the same set of candidates.
        if (changed == 0 && !before.equals(after)) changed = 1;
        return new Delta(key.team, key.kind, before.size(), after.size(), changed, false, before.size());
    }

    private void activate(Map<Key, List<Entry>> next) {
        version++;
        current = next;
        preview = null;
        error = "";
        due = millis.getAsLong() + 750;
        var layers = new ArrayList<Layer>();
        var deltas = new ArrayList<Delta>();
        count = 0;
        for (var pair : next.entrySet()) {
            var key = pair.getKey();
            var before = original.get(key);
            var after = pair.getValue();
            if (before.equals(after)) continue;
            var delta = delta(key, before, after);
            deltas.add(delta);
            count += delta.changed;
            layers.add(new Layer(key.team, key.kind, after));
        }
        summary = List.copyOf(deltas);
        changes = new DeploymentChangeSet(baseline.room(), baseline.revision(), layers);
        if (layers.isEmpty()) snapshot = baseline;
        else {
            int size = 0;
            for (var layer : next.values()) size += layer.size();
            var points = new ArrayList<Point>(size);
            for (var layer : next.values()) for (var entry : layer) points.add(entry.point());
            snapshot = new DeploymentSnapshot(baseline.room(), baseline.revision(), baseline.dimension(),
                    baseline.first(), baseline.second(), baseline.teams(), points, baseline.blocked(), baseline.endConfigured());
        }
    }

    public void tick() {
        if (due == Long.MAX_VALUE || millis.getAsLong() < due || saving != null && !saving.isDone()) return;
        awaitSave();
        due = Long.MAX_VALUE;
        // Large layers can take more than a frame to encode. One immutable snapshot in flight per editor.
        var layers = dirty() ? current : null;
        saving = CompletableFuture.runAsync(() -> slot.save(layers == null ? null : file.encode(layers)));
    }

    private void awaitSave() {
        if (saving != null) {
            saving.join();
            saving = null;
        }
    }

    public boolean flush() {
        awaitSave();
        if (conflict() || due == Long.MAX_VALUE && !memoryOnly()) return !memoryOnly();
        due = Long.MAX_VALUE;
        return slot.save(dirty() ? file.encode(current) : null);
    }

    public boolean discard() {
        awaitSave();
        if (!slot.save(null)) return false;
        conflict = null;
        restored = false;
        step = 0;
        edits.clear();
        history = List.of();
        activate(original);
        due = Long.MAX_VALUE;
        return true;
    }
}
