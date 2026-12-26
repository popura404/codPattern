package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor;
import com.cdp.codpattern.app.match.management.EndTeleportService;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.network.map.DeploymentSummaryWire;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentSummaryGameTests {
    private DeploymentSummaryGameTests() {}

    @GameTest(template = "empty", batch = "deployment_summary", timeoutTicks = 150)
    public static void summaryUsesExpectedRevisionWithoutWriting(GameTestHelper helper) throws Exception {
        var core = FPSMCore.getInstance();
        var server = helper.getLevel().getServer();
        var storage = ServerMapStorage.get(server);
        for (var provider : ModeModules.catalog().deploymentProviders().values()) {
            var d = provider.descriptor();
            if (!d.create()) continue;
            var room = RoomId.of(d.mode(), "summary-" + UUID.randomUUID().toString().substring(0, 8));
            var map = core.getPreBuildGame(room.gameType()).apply(helper.getLevel(), room.mapName(),
                    new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8)));
            try {
                EndTeleportService.registerAndSaveNew(server, map);
                var folder = storage.migration().registration(room.gameType()).directory();
                var file = storage.paths().map(folder, room.mapName()).resolve("map.json");
                var time = Files.getLastModifiedTime(file);
                var detail = MapManagementService.detail(server, room).orElseThrow();
                var actual = MapManagementService.deploymentSummary(server, room, detail.revision());
                helper.assertTrue(!actual.status().equals("error") && !actual.status().equals("unavailable")
                        && !actual.status().equals("stale"), "cannot inspect saved room " + room);
                helper.assertTrue(actual.equals(DeploymentSummaryWire.decode(DeploymentSummaryWire.encode(actual))),
                        "summary wire lost counts for " + room);
                for (var layer : d.layers()) {
                    if (layer.scope() == DeploymentDescriptor.Scope.SHARED)
                        helper.assertTrue(actual.counts().stream().filter(c -> c.layer().equals(layer.id())).count() == 1,
                                "shared layer should be counted once");
                }
                if (map.getMapTeams().getTeams().isEmpty()) {
                    helper.assertTrue(detail.teams().isEmpty(), "unexpected teams on an unteamed map");
                    helper.assertTrue(actual.counts().stream().anyMatch(row -> row.count() == 0), "missing zero counts");
                }
                var stale = MapManagementService.deploymentSummary(server, room, "old-revision");
                helper.assertTrue(stale.counts().isEmpty() && stale.status().equals("stale"), "accepted stale detail");
                helper.assertTrue(time.equals(Files.getLastModifiedTime(file))
                        && detail.revision().equals(MapManagementService.revision(server, room)), "summary changed disk");
            } finally {
                core.unregisterMap(map);
                map.getMapTeams().retireCreatedScoreboardTeams();
            }
        }
        helper.succeed();
    }
}
