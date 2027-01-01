package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.management.EndTeleportService;
import com.cdp.codpattern.app.match.management.MapManagementJournal;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.management.MapMutationService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.cdp.codpattern.config.storage.MapStoragePaths;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.List;
import java.util.UUID;

/** The host must not assume ownership when the mode has no native facility decoder. */
@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class FacilityManagementGameTests {
    private FacilityManagementGameTests() {}

    private static void archivePreflight(GameTestHelper h, ServerMapStorage storage) throws IOException {
        var sandbox = storage.paths().world().resolve("guard-" + UUID.randomUUID());
        var paths = new MapStoragePaths(sandbox, sandbox);
        var room = RoomId.of("example", "Pending");
        var missing = ResourceLocation.parse("example:facility");
        var claim = new DeploymentResourcesPlan.Claim("test-1", missing + "[facing=north]", 5, 6, 7);
        var manifest = new DeploymentResourcesPlan.Manifest(UUID.randomUUID(), room, "minecraft:overworld", List.of(claim));
        var record = new DeploymentResourcesPlan.Record(manifest, DeploymentResourcesPlan.digest(manifest));
        var archive = paths.metadata().resolve("trash").resolve(UUID.randomUUID().toString())
                .resolve(MapStoragePaths.mapDirectory(room.mapName()));
        var target = archive.resolve(DeploymentResourcesPlan.MANIFEST);
        StorageFiles.create(target, new com.google.gson.Gson().toJson(record));
        var op = new com.google.gson.JsonObject();
        op.addProperty("kind", "DELETE");
        op.addProperty("state", "COMMITTED");
        op.addProperty("oldName", room.mapName());
        op.add("facilities", new com.google.gson.JsonObject());
        var receipt = new com.google.gson.JsonObject();
        receipt.addProperty("target", archive.toString());
        op.add("archiveReceipt", receipt);
        var path = paths.metadata().resolve("management").resolve(UUID.randomUUID() + ".json");
        StorageFiles.create(path, op.toString());
        var before = StorageFiles.digest(target);
        DeploymentWorldGuard.check(paths, Set.of(ResourceLocation.parse("other:missing")));
        try {
            DeploymentWorldGuard.check(paths, Set.of(missing));
            throw new AssertionError("Pending archive lost protection");
        } catch (IOException expected) {
            h.assertTrue(expected.getMessage().contains("Missing facility " + missing), "Unexpected reason " + expected);
        }
        op.addProperty("state", "COMPLETE");
        StorageFiles.write(path, op.toString());
        DeploymentWorldGuard.check(paths, Set.of(missing));
        h.assertTrue(before.equals(StorageFiles.digest(target)), "Preflight modified archived data");
        System.out.println("PASS missing block guard distinguishes pending and completed archives");
    }

    @GameTest(template = "empty", batch = "managed_facility_guard")
    public static void unapprovedFacilitiesAndChangedArchiveAreProtected(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var server = level.getServer();
        var storage = ServerMapStorage.get(server);
        archivePreflight(helper, storage);
        var room = RoomId.of("frontline", "guard-" + UUID.randomUUID().toString().substring(0,8));
        var map = new CodTdmMap(level, room.mapName(), new AreaData(BlockPos.ZERO, new BlockPos(8, 4, 6)));
        EndTeleportService.registerAndSaveNew(server, map);
        var root = storage.paths().map("builtin/frontline", room.mapName());
        var manifest = root.resolve(DeploymentResourcesPlan.MANIFEST);
        try {
            StorageFiles.create(manifest, "{\"foreign\":true}");
            String revision = MapManagementService.revision(server, room);
            helper.assertTrue(!MapMutationService.supportsRename(server, room)
                    && MapMutationService.rename(server, room, revision, room.mapName() + "-other").outcome()
                            == MapMutationService.Outcome.UNSUPPORTED
                    && MapMutationService.delete(server, room, revision).outcome() == MapMutationService.Outcome.UNSUPPORTED,
                    "a mode without a facility decoder cannot move or delete owned files");
            var journal = new MapManagementJournal(server, storage);
            var receipt = storage.migration().prepareArchive(room.gameType(), room.mapName());
            var approval = new DeploymentFacilities.Approval(StorageFiles.digest(root.resolve("map.json")),
                    StorageFiles.digest(manifest), "");
            var op = journal.prepareDelete(room.gameType(), room.mapName(), receipt, Set.of(), null, approval);
            try {
                var pending = journal.read(op);
                helper.assertTrue(approval.equals(pending.facilities), "management record preserves the approval");
                pending.facilities = null;
                boolean refused = false;
                try { journal.write(pending); }
                catch (IOException invalid) { refused = true; }
                helper.assertTrue(refused, "managed record cannot lose approval");
                storage.migration().archive(receipt);
                Path archive = Path.of(receipt.target());
                var archived = archive.resolve(DeploymentResourcesPlan.MANIFEST);
                DeploymentFacilities.verifyArchive(archive, approval);
                StorageFiles.write(archived, "{\"foreign\":false}");
                for (var proof : new DeploymentFacilities.Approval[] {null, approval}) {
                    boolean protectedFile = false;
                    try { DeploymentFacilities.verifyArchive(archive, proof); }
                    catch (IOException changed) { protectedFile = true; }
                    helper.assertTrue(protectedFile, "unapproved or changed ownership blocks cleanup");
                }
            } finally {
                journal.rollbackPrepared(journal.read(op));
            }
            helper.assertTrue(Files.readString(manifest).equals("{\"foreign\":false}"),
                    "rollback must not overwrite an external edit to the archive");
            Files.delete(manifest);
            helper.assertTrue(MapMutationService.delete(server, room, MapManagementService.revision(server, room)).success(),
                    "unmanaged archive still works");
            helper.succeed();
        } finally {
            FPSMCore.getInstance().unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
        }
    }
}
