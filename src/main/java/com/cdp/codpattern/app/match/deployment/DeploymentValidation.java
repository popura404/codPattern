package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Entry;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

import static com.cdp.codpattern.app.match.deployment.DeploymentSchema.Action.*;
import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.DYNAMIC_CANDIDATE;

/** Validate detached candidates before any port or disk is touched. Historical anomalies are read-only data. */
public final class DeploymentValidation {
    private record Key(String team, SpawnPointKind kind) {}
    private record Position(String dimension, BlockPos block, float yaw) {}
    private record Surface(String dimension, BlockPos block, float pitch) {}
    private final DeploymentSnapshot before;
    private final DeploymentSchema schema;
    private final AreaData area;
    private final ServerPlayer player;
    private final Map<Key, List<Point>> original = new HashMap<>();
    private final Set<Surface> dynamic = new HashSet<>();
    private final Map<Float, Set<String>> dynamicPitch = new HashMap<>();

    private DeploymentValidation(ServerPlayer player, DeploymentSnapshot before, DeploymentSchema schema, DeploymentRange range) {
        this.player = player;
        this.before = before;
        this.schema = schema;
        area = range == null ? new AreaData(before.first(), before.second()) : new AreaData(range.first(), range.second());
        for (var point : before.points()) {
            original.computeIfAbsent(new Key(point.team(), point.kind()), key -> new ArrayList<>()).add(point);
            if (point.kind() == DYNAMIC_CANDIDATE && before.dimension().equals(point.dimension())) {
                dynamic.add(new Surface(point.dimension(), point.pos(), point.pitch()));
                dynamicPitch.computeIfAbsent(point.pitch(), ignored -> new HashSet<>()).add(point.team());
            }
        }
    }

    public static String check(ServerPlayer player, DeploymentSnapshot base, DeploymentChangeSet changes) {
        var result = validate(player, base, changes);
        return result == null ? "" : result.error();
    }

    public static DeploymentResult validate(ServerPlayer player, DeploymentSnapshot base, DeploymentChangeSet changes) {
        if (base == null || !base.room().equals(changes.room()) || !base.revision().equals(changes.revision())
                || base.revision().isBlank()) return DeploymentResult.fail("stale");
        if (!base.blocked().isEmpty()) return DeploymentResult.fail(base.blocked());
        if (!player.serverLevel().dimension().location().toString().equals(base.dimension()))
            return DeploymentResult.fail("wrong_dimension");
        var schema = DeploymentSchema.find(base.room().gameType()).orElse(null);
        if (schema == null) return DeploymentResult.fail("unsupported");
        var range = changes.range();
        if (range != null) {
            if (!schema.resize()) return DeploymentResult.fail("unsupported");
            var error = range.validate();
            if (!error.isEmpty()) return DeploymentResult.fail(error);
            error = corner(player, base.first(), range.first(), range.firstHit());
            if (!error.isEmpty()) return new DeploymentResult(null, "", error, "A");
            error = corner(player, base.second(), range.second(), range.secondHit());
            if (!error.isEmpty()) return new DeploymentResult(null, "", error, "B");
        }
        return new DeploymentValidation(player, base, schema, range).validate(changes);
    }

    private static String corner(ServerPlayer player, BlockPos old, BlockPos pos, DeploymentPicking.Hit hit) {
        var level = player.serverLevel();
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) return "border";
        if (hit != null) return DeploymentPicking.verify(player, hit, false);
        return old.getX() == pos.getX() && old.getZ() == pos.getZ() ? "" : "range_invalid";
    }

    private DeploymentResult validate(DeploymentChangeSet changes) {
        var touched = new HashSet<Key>();
        int total = before.points().size();
        for (var layer : changes.layers()) {
            var kind = layer.kind();
            var key = new Key(layer.team(), kind);
            if (!before.teams().contains(key.team()) || !schema.supports(kind) || !touched.add(key))
                return DeploymentResult.fail("invalid_target");
            var source = original.getOrDefault(key, List.of());
            total += layer.points().size() - source.size();
            var indices = new HashSet<Integer>();
            var seen = new HashMap<Position, Boolean>();
            int retained = 0;
            for (int i = 0; i < layer.points().size(); i++) {
                var entry = layer.points().get(i);
                var p = entry.point();
                if (p.source() >= source.size() || !indices.add(p.source())
                        || !p.team().equals(key.team()) || p.kind() != kind) return DeploymentResult.fail("invalid_target");
                var old = p.source() < 0 ? null : source.get(p.source());
                if (old != null) retained++;
                if (changes.range() != null && !area.isBlockPosInArea(p.pos())) return outside(p, i);
                boolean unchanged = p.equals(old);
                var previous = seen.put(new Position(p.dimension(), p.pos(), p.yaw()), unchanged);
                String issue = previous != null && (!unchanged || !previous) ? "duplicate_point"
                        : unchanged ? "" : validatePoint(entry, old);
                if (!issue.isEmpty()) return new DeploymentResult(null, "", issue,
                        p.team() + (kind == DYNAMIC_CANDIDATE ? " +" : " ") + "#" + (i + 1));
            }
            if (retained < source.size() && !schema.supports(kind, layer.points().isEmpty() ? CLEAR : DELETE))
                return DeploymentResult.fail("unsupported");
        }
        if (changes.range() != null) {
            for (var layer : original.entrySet()) {
                if (touched.contains(layer.getKey())) continue;
                for (var p : layer.getValue()) if (!area.isBlockPosInArea(p.pos())) return outside(p, p.source());
            }
        }
        return total > DeploymentSnapshot.MAX_POINTS ? DeploymentResult.fail("too_large") : null;
    }

    private static DeploymentResult outside(Point p, int index) {
        return new DeploymentResult(null, "", "outside_range",
                p.team() + (p.kind() == DYNAMIC_CANDIDATE ? " +" : " ") + "#" + (index + 1));
    }

    private String validatePoint(Entry entry, Point old) {
        var p = entry.point();
        if (!before.dimension().equals(p.dimension())) return "wrong_dimension";
        if (old == null && !schema.supports(p.kind(), ADD)) return "unsupported";
        if (old != null && (!old.dimension().equals(p.dimension()) || old.pitch() != p.pitch())) return "invalid_target";
        if (old != null && old.yaw() != p.yaw() && !schema.supports(p.kind(), ROTATE)) return "unsupported";
        if (old == null || !old.pos().equals(p.pos())) {
            if (old != null && !schema.supports(p.kind(), MOVE)) return "unsupported";
            boolean shared = old == null && p.kind() == DYNAMIC_CANDIDATE && before.teams().size() >= 2
                    && schema.supports(p.kind(), MERGE) && dynamic.contains(new Surface(p.dimension(), p.pos(), p.pitch()));
            if (old == null && p.pitch() != 0 && !shared) {
                // A merged copy of a moved historical point keeps its pitch. Its new position still needs a ray.
                var donors = dynamicPitch.getOrDefault(p.pitch(), Set.of());
                if (p.kind() != DYNAMIC_CANDIDATE || !schema.supports(p.kind(), MERGE)
                        || donors.isEmpty() || donors.size() == 1 && donors.contains(p.team()))
                    return "invalid_target";
            }
            if (!shared || entry.hit() != null) {
                if (entry.hit() == null || !entry.hit().block().above().equals(p.pos())) return "miss";
                var issue = DeploymentPicking.verify(player, entry.hit(), true);
                if (!issue.isEmpty()) return issue;
            }
        }
        return DeploymentPicking.standing(player.serverLevel(), p.pos(), area);
    }
}
