package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentCommitService.Stage;
import com.cdp.codpattern.app.match.deployment.DeploymentTransactionJournal.Boundary;
import com.cdp.codpattern.app.match.deployment.api.DeploymentView;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.phasetranscrystal.fpsmatch.common.service.MapCreationService;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentTransactionJournalGameTests {
    private DeploymentTransactionJournalGameTests() {}

    private static ServerPlayer admin(GameTestHelper h) {
        var player = MapToolGameTests.player(h, true, new ArrayList<>());
        DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                1, ToolKind.DEPLOYMENT, ToolSource.KEY, null));
        return player;
    }

    private static final class PowerLoss extends Error {}

    @GameTest(template = "empty", batch = "deployment_transaction", timeoutTicks = 300)
    public static void preDecisionFailuresRestoreSlotRulesFilesAndAuthority(GameTestHelper h) throws IOException {
        exercise(h, false);
        h.succeed();
    }

    @GameTest(template = "empty", batch = "deployment_transaction", timeoutTicks = 300)
    public static void interruptedPreparationAndCommitRecoverTwice(GameTestHelper h) throws IOException {
        exercise(h, true);
        h.succeed();
    }

    private static void exercise(GameTestHelper h, boolean interrupted) throws IOException {
        String mode = interrupted ? "frontline" : "teamdeathmatch";
        var a = admin(h);
        var b = admin(h);
        var core = FPSMCore.getInstance();
        var storage = ServerMapStorage.get(a.server);
        var room = RoomId.of(mode, "tx-" + UUID.randomUUID().toString().substring(0, 8));
        var provider = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(mode).orElseThrow();
        var created = MapCreationService.instance().createMap(a, mode, room.mapName(), BlockPos.ZERO, new BlockPos(8, 8, 8));
        h.assertTrue(created.success(), "initial map");
        try {
            var original = created.map();
            var owned = original.getMapTeams().createdScoreboardTeamNames();
            var teams = original.getMapTeams().replacementTeams();
            int slot = core.registeredMaps().indexOf(original);
            var base = DeploymentSnapshot.capture(a.server, room);
            var descriptor = ModeModules.catalog().deploymentProvider(mode).orElseThrow().descriptor();
            var view = new DeploymentView(room, base.revision(), descriptor.fingerprint(), base.dimension(),
                    base.first(), base.second(), base.blocked(), List.of());
            var range = new DeploymentRange(base.first(), base.second().above(3), null, null);
            var changes = new DeploymentChangeSet(room, base.revision(), List.of(), range);
            var file = DeploymentPublication.prepare(storage, ModeModules.catalog().deployment(mode).orElseThrow()
                    .adapter(), provider.captureDefinition(original), changes);
            String digest = "1".repeat(64);
            if (!interrupted) {
                for (var point : List.of(Boundary.BEFORE_PREPARE, Stage.PREPARED, Stage.BEFORE_WRITE,
                        Stage.PUBLISHED, Stage.SWAPPED, Stage.TRANSFERRED, Boundary.BEFORE_DECISION)) {
                    var op = UUID.randomUUID();
                    var seen = new ArrayList<Object>();
                    try (var reservation = storage.beginManagement(mode)) {
                        var result = DeploymentTransactionJournal.commit(storage, reservation, a, op, digest, view,
                                file, new DeploymentReplacement(original, provider, file), stage -> {
                                    seen.add(stage);
                                    if (stage == point) throw new IOException("Injected " + point);
                                }, at -> {
                                    seen.add(at);
                                    if (at == point) throw new IOException("Injected " + point);
                                });
                        h.assertTrue(result.error().equals("save_failed") && seen.contains(point), "checkpoint " + point + result);
                    }
                    h.assertTrue(file.original().equals(Files.readString(file.path()))
                            && original == core.registeredMaps().get(slot)
                            && teams.equals(original.getMapTeams().replacementTeams())
                            && owned.equals(original.getMapTeams().createdScoreboardTeamNames())
                            && base.equals(DeploymentSnapshot.capture(a.server, room)), "restore at " + point);
                }
            } else {
                var abandoned = UUID.randomUUID();
                var j = DeploymentTransactionJournal.begin(storage, a, abandoned, digest, view, file);
                var path = storage.paths().metadata().resolve("deployment-v2/transactions")
                        .resolve(a.getUUID() + "-" + abandoned + ".pending");
                var valid = Files.readString(path);
                StorageFiles.write(path, valid.substring(0, valid.length() - 1));
                try {
                    DeploymentTransactionJournal.load(storage, path);
                    throw new AssertionError("damaged journal accepted");
                } catch (IOException expected) {
                    h.assertTrue(file.original().equals(Files.readString(file.path())), "corrupt journal changed map");
                } finally { StorageFiles.write(path, valid); }
                StorageFiles.write(file.path(), "third party");
                try {
                    j.recoverOne(a.server);
                    throw new AssertionError("unrelated change was accepted");
                } catch (IOException expected) {
                    h.assertTrue("third party".equals(Files.readString(file.path())), "third party overwritten");
                }
                StorageFiles.write(file.path(), file.updated());
                for (int i = 0; i < 2; i++) h.assertTrue(DeploymentTransactionJournal.recover(a.server), "rollback pass " + i);
                h.assertTrue(file.original().equals(Files.readString(file.path()))
                        && DeploymentTransactionJournal.status(a, room, abandoned, digest).error().equals("save_failed"),
                        "wrong interrupted rollback");
            }
            var id = UUID.randomUUID();
            try (var reservation = storage.beginManagement(mode)) {
                var result = DeploymentTransactionJournal.commit(storage, reservation, a, id, digest, view, file,
                        new DeploymentReplacement(original, provider, file), stage -> {}, at -> {
                            if (interrupted && at == Boundary.BEFORE_CLEANUP) throw new PowerLoss();
                        });
                h.assertTrue(!interrupted && result.success(), "commit " + result);
            } catch (PowerLoss lost) {
                // Simulate a durable decision with the map file still at its old value.
                StorageFiles.write(file.path(), file.original());
            }
            for (int i = 0; i < 2; i++) h.assertTrue(DeploymentTransactionJournal.recover(a.server), "commit pass " + i);
            var result = DeploymentTransactionJournal.status(a, room, id, digest);
            h.assertTrue(file.updated().equals(Files.readString(file.path())) && result.success()
                    && core.registeredMaps().get(slot) != original && !core.isRegistered(original)
                    && DeploymentTransactionJournal.status(b, room, id, digest).error().equals("unknown_result")
                    && DeploymentTransactionJournal.status(a, room, id, "2".repeat(64)).error().equals("replay")
                    && DeploymentCreationJournal.status(a, room, id, digest).error().equals("replay"), "receipt ownership " + result);
            try (var reservation = storage.beginManagement(mode)) {
                h.assertTrue(result.equals(DeploymentTransactionJournal.commit(storage, reservation, a, id, digest, view,
                        file, null, step -> { throw new AssertionError("repeated mutation"); })), "replay");
                h.assertTrue(DeploymentTransactionJournal.commit(storage, reservation, b, UUID.randomUUID(), digest, view,
                        file, null, step -> { throw new AssertionError("stale author"); }).error().equals("stale"), "old revision");
            }
        } finally {
            for (var p : List.of(a, b)) DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(p));
            core.getMapByTypeWithName(mode, room.mapName()).ifPresent(map -> {
                core.unregisterMap(map);
                provider.retire(map);
            });
        }
    }
}
