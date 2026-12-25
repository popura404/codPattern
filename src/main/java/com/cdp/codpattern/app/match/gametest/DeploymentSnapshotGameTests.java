package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentSnapshotGameTests {
    private DeploymentSnapshotGameTests() { }

    @GameTest(template = "empty", batch = "deployment_snapshot", timeoutTicks = 100)
    public static void savedLayersKeepIndicesAndNeverWriteOnCapture(GameTestHelper helper) throws Exception {
        var core = FPSMCore.getInstance();
        var level = helper.getLevel();
        var server = level.getServer();
        var storage = ServerMapStorage.get(server);
        String name = "snapshot-" + UUID.randomUUID().toString().substring(0, 8);
        for (String mode : List.of("frontline", "teamdeathmatch")) {
            boolean dynamic = mode.equals("teamdeathmatch");
            var alias = RoomId.of(dynamic ? "cdptacticaltdm" : "cdptdm", name);
            var area = new AreaData(new BlockPos(12, 78, 10), new BlockPos(-3, 60, -6));
            var map = core.getPreBuildGame(mode).apply(level, name, area);
            var file = storage.paths().map(storage.migration().registration(mode).directory(), name).resolve("map.json");
            try {
                core.registerMap(mode, map);
                var team = map.getMapTeams().getTeamByName("kortac").orElseThrow();
                var point = new SpawnPointData(level.dimension(), new BlockPos(2, 64, 2), -30, 18);
                team.addSpawnPointData(point);
                team.addSpawnPointData(point);
                team.addSpawnPointData(point.withKind(SpawnPointKind.DYNAMIC_CANDIDATE));
                var preview = DeploymentSnapshot.capture(server, alias);
                helper.assertTrue("source_missing".equals(preview.blocked()) && !java.nio.file.Files.exists(file),
                        "an unpersisted map may be inspected but never auto-saved");
                ModeMapPersistenceRegistry.find(mode).orElseThrow().save(map, core.getFPSMDataManager());
                var hash = StorageFiles.digest(file);
                var base = DeploymentSnapshot.capture(server, alias);
                helper.assertTrue(base.room().equals(RoomId.of(mode, name)) && base.first().equals(area.pos1())
                                && base.second().equals(area.pos2()) && !base.endConfigured()
                                && base.blocked().isEmpty() && !base.revision().isEmpty(),
                        "wrong canonical map, bounds or write state: " + base);
                helper.assertTrue(base.teams().containsAll(List.of("kortac", "specgru"))
                                && !base.teams().contains("spectator") && base.points().size() == (dynamic ? 3 : 2)
                                && base.points().get(0).source() == 0 && base.points().get(1).source() == 1
                                && base.points().get(1).pitch() == 18 && base.points().get(0).yaw() == -30
                                && (!dynamic || base.points().get(2).source() == 0
                                && base.points().get(2).kind() == SpawnPointKind.DYNAMIC_CANDIDATE),
                        "historical duplicates, layer identity or pitch lost");
                try (var ignored = storage.beginManagement(mode)) {
                    helper.assertTrue(DeploymentSnapshot.capture(server, alias).blocked().equals("management_pending"),
                            "a management reservation must block deployment");
                }
                team.resetSpawnPointData();
                helper.assertTrue(!DeploymentSnapshot.capture(server, alias).revision().equals(base.revision())
                                && base.points().size() >= 2 && hash.equals(StorageFiles.digest(file)),
                        "runtime changes must invalidate the baseline without mutating snapshots or files");
            } finally {
                core.unregisterMap(map);
                map.getMapTeams().retireCreatedScoreboardTeams();
            }
        }
        helper.succeed();
    }
}
