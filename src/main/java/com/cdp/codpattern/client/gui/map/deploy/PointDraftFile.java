package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Entry;
import com.cdp.codpattern.app.match.deployment.DeploymentRange;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.team.TeamDefinition;
import com.cdp.codpattern.client.gui.map.deploy.DraftStore.Surface;
import com.cdp.codpattern.client.gui.map.deploy.PointDraft.Delta;
import com.cdp.codpattern.client.gui.map.deploy.PointDraft.Key;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.MAX_POINTS;
import static com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.MAX_TEAMS;
import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.DYNAMIC_CANDIDATE;

/** A layer fingerprint guards every original index. Never interpret it against a different array. */
final class PointDraftFile {
    record Recovery(boolean stale, Map<Key, List<Entry>> candidate, List<Delta> summary, int nextSource,
                    DeploymentRange range, RangeSelection.State selection, DeploymentRange preview) {}
    record Saved(String revision, String dimension, long first, long second, List<Target> targets,
                 RangeSelection.Shape range, RangeSelection.State selection) {}
    private record Target(String team, SpawnPointKind kind, int before, String digest, int[] order, List<Change> changes) {}
    private record Donor(String dimension, BlockPos pos, float pitch) {
        static Donor of(Point p) { return new Donor(p.dimension(), p.pos(), p.pitch()); }
    }
    private record Change(int source, String dimension, int x, int y, int z, float yaw, float pitch, Surface hit) {
        static Change from(Entry e) {
            var p = e.point();
            return new Change(p.source(), p.dimension(), p.pos().getX(), p.pos().getY(), p.pos().getZ(),
                    p.yaw(), p.pitch(), Surface.from(e.hit()));
        }

        Entry restore(Key key, List<Entry> original) {
            var pos = new BlockPos(x, y, z);
            var p = new Point(source, key.team(), key.kind(), dimension, pos, yaw, pitch);
            var proof = hit == null ? null : hit.hit();
            if (proof != null && (proof.face() != Direction.UP || !proof.block().above().equals(pos)))
                throw new IllegalArgumentException("Unrelated spawn hit");
            if (source >= 0) {
                var old = original.get(source).point();
                if (Float.compare(old.pitch(), pitch) != 0 || proof == null
                        && (!pos.equals(old.pos()) || !old.dimension().equals(dimension)))
                    throw new IllegalArgumentException("Invalid point move");
            } else if (proof == null && key.kind() != DYNAMIC_CANDIDATE)
                throw new IllegalArgumentException("Unverified point");
            return new Entry(p, proof);
        }
    }

    private final DeploymentSnapshot baseline;
    private final Map<Key, List<Entry>> original;
    private final Map<Key, String> hashes = new HashMap<>();

    PointDraftFile(DeploymentSnapshot baseline, Map<Key, List<Entry>> original) {
        this.baseline = baseline;
        this.original = original;
    }

    private String fingerprint(Key key) {
        return hashes.computeIfAbsent(key, target -> {
            var content = new StringBuilder();
            for (var entry : original.get(target)) {
                var p = entry.point();
                content.append(p.source()).append('/').append(p.dimension().length()).append(':').append(p.dimension())
                        .append('/').append(p.pos().getX()).append('/').append(p.pos().getY()).append('/').append(p.pos().getZ())
                        .append('/').append(Float.floatToIntBits(p.yaw())).append('/').append(Float.floatToIntBits(p.pitch())).append('\n');
            }
            return DraftStore.digest(content.toString());
        });
    }

    Saved encode(Map<Key, List<Entry>> current, DeploymentRange range, RangeSelection.State selection) {
        var targets = new ArrayList<Target>();
        for (var layer : current.entrySet()) {
            var key = layer.getKey();
            var before = original.get(key);
            var after = layer.getValue();
            int[] order = null;
            List<Change> changes = null;
            if (!before.equals(after)) {
                order = new int[after.size()];
                changes = new ArrayList<>();
                for (int i = 0; i < order.length; i++) {
                    var entry = after.get(i);
                    int source = entry.point().source();
                    order[i] = source;
                    if (source < 0 || !entry.equals(before.get(source))) changes.add(Change.from(entry));
                }
            }
            targets.add(new Target(key.team(), key.kind(), before.size(), fingerprint(key), order, changes));
        }
        return new Saved(baseline.revision(), baseline.dimension(), baseline.first().asLong(),
                baseline.second().asLong(), targets, RangeSelection.Shape.of(range), selection);
    }

    Recovery load(DraftStore.Slot slot) {
        var saved = slot.read(Saved.class, 12 * 1024 * 1024, value -> value != null && !value.revision.isBlank()
                && value.targets.size() <= MAX_TEAMS * SpawnPointKind.values().length);
        if (saved == null) return null;
        try {
            return decode(saved);
        } catch (RuntimeException damaged) {
            slot.reject();
            return null;
        }
    }

    private Recovery decode(Saved saved) {
        var prior = new DeploymentRange(BlockPos.of(saved.first), BlockPos.of(saved.second), null, null);
        var range = saved.range == null ? null : saved.range.range();
        if (range != null && !RangeSelection.validate(prior, range).isEmpty()) throw new IllegalArgumentException();
        boolean sameArea = baseline.dimension().equals(saved.dimension) && baseline.first().asLong() == saved.first
                && baseline.second().asLong() == saved.second;
        var preview = saved.selection != null ? saved.selection.preview() : range != null ? range : sameArea ? null : prior;
        boolean stale = !sameArea || !baseline.revision().equals(saved.revision)
                || saved.selection != null && !baseline.blocked().isEmpty();
        boolean applicable = sameArea;
        var candidate = new LinkedHashMap<>(original);
        var summary = new ArrayList<Delta>();
        var seen = new HashSet<Key>();
        var added = new HashSet<Integer>();
        var donors = new HashSet<Donor>();
        for (var point : baseline.points()) if (point.kind() == DYNAMIC_CANDIDATE) donors.add(Donor.of(point));
        int nextSource = -1;
        int size = 0;
        for (var target : saved.targets) {
            var key = new Key(target.team, target.kind);
            if (!TeamDefinition.isPlayableName(key.team()) || key.kind() == null || !seen.add(key)
                    || target.before < 0 || target.before > MAX_POINTS) throw new IllegalArgumentException();
            var live = original.get(key);
            int now = live == null ? 0 : live.size();
            boolean matches = live != null && target.before == now && fingerprint(key).equals(target.digest);
            if (!matches) stale = true;
            if (target.order == null) {
                if (!matches) summary.add(new Delta(key.team(), key.kind(), target.before, target.before, 0, true, now));
                continue;
            }
            size += target.order.length;
            if (size > MAX_POINTS || target.changes.size() > target.order.length) throw new IllegalArgumentException();
            var changes = new HashMap<Integer, Change>();
            for (var edit : target.changes) {
                if (changes.put(edit.source, edit) != null) throw new IllegalArgumentException();
            }
            var sources = new HashSet<Integer>();
            var entries = new ArrayList<Entry>();
            int deleted = target.before;
            boolean compatible = matches && sameArea;
            for (int source : target.order) {
                var edit = changes.remove(source);
                if (!sources.add(source) || source >= target.before) throw new IllegalArgumentException();
                if (source >= 0) deleted--;
                else {
                    if (edit == null || source == Integer.MIN_VALUE || !added.add(source)) throw new IllegalArgumentException();
                    nextSource = Math.min(nextSource, source - 1);
                }
                if (matches) {
                    var entry = edit == null ? live.get(source) : edit.restore(key, live);
                    if (source < 0 && entry.hit() == null && !donors.contains(Donor.of(entry.point())))
                        compatible = false;
                    entries.add(entry);
                }
            }
            if (!changes.isEmpty()) throw new IllegalArgumentException();
            if (compatible) candidate.put(key, List.copyOf(entries));
            else {
                applicable = false;
                stale = true;
            }
            summary.add(new Delta(key.team(), key.kind(), target.before, target.order.length,
                    Math.max(1, deleted + target.changes.size()), !compatible, now));
        }
        for (var key : original.keySet()) {
            if (seen.contains(key)) continue;
            stale = true;
            summary.add(new Delta(key.team(), key.kind(), 0, 0, 0, true, original.get(key).size()));
        }
        if (candidate.values().stream().mapToInt(List::size).sum() > MAX_POINTS) {
            applicable = false;
            stale = true;
        }
        return new Recovery(stale, applicable ? candidate : null, List.copyOf(summary), nextSource,
                range, saved.selection, preview);
    }
}
