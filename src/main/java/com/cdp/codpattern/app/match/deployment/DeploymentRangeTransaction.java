package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;

import java.io.IOException;

import static com.cdp.codpattern.app.match.deployment.DeploymentCommitService.Stage;
import static com.cdp.codpattern.app.match.deployment.DeploymentResult.fail;

/** One same-identity replacement, including any point edits. Never remove and re-register a live room. */
final class DeploymentRangeTransaction {
    private DeploymentRangeTransaction() {}

    static DeploymentResult execute(ServerMapStorage storage, ServerMapStorage.ManagementReservation reservation,
                                    BaseMap map, DeploymentAdapter adapter, ModeMapMutationProvider provider,
                                    DeploymentChangeSet changes, DeploymentCommitService.Checkpoint checkpoint) {
        var room = changes.room();
        var server = map.getServerLevel().getServer();
        DeploymentPublication file;
        DeploymentReplacement replacement;
        try {
            file = DeploymentPublication.prepare(storage, adapter, provider.captureDefinition(map), changes);
            replacement = new DeploymentReplacement(map, provider, file);
        } catch (DeploymentAdapter.ExcludedPoint outside) {
            return new DeploymentResult(null, "", "outside_range", outside.getMessage());
        } catch (IOException | RuntimeException | LinkageError ex) {
            LogUtils.getLogger().warn("Cannot prepare deployment of {}", room, ex);
            return fail("source_conflict");
        }
        if (!changes.revision().equals(MapManagementService.revision(server, room))) return fail("stale");
        DeploymentJournal journal;
        try {
            journal = DeploymentJournal.begin(storage, room, file);
        } catch (IOException | RuntimeException failed) {
            reservation.unresolved();
            LogUtils.getLogger().error("Cannot secure deployment journal for {}", room, failed);
            return fail("recovery_required");
        }
        try {
            replacement.prepare();
            checkpoint.at(Stage.PREPARED);
            if (!changes.revision().equals(MapManagementService.revision(server, room)))
                throw new IOException("Map changed during preparation");
            checkpoint.at(Stage.BEFORE_WRITE);
            file.publish();
            checkpoint.at(Stage.PUBLISHED);
            file.verify();
            replacement.swap();
            checkpoint.at(Stage.SWAPPED);
            replacement.transfer();
            checkpoint.at(Stage.TRANSFERRED);
            replacement.verify();
            String revision = MapManagementService.revision(server, room);
            if (revision.isBlank() || revision.equals("unsupported") || revision.equals("unpersisted"))
                throw new IOException("Unconfirmed deployment");
            journal.finish();
            return new DeploymentResult(room, revision, "");
        } catch (IOException | RuntimeException | LinkageError failure) {
            boolean restored = true;
            try { replacement.restore(); }
            catch (RuntimeException | LinkageError ex) { failure.addSuppressed(ex); restored = false; }
            try { file.restore(); }
            catch (IOException | RuntimeException | LinkageError ex) { failure.addSuppressed(ex); restored = false; }
            if (restored) {
                try { journal.finish(); }
                catch (IOException | RuntimeException ex) { failure.addSuppressed(ex); restored = false; }
            }
            if (!restored) reservation.unresolved();
            LogUtils.getLogger().warn("Replacement of {} failed, rollback verified={}", room, restored, failure);
            return fail(restored ? "save_failed" : "recovery_required");
        }
    }
}
