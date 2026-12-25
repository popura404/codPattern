package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Entry;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Layer;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.compat.fpsmatch.data.CodTdmDeploymentDefinition;
import com.cdp.codpattern.compat.fpsmatch.data.CodTdmMapData.MapData;
import com.cdp.codpattern.verification.MainOnlyVerificationBootstrap;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.INITIAL;

/** Check the full tree, including omitted arrays, hidden FTL candidates and extension-bearing duplicates. */
public final class DeploymentFixtureTest {
    public static void main(String[] args) throws Exception {
        com.cdp.codpattern.compat.MainDataFixtureCompatTest.bootstrapRegistriesForPureJvmFixtures();
        MainOnlyVerificationBootstrap.install();
        exercise("frontline", "frontline-legacy", "RedTeam", "spawnPoints");
        exercise("teamdeathmatch", "team-deathmatch-current", "SAS", "initialSpawnPoints");
    }

    private static void exercise(String mode, String fixture, String team, String key) throws IOException {
        try (var stream = DeploymentFixtureTest.class.getResourceAsStream("/compat/maps/" + fixture + ".json")) {
            var disk = JsonParser.parseString(new String(Objects.requireNonNull(stream).readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            var room = RoomId.of(mode, disk.get("mapName").getAsString());
            var untouched = MapDefinitionCodec.encode(MapData.CODEC, MapDefinitionCodec.decode(MapData.CODEC, disk));
            var readOnly = CodTdmDeploymentDefinition.prepare(disk, untouched, new DeploymentChangeSet(room, "fixture", List.of()));
            if (!disk.equals(readOnly.persisted())) throw new AssertionError("Read altered the source fixture");
            // Fixture team names are not registered playable IDs. Keep the historical key and bind only
            // this detached copy to a playable roster member for editing.
            var saved = disk.getAsJsonObject("teams").getAsJsonObject(team);
            saved.addProperty("name", "kortac");
            saved.addProperty("custom", "preserve");
            var points = saved.getAsJsonArray(key);
            var first = points.get(0).getAsJsonObject();
            var second = first.deepCopy();
            first.addProperty("source", "first");
            second.addProperty("source", "second");
            points.add(second);
            var input = MapDefinitionCodec.decode(MapData.CODEC, disk);
            var runtime = MapDefinitionCodec.encode(MapData.CODEC, input);
            var roster = runtime.getAsJsonObject("teams");
            roster.add("kortac", roster.remove(team));
            var p = input.teams().get(team).initialSpawnPoints().get(1);
            var moved = new Point(1, "kortac", INITIAL, p.getDimension().location().toString(),
                    p.getPosition().east(), 37, p.getPitch());
            var kept = new Point(0, "kortac", INITIAL, moved.dimension(), p.getPosition(), p.getYaw(), p.getPitch());
            var layer = new Layer("kortac", INITIAL, List.of(new Entry(moved, null), new Entry(kept, null)));
            var original = disk.deepCopy();
            var update = new DeploymentChangeSet(room, "fixture", List.of(layer));
            var after = CodTdmDeploymentDefinition.prepare(disk, runtime, update);
            if (!original.equals(disk)) throw new AssertionError("Mutated input");
            var expected = disk.deepCopy();
            var list = expected.getAsJsonObject("teams").getAsJsonObject(team).getAsJsonArray(key);
            var entry = list.remove(1).getAsJsonObject();
            list.set(0, entry);
            list.add(first.deepCopy());
            entry.addProperty("Yaw", 37);
            entry.add("Position", BlockPos.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, moved.pos()).result().orElseThrow());
            var diff = MapDefinitionComparison.compare(expected, after.persisted());
            if (!diff.matches()) throw new AssertionError(diff);
            var clear = new DeploymentChangeSet(room, "fixture", List.of(new Layer("kortac", INITIAL, List.of())));
            var empty = CodTdmDeploymentDefinition.prepare(disk, runtime, clear);
            original.getAsJsonObject("teams").getAsJsonObject(team).remove(key);
            if (!MapDefinitionComparison.compare(original, empty.persisted()).matches())
                throw new AssertionError("Clear changed unrelated data");
            System.out.println("PASS preserving " + fixture + " while moving duplicate and clearing initial points");
        }
    }
}
