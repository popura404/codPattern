package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.network.map.DeploymentFrame;
import com.phasetranscrystal.fpsmatch.common.service.MapCreationService;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentCreationRecoveryGameTests {
    private DeploymentCreationRecoveryGameTests() {}

    @GameTest(template = "empty", batch = "deployment_creation", timeoutTicks = 200)
    public static void unclaimedAndChangedDirectoriesAreNotQuarantined(GameTestHelper h) throws IOException {
        var admin = MapToolGameTests.player(h, true, new ArrayList<>());
        var other = MapToolGameTests.player(h, true, new ArrayList<>());
        var storage = ServerMapStorage.get(admin.server);
        var hash = DeploymentFrame.digest(new byte[]{1, 2});
        for (int stage = 0; stage < 3; stage++) {
            var target = RoomId.of("frontline", "独占-" + UUID.randomUUID().toString().substring(0, 8));
            var op = UUID.randomUUID();
            var path = storage.paths().map(storage.migration().registration(target.gameType()).directory(), target.mapName());
            var intent = DeploymentCreationJournal.begin(admin, target, op, hash);
            if (stage > 0) {
                Files.createDirectories(path.getParent());
                Files.createDirectory(path);
                try {
                    intent.rollback(admin.server);
                    throw new AssertionError("An unclaimed directory was archived");
                } catch (IOException expected) {
                    h.assertTrue(Files.isDirectory(path), "pre-claim interruption damaged directory");
                }
                intent.claim(path);
            }
            if (stage == 2) {
                var map = path.resolve("map.json");
                Files.writeString(map, "original");
                intent.seal(path);
                Files.writeString(map, "changed");
                try {
                    intent.rollback(admin.server);
                    throw new AssertionError("Unexpected third-party write was archived");
                } catch (IOException expected) {
                    h.assertTrue("changed".equals(Files.readString(map)), "third-party write lost");
                }
                Files.writeString(map, "original");
            }
            DeploymentCreationJournal.recover(admin.server);
            DeploymentCreationJournal.recover(admin.server);
            h.assertTrue(Files.notExists(path) && !storage.managementUnavailable(target.gameType())
                    && "create_failed".equals(DeploymentCreationJournal.status(admin, target, op, hash).error()),
                    "creation recovery phase " + stage);
            h.assertTrue("replay".equals(DeploymentCreationJournal.status(admin, target, op, "0".repeat(64)).error())
                    && "unknown_result".equals(DeploymentCreationJournal.status(other, target, op, hash).error()),
                    "receipt collision or viewer leak");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "deployment_creation", timeoutTicks = 200)
    public static void badFactoryCannotRetireUnrelatedInstance(GameTestHelper h) throws IOException {
        var player = MapToolGameTests.player(h, true, new ArrayList<>());
        var core = FPSMCore.getInstance();
        var mode = "frontline";
        var factory = core.getPreBuildGame(mode);
        var prefix = "own-" + UUID.randomUUID().toString().substring(0, 8);
        var service = MapCreationService.instance();
        var high = new BlockPos(8, 8, 8);
        var original = service.createMap(player, mode, prefix, BlockPos.ZERO, high);
        h.assertTrue(original.success(), "control map could not be created");
        try {
            var board = player.server.getScoreboard();
            var before = Set.copyOf(board.getTeamNames());
            var target = RoomId.of(mode, prefix + "-bad");
            var storage = ServerMapStorage.get(player.server);
            var path = storage.paths().map(storage.migration().registration(mode).directory(), target.mapName());
            for (boolean constructorFailure : new boolean[]{false, true}) {
                core.registerGameType(mode, (level, name, area) -> {
                    if (!constructorFailure) return original.map();
                    factory.apply(level, name, area);
                    throw new IllegalStateException("Injected post-allocation constructor failure");
                });
                var intent = DeploymentCreationJournal.begin(player, target, UUID.randomUUID(), "1".repeat(64));
                var result = service.createMap(player, mode, target.mapName(), BlockPos.ZERO, high, intent);
                h.assertTrue(!result.success() && Files.notExists(path) && core.isRegistered(original.map())
                        && before.equals(Set.copyOf(board.getTeamNames())), "factory compensation touched unrelated state");
                intent.finish(DeploymentResult.fail("create_failed"));
            }
        } finally {
            core.registerGameType(mode, factory);
            core.unregisterMap(original.map());
            original.map().getMapTeams().retireCreatedScoreboardTeams();
        }
        h.succeed();
    }
}
