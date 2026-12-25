package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.cdp.codpattern.app.match.deployment.DeploymentResult.fail;

/** Session dispatch owns operation IDs. This service rechecks the authority and state of one map. */
public final class DeploymentCommitService {
    private static final Logger LOGGER = LogUtils.getLogger();
    private record Key(String team, SpawnPointKind kind) { }
    enum Stage { LAYER, BEFORE_WRITE, PUBLISHED, PREPARED, SWAPPED, TRANSFERRED }
    @FunctionalInterface interface Checkpoint { void at(Stage stage) throws IOException; }

    private DeploymentCommitService() { }

    public static DeploymentResult commit(ServerPlayer player, DeploymentSnapshot baseline, DeploymentChangeSet changes) {
        return commit(player, baseline, changes, stage -> { });
    }

    static DeploymentResult commit(ServerPlayer player, DeploymentSnapshot baseline, DeploymentChangeSet changes,
                                   Checkpoint checkpoint) {
        if (player == null || !player.server.isSameThread() || !player.isAlive() || !ToolAccessHelper.hasAdminAccess(player))
            return fail("denied");
        if (baseline == null || changes == null || !baseline.room().equals(changes.room())
                || !baseline.revision().equals(changes.revision())) return fail("stale");
        var room = baseline.room();
        var mode = room.gameType();
        try {
            var core = FPSMCore.getInstance();
            var map = core.getMapByTypeWithName(mode, room.mapName()).orElse(null);
            if (core.getServer() != player.server || map == null) return fail("stale");
            if (map.getServerLevel() != player.serverLevel()) return fail("wrong_dimension");
            if (!(ModeMapPersistenceRegistry.find(mode).orElse(null) instanceof ModeMapMutationProvider provider))
                return fail("unsupported");
            var current = DeploymentSnapshot.capture(player.server, room);
            if (!current.blocked().isEmpty() || !baseline.blocked().isEmpty() || map.getMapTeams().hasMembers())
                return fail("write_blocked");
            if (!baseline.equals(current)) return conflict(baseline, current);
            var failure = DeploymentValidation.validate(player, current, changes);
            if (failure != null) return failure;
            var effective = differences(current, changes);
            if (effective.layers().isEmpty() && effective.range() == null) return new DeploymentResult(room, current.revision(), "");
            var adapter = ModeModules.catalog().deployment(mode).orElseThrow().adapter();
            var storage = ServerMapStorage.get(player.server);
            try (var reservation = storage.beginManagement(mode)) {
                if (effective.range() != null)
                    return DeploymentRangeTransaction.execute(storage, reservation, map, adapter, provider, effective, checkpoint);
                return execute(storage, reservation, map, adapter, provider, effective, checkpoint);
            }
        } catch (RuntimeException | LinkageError ex) {
            LOGGER.warn("Cannot access deployment source {}", room, ex);
            return fail("storage_locked");
        }
    }

    private static DeploymentResult execute(ServerMapStorage storage, ServerMapStorage.ManagementReservation reservation,
                                            BaseMap map, DeploymentAdapter adapter, ModeMapMutationProvider provider,
                                            DeploymentChangeSet changes, Checkpoint checkpoint) {
        var room = changes.room();
        var server = map.getServerLevel().getServer();
        DeploymentPointTransaction runtime;
        DeploymentPublication publication;
        try {
            runtime = new DeploymentPointTransaction(map, provider, changes);
            publication = DeploymentPublication.prepare(storage, adapter, runtime.original(), changes);
        } catch (UnsupportedOperationException unsupported) {
            return fail("unsupported");
        } catch (IOException | RuntimeException | LinkageError ex) {
            LOGGER.warn("Rejected ambiguous or unreadable deployment source {}", room, ex);
            return fail("source_conflict");
        }
        if (!changes.revision().equals(MapManagementService.revision(server, room))) return fail("stale");
        try {
            runtime.apply(checkpoint);
            runtime.verify(publication.expectedRuntime());
            checkpoint.at(Stage.BEFORE_WRITE);
            publication.publish();
            checkpoint.at(Stage.PUBLISHED);
            publication.verify();
            runtime.verify(publication.expectedRuntime());
            var revision = MapManagementService.revision(server, room);
            if (revision.isBlank() || revision.equals("unpersisted") || revision.equals("unsupported"))
                throw new IOException("Cannot confirm committed revision");
            return new DeploymentResult(room, revision, "");
        } catch (IOException | RuntimeException | LinkageError failure) {
            boolean restored = true;
            try { runtime.restore(); }
            catch (RuntimeException | LinkageError ex) { failure.addSuppressed(ex); restored = false; }
            try { publication.restore(); }
            catch (IOException | RuntimeException | LinkageError ex) { failure.addSuppressed(ex); restored = false; }
            if (!restored) reservation.unresolved();
            LOGGER.warn("Deployment failed for {}, rollback verified={}", room, restored, failure);
            return fail(restored ? "save_failed" : "recovery_required");
        }
    }

    private static DeploymentChangeSet differences(DeploymentSnapshot current, DeploymentChangeSet changes) {
        var original = grouped(current);
        var changed = changes.layers().stream().filter(layer -> {
            var before = original.getOrDefault(new Key(layer.team(), layer.kind()), List.of());
            if (before.size() != layer.points().size()) return true;
            for (int i = 0; i < before.size(); i++)
                if (!before.get(i).equals(layer.points().get(i).point())) return true;
            return false;
        }).toList();
        var range = changes.range();
        if (range != null && range.first().equals(current.first()) && range.second().equals(current.second())) range = null;
        return new DeploymentChangeSet(changes.room(), changes.revision(), changed, range);
    }

    private static DeploymentResult conflict(DeploymentSnapshot baseline, DeploymentSnapshot current) {
        var before = grouped(baseline);
        var after = grouped(current);
        for (var key : after.keySet()) before.putIfAbsent(key, List.of());
        for (var entry : before.entrySet()) {
            var key = entry.getKey();
            var left = entry.getValue();
            var right = after.getOrDefault(key, List.of());
            if (left.equals(right)) continue;
            int index = 0;
            while (index < Math.min(left.size(), right.size()) && left.get(index).equals(right.get(index))) index++;
            String target = key.team() + (key.kind() == SpawnPointKind.DYNAMIC_CANDIDATE ? " +" : " ") + "#" + (index + 1);
            return new DeploymentResult(null, "", "stale", target);
        }
        return new DeploymentResult(null, "", "stale", current.room().mapName());
    }

    private static Map<Key, List<DeploymentSnapshot.Point>> grouped(DeploymentSnapshot snapshot) {
        var values = new LinkedHashMap<Key, List<DeploymentSnapshot.Point>>();
        for (var point : snapshot.points())
            values.computeIfAbsent(new Key(point.team(), point.kind()), key -> new ArrayList<>()).add(point);
        return values;
    }
}
