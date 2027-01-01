package com.cdp.codpattern.app.match.management;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.GameModeRuntimeProvider;
import com.cdp.codpattern.app.match.GameModeRuntimeRegistry;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.DeploymentReader;
import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary;
import com.cdp.codpattern.app.match.editor.ModeMapEditorSchemas;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.config.storage.MapStorageRegistration;
import com.cdp.codpattern.compat.fpsmatch.data.CodMapPersistence;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.mojang.logging.LogUtils;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/** Server-authoritative, read-only map management facade and force-end adapter. */
public final class MapManagementService {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<MinecraftServer, UUID> SERVER_SESSIONS = new WeakHashMap<>();
    private static final Map<BaseMap, UUID> MAP_IDENTITIES = new WeakHashMap<>();
    private static final int MAX_REVISION_FILES = 256;
    private static long summaryCalls;
    static long summaryCalls() { return summaryCalls; }
    private static final long MAX_REVISION_BYTES = 32L * 1024L * 1024L;

    private MapManagementService() { }

    public record ModeOption(String id, String displayNameKey) { }

    public record MapSummary(RoomId roomId, String modeNameKey, String status,
                             boolean canRename, boolean canDelete, String disabledReason) { }

    public record DeploymentCounts(String name, int initial, int dynamic) { }

    public record MapDetail(MapSummary summary, String dimensionId, String lifecycleStateKey,
                            BlockPos pos1, BlockPos pos2,
                            int sizeX, int sizeY, int sizeZ, Optional<SpawnPointData> endPoint,
                            boolean endPointSupported, UUID generation, String revision, List<DeploymentCounts> teams) {
        public MapDetail { teams = List.copyOf(teams); }

        public MapDetail(MapSummary summary, String dimensionId, String lifecycleStateKey, BlockPos pos1, BlockPos pos2,
                         int sizeX, int sizeY, int sizeZ, Optional<SpawnPointData> endPoint,
                         boolean endPointSupported, UUID generation, String revision) {
            this(summary, dimensionId, lifecycleStateKey, pos1, pos2, sizeX, sizeY, sizeZ, endPoint,
                    endPointSupported, generation, revision, List.of());
        }
    }

    public record ListResult(List<MapSummary> maps, List<String> errors) {
        public ListResult { maps = List.copyOf(maps); errors = List.copyOf(errors); }
    }

    private static synchronized UUID sessionId(MinecraftServer server) {
        return SERVER_SESSIONS.computeIfAbsent(server, ignored -> UUID.randomUUID());
    }

    private static synchronized UUID mapIdentity(BaseMap map) {
        return MAP_IDENTITIES.computeIfAbsent(map, ignored -> UUID.randomUUID());
    }

    /** Retire confirmations when a deletion is cancelled/completed, even if the definition is unchanged. */
    static synchronized void invalidateRevision(BaseMap map) {
        if (map != null) MAP_IDENTITIES.put(map, UUID.randomUUID());
    }

    private static void onServerThread(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        if (!server.isSameThread()) throw new IllegalStateException("Map management requires server thread");
    }

    public static List<ModeOption> modes(MinecraftServer server) {
        return modes(server, ignored -> true);
    }

    public static List<ModeOption> modes(MinecraftServer server, Predicate<String> visible) {
        onServerThread(server);
        if (!FPSMCore.initialized()) return List.of();
        FPSMCore core = FPSMCore.getInstance();
        List<ModeOption> options = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (GameModeRuntimeProvider provider : GameModeRuntimeRegistry.providers()) {
            try {
                String id = GameModeRegistry.canonicalize(provider.gameType());
                if (visible.test(id) && seen.add(id) && core.checkGameType(id)) {
                    options.add(new ModeOption(id, GameModeRegistry.getOrDefault(id).displayNameKey()));
                }
            } catch (RuntimeException | LinkageError failure) {
                LOGGER.warn("Cannot inspect a registered mode", failure);
            }
        }
        options.sort(Comparator.comparing(ModeOption::id));
        return List.copyOf(options);
    }

    public static List<MapSummary> list(MinecraftServer server) {
        return listWithErrors(server).maps();
    }

    public static ListResult listWithErrors(MinecraftServer server) {
        return listWithErrors(server, ignored -> true);
    }

    /** Apply source restrictions before invoking providers or counting errors, including pending deletions. */
    public static ListResult listWithErrors(MinecraftServer server, Predicate<String> visible) {
        onServerThread(server);
        if (!FPSMCore.initialized()) return new ListResult(List.of(), List.of());
        List<MapSummary> maps = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        FPSMCore core = FPSMCore.getInstance();
        for (GameModeRuntimeProvider provider : GameModeRuntimeRegistry.providers()) {
            String mode = null;
            boolean authorized = false;
            try {
                mode = GameModeRegistry.canonicalize(provider.gameType());
                authorized = visible.test(mode);
                if (!authorized || !core.checkGameType(mode)) continue;
                Set<String> seen = new HashSet<>();
                String currentMode = mode;
                try (var handles = provider.listRoomHandles()) {
                    handles.forEach(handle -> {
                        if (handle == null || handle.roomId() == null) {
                            errors.add("Mode " + currentMode + " returned an invalid room handle");
                            return;
                        }
                        RoomId id = handle.roomId();
                        if (!currentMode.equals(GameModeRegistry.canonicalize(id.gameType()))) {
                            errors.add("Mode provider returned a room with the wrong mode: " + id);
                            return;
                        }
                        Optional<BaseMap> found = core.getMapByTypeWithName(currentMode, id.mapName());
                        if (found.isEmpty()) {
                            errors.add("Mode " + currentMode + " returned an unregistered room " + id.mapName());
                            return;
                        }
                        if (!seen.add(id.mapName())) {
                            errors.add("Mode " + currentMode + " returned duplicate room " + id.mapName());
                            return;
                        }
                        found.ifPresent(map -> {
                            try { maps.add(summary(server, RoomId.of(currentMode, id.mapName()), map, handle)); }
                            catch (RuntimeException failure) {
                                LOGGER.warn("Cannot inspect registered map {}", id, failure);
                                errors.add("Cannot inspect " + id);
                            }
                        });
                    });
                }
                for (BaseMap registered : core.getAllMaps().getOrDefault(mode, List.of())) {
                    if (!seen.contains(registered.getMapName())) {
                        errors.add("Registered map has no room handle: " + mode + "/" + registered.getMapName());
                    }
                }
            } catch (RuntimeException | LinkageError failure) {
                LOGGER.warn("Cannot list maps for mode {}", mode, failure);
                if (authorized) errors.add("Cannot list mode " + mode);
            }
        }
        for (RoomId pending : MapDeletionCoordinator.get(server).pendingRooms()) {
            if (visible.test(pending.gameType()) && maps.stream().noneMatch(row -> row.roomId().equals(pending)))
                MapDeletionCoordinator.get(server).unavailableDetail(pending).ifPresent(detail -> maps.add(detail.summary()));
        }
        maps.sort(Comparator.comparing((MapSummary value) -> value.roomId().gameType())
                .thenComparing(value -> value.roomId().mapName(), String.CASE_INSENSITIVE_ORDER));
        return new ListResult(maps, errors);
    }

    public static boolean isRegistered(MinecraftServer server, RoomId room) {
        onServerThread(server);
        if (room == null || !FPSMCore.initialized()) return false;
        String mode = GameModeRegistry.canonicalize(room.gameType());
        return GameModeRuntimeRegistry.find(mode).isPresent()
                && FPSMCore.getInstance().getMapByTypeWithName(mode, room.mapName()).isPresent();
    }

    public static Optional<MapDetail> detail(MinecraftServer server, RoomId room) {
        onServerThread(server);
        if (!FPSMCore.initialized() || room == null) return Optional.empty();
        String mode = GameModeRegistry.canonicalize(room.gameType());
        if (GameModeRuntimeRegistry.find(mode).isEmpty() || !FPSMCore.getInstance().checkGameType(mode)) {
            return MapDeletionCoordinator.get(server).unavailableDetail(room);
        }
        RoomId id = RoomId.of(mode, room.mapName());
        Optional<BaseMap> map = FPSMCore.getInstance().getMapByTypeWithName(mode, id.mapName());
        if (map.isEmpty()) return MapDeletionCoordinator.get(server).unavailableDetail(room);
        Optional<ModeRoomHandle> handle = GameModeRuntimeRegistry.find(mode).flatMap(provider -> provider.roomHandle(map.get()));
        if (handle.isEmpty() || !id.equals(handle.get().roomId())) return MapDeletionCoordinator.get(server).unavailableDetail(room);
        AreaData area = handle.get().summaryPort().mapArea();
        if (area == null) area = map.get().getMapArea();
        BlockPos one = area.pos1();
        BlockPos two = area.pos2();
        RoomTerminationService termination = RoomTerminationService.get(server);
        MapSummary row = summary(server, id, map.get(), handle.get());
        String managementRevision;
        try { managementRevision = revision(server, id, map.get()); }
        catch (RuntimeException | LinkageError failure) {
            LOGGER.warn("Map {} remains inspectable but its mutation revision is unavailable", id, failure);
            managementRevision = "";
            row = new MapSummary(id, row.modeNameKey(), row.status(), false, false,
                    row.disabledReason().equals("management_pending") ? "management_pending" : "storage_unavailable");
        }
        return Optional.of(new MapDetail(
                row,
                handle.get().summaryPort().dimensionId(), handle.get().summaryPort().lifecycleStateKey(), one, two,
                extent(one.getX(), two.getX()), extent(one.getY(), two.getY()), extent(one.getZ(), two.getZ()),
                configuredEndPoint(handle.get()), handle.get().summaryPort().supportsConfiguredEndPoint(),
                termination.generation(id), managementRevision, deploymentCounts(mode, map.get())
        ));
    }

    /** V2 detail only. The caller checks the management grant and negotiated descriptor before entry. */
    public static DeploymentSummary deploymentSummary(MinecraftServer server, RoomId room, String expectedRevision) {
        onServerThread(server);
        if (!FPSMCore.initialized() || FPSMCore.getInstance().getServer() != server || room == null
                || !GameModeRegistry.canonicalize(room.gameType()).equals(room.gameType()))
            throw new IllegalArgumentException("Invalid summary target");
        var source = ModeModules.catalog().deploymentProvider(room.gameType());
        if (source.isEmpty()) return new DeploymentSummary(List.of(), "unavailable");
        var map = FPSMCore.getInstance().getMapByTypeWithName(room.gameType(), room.mapName()).orElse(null);
        if (map == null || expectedRevision == null || expectedRevision.isBlank()
                || expectedRevision.equals("unsupported") || expectedRevision.equals("unpersisted"))
            return new DeploymentSummary(List.of(), "unavailable");
        try {
            if (!expectedRevision.equals(revision(server, room, map)))
                return new DeploymentSummary(List.of(), "stale");
            var provider = source.orElseThrow();
            var context = new DeploymentReader.Context(room, expectedRevision,
                    map.getServerLevel().dimension().location().toString(), map);
            var summary = provider.reader().summary(context);
            var seen = new HashSet<List<String>>();
            for (var row : summary.counts()) {
                var layer = provider.descriptor().layer(row.layer());
                if (!layer.keys().contains(row.scope()) || row.count() > layer.max()
                        || !seen.add(List.of(row.layer(), row.scope())))
                    throw new IllegalArgumentException("Invalid summary scope " + row.layer());
            }
            return summary;
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.warn("Cannot read deployment summary for {}", room, failure);
            return new DeploymentSummary(List.of(), "error");
        }
    }

    private static List<DeploymentCounts> deploymentCounts(String mode, BaseMap map) {
        if (!BuiltInGameModes.isFrontline(mode) && !BuiltInGameModes.isTeamDeathMatch(mode)) return List.of();
        boolean dynamic = ModeMapEditorSchemas.supportsSpawnPointLayer(mode, SpawnPointKind.DYNAMIC_CANDIDATE);
        var roster = map.getMapTeams();
        var result = new ArrayList<DeploymentCounts>();
        for (var definition : TeamRegistry.current().forMode(mode)) {
            roster.getTeamByName(definition.name()).ifPresent(team -> result.add(new DeploymentCounts(team.name,
                    team.getSpawnPointCount(SpawnPointKind.INITIAL),
                    dynamic ? team.getSpawnPointCount(SpawnPointKind.DYNAMIC_CANDIDATE) : -1)));
        }
        return result;
    }

    private static int extent(int a, int b) {
        return Math.addExact(Math.abs(Math.subtractExact(a, b)), 1);
    }

    private static MapSummary summary(MinecraftServer server, RoomId id, BaseMap map, ModeRoomHandle handle) {
        summaryCalls++;
        RoomTerminationService termination = RoomTerminationService.get(server);
        var progress = termination.progress(id);
        boolean players = !map.getMapTeams().getJoinedPlayersWithSpec().isEmpty();
        boolean processing = termination.executing(id);
        boolean pending = termination.blocked(id) || progress.onlinePending() > 0
                || progress.pendingEntities() > 0;
        boolean active = termination.valid(id, termination.generation(id));
        boolean occupied = players || termination.hasLease(id) || active;
        String status = processing ? "ending" : pending ? "recovery_pending"
                : handle.summaryPort().isRunning() ? "running" : occupied ? "occupied" : "idle";
        String reason = editBlockedReason(server, id, status, progress.offlinePending() > 0);
        boolean available = reason.isEmpty();
        var support = available ? MapMutationService.mutationSupport(server,id) : null;
        boolean canRename = support == MapMutationService.Support.AVAILABLE;
        // A missing map.json also fails canSubmit. Avoid a second lookup and a full
        // deployment-manifest path walk for this already unavailable definition.
        boolean canDelete = available ? canRename
                : !"source_missing".equals(reason) && MapDeletionCoordinator.get(server).canSubmit(id, map);
        if (available && !canRename) reason = support == MapMutationService.Support.ASSETS
                ? "managed_assets" : "mutation_unsupported";
        return new MapSummary(id, GameModeRegistry.getOrDefault(id.gameType()).displayNameKey(), status,
                canRename, canDelete, reason);
    }

    /** Shared availability guard; independent of rename/delete provider capabilities. */
    public static String editBlockedReason(MinecraftServer server, RoomId id, String status, boolean offlinePending) {
        String reason = "";
        if (MapDeletionCoordinator.get(server).blocksEdits(id)) reason = "deletion_pending";
        else if (ServerMapStorage.get(server).managementUnavailable(id.gameType())) reason = "management_pending";
        else if (!"idle".equals(status)) reason = status;
        else if (offlinePending || modeResourcesPending(server, id)) reason = "recovery_pending";
        else if (ServerMapStorage.get(server).blocked(id.gameType())) reason = "storage_unavailable";
        else if (ModeMapPersistenceRegistry.find(id.gameType()).isEmpty()) reason = "persistence_unavailable";
        else {
            try {
                MapStorageRegistration registration = ServerMapStorage.get(server).migration().registration(id.gameType());
                Path file = ServerMapStorage.get(server).paths().map(registration.directory(), id.mapName()).resolve("map.json");
                if (!Files.isRegularFile(file)) reason = "source_missing";
            } catch (RuntimeException failure) {
                reason = "storage_unavailable";
            }
        }
        return reason;
    }

    private static boolean modeResourcesPending(MinecraftServer server, RoomId room) {
        try {
            return ModeMapPersistenceRegistry.find(room.gameType()).filter(ModeMapMutationProvider.class::isInstance)
                    .map(ModeMapMutationProvider.class::cast).map(provider -> provider.hasPendingResources(server, room)).orElse(false);
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.warn("Cannot verify mode-owned cleanup for {}", room, failure);
            return true;
        }
    }

    private static Optional<SpawnPointData> configuredEndPoint(ModeRoomHandle handle) {
        return handle.summaryPort().configuredEndPoint();
    }

    /** A session-bound content revision; validates persisted definition and mode-owned rules. */
    public static String revision(MinecraftServer server, RoomId room) {
        onServerThread(server);
        if (!FPSMCore.initialized() || room == null) throw new IllegalArgumentException("Unknown room");
        BaseMap map = FPSMCore.getInstance().getMapByTypeWithName(room.gameType(), room.mapName())
                .orElseThrow(() -> new IllegalArgumentException("Unknown room " + room));
        return revision(server, room, map);
    }

    /**
     * A refreshed revision can describe a stale live instance and an externally changed document.
     * Merge only registered extensions and historical defaults, then verify native semantics before
     * an identity or end-point operation is allowed to replace the source.
     */
    static Optional<JsonObject> unchangedDefinition(MapStorageRegistration registration, RoomId room, BaseMap map,
                                                    JsonObject previous, JsonObject captured) {
        try {
            var prepared = registration.prepareDefinition(room.mapName(), previous.deepCopy(), captured);
            var manager = FPSMCore.getInstance().getFPSMDataManager();
            if (manager.sameMapDefinition(room.gameType(), previous, prepared)) return Optional.of(prepared);
            // Only built-in V1 has deferred team edits. Check the disk against the last confirmed
            // team baseline and compare every other native field against the current instance.
            if (!CodMapPersistence.unchangedTeams(map, previous)) return Optional.empty();
            var baseline = prepared.deepCopy();
            baseline.add("teams", previous.get("teams"));
            return manager.sameMapDefinition(room.gameType(), previous, baseline)
                    ? Optional.of(prepared) : Optional.empty();
        } catch (IllegalArgumentException | IllegalStateException conflict) {
            LOGGER.warn("Cannot reconcile map definition for {}", room, conflict);
            return Optional.empty();
        }
    }

    private static String revision(MinecraftServer server, RoomId room, BaseMap map) {
        return revision(server, room, map, true);
    }

    static String definitionRevision(MinecraftServer server, RoomId room, BaseMap map) {
        return revision(server, room, map, false);
    }

    private static String revision(MinecraftServer server, RoomId room, BaseMap map, boolean includeSession) {
        try {
            MapStorageRegistration registration;
            try { registration = ServerMapStorage.get(server).migration().registration(room.gameType()); }
            catch (IllegalArgumentException unsupported) { return "unsupported"; }
            Path root = ServerMapStorage.get(server).paths().map(registration.directory(), room.mapName());
            StorageFiles.checkPath(root);
            if (!Files.isRegularFile(root.resolve("map.json"))) return "unpersisted";
            List<Path> files = new ArrayList<>();
            // Reuse attributes from the walk, but still recheck every path at open time.
            int[] entries = {0};
            try (var tree = Files.find(root, Integer.MAX_VALUE, (path, attributes) -> {
                if (++entries[0] > 512) throw new IllegalStateException("Map has too many entries to inspect");
                if (attributes.isSymbolicLink()) throw new IllegalStateException("Unsafe map entry " + path);
                return attributes.isRegularFile();
            })) {
                tree.limit(MAX_REVISION_FILES + 1L).forEach(files::add);
                if (files.size() > MAX_REVISION_FILES) throw new IllegalStateException("Map has too many files to inspect");
            }
            files.sort(Comparator.naturalOrder());
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            if (includeSession) {
                digest.update(sessionId(server).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                digest.update(mapIdentity(map).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            ModeMapPersistenceRegistry.find(room.gameType()).filter(ModeMapMutationProvider.class::isInstance)
                    .map(ModeMapMutationProvider.class::cast).ifPresent(provider -> digest.update(
                            provider.captureDefinition(map).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            if (map instanceof com.cdp.codpattern.app.match.ModeRoomBackedMap backed) {
                backed.roomHandle().mapEditPort().flatMap(port -> port.objectFeature(
                        com.cdp.codpattern.app.match.editor.ModeMapEditorSchemas.MATCH_END_TELEPORT)).ifPresent(point ->
                        digest.update(point.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            }
            // The revision format stays path || raw SHA-256. Count bytes actually read,
            // including a file that grows after enumeration. Never cache across transactions.
            MessageDigest content = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            long remaining = MAX_REVISION_BYTES;
            for (Path file : files) {
                StorageFiles.checkPath(file);
                try (var stream = Files.newInputStream(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    int length;
                    while ((length = stream.read(buffer)) >= 0) {
                        if ((remaining -= length) < 0) throw new IllegalStateException("Map files are too large");
                        content.update(buffer,0,length);
                    }
                }
                digest.update(root.relativize(file).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                digest.update(content.digest());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException("Cannot inspect map revision " + room, failure);
        }
    }

    public static ForceEndCoordinator.Report forceEnd(CommandSourceStack source, RoomId room, UUID expectedGeneration) {
        Objects.requireNonNull(source, "source");
        return RoomTerminationService.get(source.getServer()).forceEnd(source, room, expectedGeneration);
    }
}
