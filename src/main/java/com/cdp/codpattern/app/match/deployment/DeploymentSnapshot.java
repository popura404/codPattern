package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.GameModeRuntimeRegistry;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.team.TeamDefinition;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** A detached, single-room baseline. Source indices refer to the original array in one team and layer only. */
public record DeploymentSnapshot(RoomId room, String revision, String dimension, BlockPos first, BlockPos second,
                                 List<String> teams, List<Point> points, String blocked, boolean endConfigured) {
    public static final int MAX_POINTS = 8192;
    public static final int MAX_TEAMS = 128;

    public record Point(int source, String team, SpawnPointKind kind, String dimension, BlockPos pos, float yaw, float pitch) {
        public Point {
            Objects.requireNonNull(kind);
            if (!TeamDefinition.isPlayableName(team) || dimension == null || dimension.isBlank() || dimension.length() > 128
                    || !Float.isFinite(yaw) || !Float.isFinite(pitch))
                throw new IllegalArgumentException("Invalid deployment point");
            pos = pos.immutable();
        }
    }

    public DeploymentSnapshot {
        Objects.requireNonNull(room);
        Objects.requireNonNull(revision);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(blocked);
        first = first.immutable();
        second = second.immutable();
        if (dimension.length() > 128 || teams.size() > MAX_TEAMS || points.size() > MAX_POINTS)
            throw new IllegalArgumentException("Deployment snapshot too large");
        teams = List.copyOf(teams);
        points = List.copyOf(points);
    }

    /** Caller authorizes the player and checks dimension. The returned blocked reason is map-specific. */
    public static DeploymentSnapshot capture(MinecraftServer server, RoomId requested) {
        if (!server.isSameThread()) throw new IllegalStateException("Deployment capture requires the server thread");
        var catalog = ModeModules.catalog();
        var room = RoomId.of(catalog.canonicalize(requested.gameType()), requested.mapName());
        var contribution = catalog.deployment(room.gameType())
                .orElseThrow(() -> new IllegalArgumentException("Unsupported deployment mode " + room.gameType()));
        var detail = MapManagementService.detail(server, room)
                .orElseThrow(() -> new IllegalArgumentException("Missing map " + room));
        if (detail.summary().status().equals("deletion_pending")) {
            return new DeploymentSnapshot(room, "", "", detail.pos1(), detail.pos2(),
                    List.of(), List.of(), "deletion_pending", false);
        }
        var core = FPSMCore.getInstance();
        if (server != core.getServer()) throw new IllegalStateException("Stale server instance");
        var map = core.getMapByTypeWithName(room.gameType(), room.mapName()).orElseThrow();
        var handle = GameModeRuntimeRegistry.find(room.gameType()).flatMap(provider -> provider.roomHandle(map))
                .filter(value -> room.equals(value.roomId())).orElseThrow();
        String reason = MapManagementService.editBlockedReason(server, room, detail.summary().status(),
                RoomTerminationService.get(server).progress(room).offlinePending() > 0);
        if (reason.isEmpty() && map.getMapTeams().hasMembers()) reason = "occupied";
        if (reason.isEmpty() && (detail.revision().isBlank() || "unsupported".equals(detail.revision())
                || "unpersisted".equals(detail.revision()) || ServerMapStorage.get(server).migration()
                .blocksMap(room.gameType(), room.mapName()))) reason = "storage_unavailable";
        long expected = 0;
        for (var team : detail.teams()) expected += (long) team.initial() + Math.max(0, team.dynamic());
        if (expected > MAX_POINTS || detail.teams().size() > MAX_TEAMS)
            throw new IllegalArgumentException("Deployment snapshot too large");
        var content = contribution.adapter().read(handle, contribution.schema());
        validate(content, contribution.schema());
        return new DeploymentSnapshot(room, detail.revision(), detail.dimensionId(), detail.pos1(), detail.pos2(),
                content.teams(), content.points(), reason, detail.endPoint().isPresent());
    }

    private static void validate(DeploymentAdapter.Content content, DeploymentSchema schema) {
        var teams = new HashSet<String>();
        for (String team : content.teams()) {
            if (!TeamDefinition.isPlayableName(team) || !teams.add(team))
                throw new IllegalStateException("Invalid deployment team " + team);
        }
        record Layer(String team, SpawnPointKind kind) { }
        var offsets = new HashMap<Layer, Integer>();
        for (var point : content.points()) {
            if (!teams.contains(point.team()) || !schema.supports(point.kind())
                    || offsets.merge(new Layer(point.team(), point.kind()), 1, Integer::sum) != point.source() + 1)
                throw new IllegalStateException("Ambiguous deployment source");
        }
    }
}
