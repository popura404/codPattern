package com.cdp.codpattern.compat.fpsmatch.data;

import com.cdp.codpattern.app.match.deployment.DeploymentAdapter;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/** Patch only the selected arrays. Coordinate matching would misassign extensions after a move or a duplicate. */
public final class CodTdmDeploymentDefinition {
    private static final String INITIAL = "initialSpawnPoints";
    private static final String LEGACY = "spawnPoints";
    private static final String DYNAMIC = "dynamicSpawnCandidates";

    private CodTdmDeploymentDefinition() { }

    public static DeploymentAdapter.Definitions prepare(JsonObject previous, JsonObject captured, DeploymentChangeSet changes) {
        var disk = previous.deepCopy();
        var runtime = captured.deepCopy();
        var saved = disk.getAsJsonObject("teams");
        var current = runtime.getAsJsonObject("teams");
        var keys = new HashMap<String, String>();
        saved.entrySet().forEach(entry -> keys.put(entry.getValue().getAsJsonObject().get("name").getAsString(), entry.getKey()));
        // A team added to the roster since the last save can be absent, but cannot have unsaved points.
        var missing = new HashMap<String, JsonObject>();
        for (var entry : current.entrySet()) {
            if (keys.containsKey(entry.getKey())) continue;
            var team = entry.getValue().getAsJsonObject();
            if (team.has(INITIAL) || team.has(DYNAMIC)) throw new IllegalArgumentException("Unsaved team points");
            missing.put(entry.getKey(), team.deepCopy());
        }
        verifyReload(disk, runtime, missing);
        for (var layer : changes.layers()) {
            var name = layer.team();
            if (missing.containsKey(name)) {
                if (saved.has(name)) throw new IllegalArgumentException("Conflicting historical team key");
                saved.add(name, missing.remove(name));
                keys.put(name, name);
            }
            patchLayer(saved.getAsJsonObject(keys.get(name)), current.getAsJsonObject(name), layer);
        }
        var range = changes.range();
        if (range != null) {
            var area = new com.phasetranscrystal.fpsmatch.core.data.AreaData(range.first(), range.second());
            var finalData = MapDefinitionCodec.decode(CodTdmMapData.MapData.CODEC, disk);
            var originalBox = finalData.areaData().getAABB();
            var candidateBox = area.getAABB();
            // Include stored candidates on modes where the editor does not expose that layer.
            // Do not require repairing a pre-existing outlier to expand the map.
            for (var team : finalData.teams().values()) {
                for (var point : team.dynamicSpawnCandidates()) {
                    var center = point.getPosition().getCenter();
                    if (originalBox.contains(center) && !candidateBox.contains(center))
                        throw new DeploymentAdapter.ExcludedPoint(team.name());
                }
            }
            var encoded = MapDefinitionCodec.encode(com.phasetranscrystal.fpsmatch.core.data.AreaData.CODEC, area);
            runtime.add("areaData", encoded);
            var previousArea = disk.getAsJsonObject("areaData");
            for (var key : new String[]{"Position1", "Position2"}) {
                if (encoded.has(key)) previousArea.add(key, encoded.get(key).deepCopy());
                else previousArea.remove(key);
            }
        }
        verifyReload(disk, runtime, missing);
        return new DeploymentAdapter.Definitions(disk, runtime);
    }

    private static void patchLayer(JsonObject disk, JsonObject runtime, DeploymentChangeSet.Layer layer) {
        boolean initial = layer.kind() == SpawnPointKind.INITIAL;
        String key = initial ? INITIAL : DYNAMIC;
        String sourceKey = initial && array(disk, INITIAL).isEmpty() && !array(disk, LEGACY).isEmpty() ? LEGACY : key;
        var source = array(disk, sourceKey);
        var output = new JsonArray();
        var expected = new JsonArray();
        var bound = new HashSet<Integer>();
        for (var entry : layer.points()) {
            Point p = entry.point();
            var encoded = encode(p);
            expected.add(encoded);
            if (p.source() < 0) {
                output.add(encoded.deepCopy());
                continue;
            }
            if (p.source() >= source.size() || !bound.add(p.source()))
                throw new IllegalArgumentException("Ambiguous point source");
            var old = source.get(p.source()).getAsJsonObject().deepCopy();
            var prior = MapDefinitionCodec.decode(SpawnPointData.CODEC, old);
            if (!prior.getDimension().location().toString().equals(p.dimension())
                    || Float.compare(prior.getPitch(), p.pitch()) != 0)
                throw new IllegalArgumentException("Source dimension or pitch changed");
            if (!prior.getPosition().equals(p.pos())) {
                if (encoded.has("Position")) old.add("Position", encoded.get("Position"));
                else old.remove("Position");
            }
            if (Float.compare(prior.getYaw(), p.yaw()) != 0) old.addProperty("Yaw", p.yaw());
            output.add(old);
        }
        if (output.isEmpty()) {
            runtime.remove(key);
            disk.remove(key);
            if (initial) disk.remove(LEGACY); // Empty current array must never resurrect the shadowed legacy array.
        } else {
            runtime.add(key, expected);
            disk.add(sourceKey, output);
        }
    }

    private static JsonObject encode(Point p) {
        var dimension = ResourceKey.create(Registries.DIMENSION, ResourceLocation.tryParse(p.dimension()));
        return MapDefinitionCodec.encode(SpawnPointData.CODEC,
                new SpawnPointData(dimension, p.pos(), p.yaw(), p.pitch(), p.kind()));
    }

    private static JsonArray array(JsonObject team, String key) {
        return team.has(key) && !team.get(key).isJsonNull() ? team.getAsJsonArray(key) : new JsonArray();
    }

    /** Replay the shared built-in loader's local-name and legacy-layer rules, without constructing a live map. */
    private static void verifyReload(JsonObject disk, JsonObject runtime, Map<String, JsonObject> missing) {
        var data = MapDefinitionCodec.decode(CodTdmMapData.MapData.CODEC, disk);
        var teams = new HashMap<String, CodTdmMapData.TeamData>();
        for (var team : data.teams().values()) {
            var normalized = CodTdmMapData.TeamData.fromSpawnProfile(team.name(), team.playerLimit(), team.toSpawnProfile());
            if (teams.put(team.name(), normalized) != null) throw new IllegalArgumentException("Duplicate team");
        }
        var reloaded = MapDefinitionCodec.encode(CodTdmMapData.MapData.CODEC,
                new CodTdmMapData.MapData(data.mapName(), data.levelName(), data.areaData(), teams, data.matchEndTeleportPoint()));
        missing.forEach(reloaded.getAsJsonObject("teams")::add);
        var comparison = MapDefinitionComparison.compare(runtime, reloaded);
        if (!comparison.matches())
            throw new IllegalArgumentException("Persisted source mismatch at " + comparison.differences().get(0).path());
    }
}
