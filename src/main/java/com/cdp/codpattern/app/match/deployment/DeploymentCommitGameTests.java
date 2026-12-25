package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Entry;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Layer;
import com.cdp.codpattern.app.match.deployment.DeploymentCommitService.Stage;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.DYNAMIC_CANDIDATE;
import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.INITIAL;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentCommitGameTests {
    private DeploymentCommitGameTests() { }

    @GameTest(template = "empty", batch = "deployment_commit", timeoutTicks = 300)
    public static void multiLayerTransactionRoundTrip(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var admin = MapToolGameTests.player(helper, true, new ArrayList<>());
        var other = MapToolGameTests.player(helper, true, new ArrayList<>());
        var floor = helper.absolutePos(new BlockPos(0, 5, 0));
        var before = level.getBlockState(floor);
        try {
            level.setBlock(floor, Blocks.STONE.defaultBlockState(), 2);
            admin.setPos(Vec3.atBottomCenterOf(floor.above()));
            level.addNewPlayer(admin);
            var hit = DeploymentPicking.trace(level, floor.getCenter().add(0, 2, 0), new Vec3(0, -1, 0));
            for (String mode : List.of("frontline", "teamdeathmatch"))
                exercise(helper, admin, other, mode, hit);
        } finally {
            level.removePlayerImmediately(admin, Entity.RemovalReason.DISCARDED);
            level.setBlock(floor, before, 2);
        }
        helper.succeed();
    }

    private static void exercise(GameTestHelper helper, ServerPlayer admin, ServerPlayer other, String mode,
                                 DeploymentPicking.Hit hit) throws Exception {
        var core = FPSMCore.getInstance();
        var level = helper.getLevel();
        String name = "batch-" + UUID.randomUUID().toString().substring(0, 7);
        var room = RoomId.of(mode, name);
        var provider = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(mode).orElseThrow();
        var storage = ServerMapStorage.get(admin.server);
        var registration = storage.migration().registration(mode);
        var file = storage.paths().map(registration.directory(), name).resolve("map.json");
        var feet = hit.block().above();
        var area = new AreaData(feet.offset(-2, -1, -2), feet.offset(4, 3, 4));
        var map = core.getPreBuildGame(mode).apply(level, name, area);
        core.registerMap(mode, map);
        try {
            var team = map.getMapTeams().getTeamByName("kortac").orElseThrow();
            var point = new SpawnPointData(level.dimension(), feet.east(), 30, 18);
            team.addSpawnPointData(point);
            team.addSpawnPointData(point);
            team.addSpawnPointData(new SpawnPointData(level.dimension(), feet.east(), 30, 9));
            team.addSpawnPointData(point.withKind(DYNAMIC_CANDIDATE));
            var document = provider.captureDefinition(map);
            addHistoricalFields(document, new SpawnPointData(level.dimension(), feet.offset(15, 2, 7), -27, 5));
            StorageFiles.create(file, document.toString());
            var rules = file.resolveSibling("fixture-rule.json");
            StorageFiles.create(rules, "{}");
            core.unregisterMap(map);
            provider.retire(map);
            var loaded = provider.createRenamed(level, registration.readDefinition(Files.readString(file)), name);
            core.registerMap(mode, loaded);
            var base = DeploymentSnapshot.capture(admin.server, room);
            var changes = changes(base, hit);
            String original = Files.readString(file);
            var denied = MapToolGameTests.player(helper, false, new ArrayList<>());
            helper.assertTrue("denied".equals(DeploymentCommitService.commit(denied, base, changes).error()), "non-admin");
            try (var ignored = storage.beginManagement(mode)) {
                helper.assertTrue("write_blocked".equals(DeploymentCommitService.commit(admin, base, changes).error()),
                        "concurrent management reservation");
            }
            var damaged = document.deepCopy();
            oldPoints(damaged).get(0).getAsJsonObject().addProperty("Pitch", 19);
            StorageFiles.write(file, damaged.toString());
            var mismatch = DeploymentSnapshot.capture(admin.server, room);
            helper.assertTrue("source_conflict".equals(DeploymentCommitService.commit(admin, mismatch, changes(mismatch, hit)).error())
                    && Files.readString(file).equals(damaged.toString()), "mismatched source must not be rebound");
            StorageFiles.write(file, original);
            for (Stage stage : List.of(Stage.LAYER, Stage.BEFORE_WRITE, Stage.PUBLISHED))
                assertRollback(helper, admin, base, changes, stage, file, original);
            var published = new AtomicInteger();
            var result = DeploymentCommitService.commit(admin, base, changes, stage -> {
                if (stage == Stage.PUBLISHED) published.incrementAndGet();
            });
            helper.assertTrue(result.success() && published.get() == 1 && !result.revision().equals(base.revision()),
                    "expected one publication for " + mode + ": " + result);
            var fresh = DeploymentSnapshot.capture(admin.server, room);
            var stale = DeploymentCommitService.commit(other, base, changes);
            helper.assertTrue("stale".equals(stale.error()) && !stale.target().isEmpty(), "second writer must conflict");
            var saved = registration.readDefinition(Files.readString(file));
            assertExtensions(helper, document, saved, mode);
            helper.assertTrue(fresh.revision().equals(result.revision()) && Files.readString(rules).equals("{}"),
                    "revision or rules changed");
            var unchanged = new DeploymentChangeSet(room, fresh.revision(), List.of(new Layer("kortac", INITIAL,
                    fresh.points().stream().filter(p -> p.team().equals("kortac") && p.kind() == INITIAL)
                            .map(p -> new Entry(p, null)).toList())));
            var noop = DeploymentCommitService.commit(admin, fresh, unchanged, stage -> { throw new IOException("no-op"); });
            helper.assertTrue(noop.success() && noop.revision().equals(fresh.revision()), "no-op must not publish");
            core.unregisterMap(loaded);
            provider.retire(loaded);
            var reloaded = provider.createRenamed(level, saved, name);
            core.registerMap(mode, reloaded);
            var resumed = DeploymentSnapshot.capture(admin.server, room);
            helper.assertTrue(resumed.points().equals(fresh.points()) && resumed.endConfigured(), "reload mismatch");
            var layers = List.of(new Layer("kortac", INITIAL, List.of()));
            String beforeClear = Files.readString(file);
            try {
                DeploymentCommitService.commit(admin, resumed, new DeploymentChangeSet(room, resumed.revision(), layers),
                        stage -> { if (stage == Stage.PUBLISHED) throw new SimulatedCrash(); });
                helper.assertTrue(false, "pure point commit did not reach publication");
            } catch (SimulatedCrash expected) {
                helper.assertTrue(!beforeClear.equals(Files.readString(file)), "crash before file replacement");
            }
            core.unregisterMap(reloaded);
            provider.retire(reloaded);
            DeploymentJournal.recover(storage);
            DeploymentJournal.recover(storage);
            helper.assertTrue(beforeClear.equals(Files.readString(file)) && !storage.managementUnavailable(mode),
                    "point-only recovery did not restore the original map for " + mode);
            var recovered = provider.createRenamed(level, registration.readDefinition(Files.readString(file)), name);
            core.registerMap(mode, recovered);
            resumed = DeploymentSnapshot.capture(admin.server, room);
            helper.assertTrue(resumed.points().equals(fresh.points()), "recovered points differ");
            var clear = new DeploymentChangeSet(room, resumed.revision(), layers);
            var cleared = DeploymentCommitService.commit(admin, resumed, clear);
            var after = registration.readDefinition(Files.readString(file));
            var oldTeam = after.getAsJsonObject("teams").getAsJsonObject("legacy-key");
            helper.assertTrue(cleared.success() && !oldTeam.has("spawnPoints") && !oldTeam.has("initialSpawnPoints"),
                    "legacy points resurrected after clear");
        } finally {
            core.getMapByTypeWithName(mode, name).ifPresent(current -> {
                core.unregisterMap(current);
                provider.retire(current);
            });
        }
    }

    /** Bypasses ordinary exception rollback to leave exactly the files a restart would encounter. */
    private static final class SimulatedCrash extends Error { }

    private static DeploymentChangeSet changes(DeploymentSnapshot base, DeploymentPicking.Hit hit) {
        var original = base.points();
        var feet = hit.block().above();
        var layers = new ArrayList<Layer>();
        layers.add(new Layer("kortac", INITIAL, List.of(
                new Entry(new Point(1, "kortac", INITIAL, base.dimension(), feet, 65, 18), hit),
                new Entry(original.get(2), null), new Entry(original.get(0), null))));
        layers.add(new Layer("specgru", INITIAL, List.of(
                new Entry(new Point(-1, "specgru", INITIAL, base.dimension(), feet, -1, 0), hit))));
        if (base.room().gameType().equals("teamdeathmatch"))
            layers.add(new Layer("specgru", DYNAMIC_CANDIDATE, List.of(
                    new Entry(new Point(-2, "specgru", DYNAMIC_CANDIDATE, base.dimension(), feet, 2, 0), hit))));
        return new DeploymentChangeSet(base.room(), base.revision(), layers);
    }

    private static void assertRollback(GameTestHelper helper, ServerPlayer admin, DeploymentSnapshot base,
                                       DeploymentChangeSet batch, Stage trigger, Path file, String original) throws Exception {
        var count = new AtomicInteger();
        var failed = DeploymentCommitService.commit(admin, base, batch, stage -> {
            if (stage == trigger && count.incrementAndGet() == (stage == Stage.LAYER ? 2 : 1))
                throw new IOException("Injected deployment failure " + stage);
        });
        helper.assertTrue("save_failed".equals(failed.error()) && original.equals(Files.readString(file))
                        && base.equals(DeploymentSnapshot.capture(admin.server, base.room())),
                "rollback failed at " + trigger + ": " + failed);
    }

    private static void addHistoricalFields(JsonObject json, SpawnPointData endpoint) {
        json.addProperty("external", 9007199254740993L);
        json.getAsJsonObject("areaData").addProperty("region", "keep");
        var exit = MapDefinitionCodec.encode(SpawnPointData.CODEC, endpoint);
        exit.addProperty("external", "exit");
        json.add("matchEndTeleportPoint", exit);
        var teams = json.getAsJsonObject("teams");
        var team = teams.remove("kortac").getAsJsonObject();
        team.addProperty("badge", "keep");
        team.add("spawnPoints", team.remove("initialSpawnPoints"));
        team.add("initialSpawnPoints", new JsonArray());
        team.getAsJsonArray("dynamicSpawnCandidates").get(0).getAsJsonObject().addProperty("extension", true);
        teams.add("legacy-key", team);
        var points = oldPoints(json);
        for (int i = 0; i < points.size(); i++) points.get(i).getAsJsonObject().addProperty("identity", i);
    }

    private static JsonArray oldPoints(JsonObject document) {
        return document.getAsJsonObject("teams").getAsJsonObject("legacy-key").getAsJsonArray("spawnPoints");
    }

    private static void assertExtensions(GameTestHelper helper, JsonObject original, JsonObject saved, String mode) {
        var before = oldPoints(original);
        var after = oldPoints(saved);
        var expected = original.deepCopy();
        var expectedTeam = expected.getAsJsonObject("teams").getAsJsonObject("legacy-key");
        var moved = before.get(1).getAsJsonObject().deepCopy();
        moved.add("Position", after.get(0).getAsJsonObject().get("Position"));
        moved.addProperty("Yaw", 65);
        var reordered = new JsonArray();
        reordered.add(moved);
        reordered.add(before.get(2));
        reordered.add(before.get(0));
        expectedTeam.add("spawnPoints", reordered);
        var other = saved.getAsJsonObject("teams").getAsJsonObject("specgru");
        var target = expected.getAsJsonObject("teams").getAsJsonObject("specgru");
        target.add("initialSpawnPoints", other.get("initialSpawnPoints"));
        if (mode.equals("teamdeathmatch")) target.add("dynamicSpawnCandidates", other.get("dynamicSpawnCandidates"));
        var comparison = MapDefinitionComparison.compare(expected, saved);
        helper.assertTrue(comparison.matches(), "unrelated fields modified: " + comparison.differences());
    }
}
