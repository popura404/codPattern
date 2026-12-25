package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking;
import com.cdp.codpattern.app.match.deployment.DeploymentRange;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One explicit review, never a recurring per-frame world scan. Unknown chunks stay unknown. */
final class DeploymentChecks {
    record Layer(String team, SpawnPointKind kind) {}
    record Issue(Point point, int index, String reason) {}
    private record Location(Layer layer, String dimension, BlockPos position, float yaw) {}
    private final Map<Layer, Integer> counts = new HashMap<>();
    private final Set<Location> seen = new HashSet<>();
    private final AreaData area;
    private final DeploymentSnapshot snapshot;
    private final List<Issue> problems = new ArrayList<>();
    private int cursor;

    DeploymentChecks(DeploymentSnapshot snapshot, DeploymentRange preview) {
        this.snapshot = snapshot;
        area = preview == null ? new AreaData(snapshot.first(), snapshot.second())
                : new AreaData(preview.first(), preview.second());
    }

    int cursor() { return cursor; }
    int count(String team, SpawnPointKind kind) { return counts.getOrDefault(new Layer(team, kind), 0); }
    List<Issue> problems() { return problems; }

    boolean advance(Level world) {
        if (cursor == snapshot.points().size()) return false;
        int end = Math.min(cursor + 48, snapshot.points().size());
        for (; cursor < end; cursor++) {
            var p = snapshot.points().get(cursor);
            var layer = new Layer(p.team(), p.kind());
            int index = counts.merge(layer, 1, Integer::sum);
            if (!seen.add(new Location(layer, p.dimension(), p.pos(), p.yaw())))
                problems.add(new Issue(p, index, "duplicate_point"));
            String state;
            if (!area.isBlockPosInArea(p.pos())) state = "out_of_bounds";
            else if (!p.dimension().equals(snapshot.dimension())) state = "wrong_dimension";
            else if (world == null || !world.dimension().location().toString().equals(p.dimension())) state = "unloaded";
            else state = DeploymentPicking.standing(world, p.pos(), null);
            if (!state.isEmpty()) problems.add(new Issue(p, index, state));
        }
        return true;
    }
}
