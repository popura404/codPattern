package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Entry;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.client.gui.map.deploy.PointDraft.Delta;
import com.cdp.codpattern.client.gui.map.deploy.PointDraft.Key;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.MAX_POINTS;
import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.DYNAMIC_CANDIDATE;

/** Mirrors DynamicSpawnMergeService's insertion order and SpawnPointData's pitch-independent equality. */
record PointMerge(Map<Key, List<Entry>> layers, List<Delta> summary, int nextSource, String error) {
    private record Candidate(String dimension, BlockPos pos, float yaw) {
        static Candidate of(Point p) { return new Candidate(p.dimension(), p.pos(), p.yaw()); }
    }

    static PointMerge plan(Map<Key, List<Entry>> current, List<String> teams, int source) {
        if (teams.size() < 2 || !current.containsKey(new Key(teams.get(0), DYNAMIC_CANDIDATE)))
            return new PointMerge(current, List.of(), source, "unsupported");
        var union = new LinkedHashMap<Candidate, Entry>();
        int fixed = 0;
        for (var layer : current.entrySet()) {
            if (layer.getKey().kind() != DYNAMIC_CANDIDATE) fixed += layer.getValue().size();
            else for (var entry : layer.getValue()) union.putIfAbsent(Candidate.of(entry.point()), entry);
        }
        if (fixed + union.size() * teams.size() > MAX_POINTS)
            return new PointMerge(current, List.of(), source, "too_many_points");
        var result = new LinkedHashMap<>(current);
        var summary = new ArrayList<Delta>();
        for (var team : teams) {
            var key = new Key(team, DYNAMIC_CANDIDATE);
            var before = current.get(key);
            var local = new LinkedHashMap<Candidate, Entry>();
            for (var entry : before) local.putIfAbsent(Candidate.of(entry.point()), entry);
            var after = new ArrayList<Entry>(union.size());
            for (var candidate : union.entrySet()) {
                var retained = local.get(candidate.getKey());
                if (retained != null) after.add(retained);
                else {
                    var donor = candidate.getValue();
                    var p = donor.point();
                    var copy = new Point(source--, team, DYNAMIC_CANDIDATE, p.dimension(), p.pos(), p.yaw(), p.pitch());
                    after.add(new Entry(copy, donor.hit()));
                }
            }
            boolean modified = !before.equals(after);
            if (modified) result.put(key, List.copyOf(after));
            int changes = before.size() + after.size() - 2 * local.size();
            summary.add(new Delta(team, DYNAMIC_CANDIDATE, before.size(), after.size(),
                    modified ? Math.max(1, changes) : 0, false, before.size()));
        }
        return new PointMerge(result, List.copyOf(summary), source, "");
    }
}
