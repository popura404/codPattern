package com.phasetranscrystal.fpsmatch.common.service;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentCreationJournal;
import com.cdp.codpattern.app.match.management.EndTeleportService;
import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.management.MapMutationResources;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.config.storage.MapDefaultsStore;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.mojang.datafixers.util.Function3;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

public final class MapCreationService {
    private static final MapCreationService INSTANCE = new MapCreationService();

    public static MapCreationService instance() {
        return INSTANCE;
    }

    private MapCreationService() {
    }

    public Result createMap(ServerPlayer player, CreateRequest request) {
        CreateRequest resolved = request == null
                ? new CreateRequest("", "", null, null)
                : request;
        return createMap(player, resolved.selectedType(), resolved.draftMapName(), resolved.pos1(), resolved.pos2());
    }

    public Result createMap(ServerPlayer player, String selectedType, String draftMapName, BlockPos pos1, BlockPos pos2) {
        return createMap(player, selectedType, draftMapName, pos1, pos2, null);
    }

    public Result createMap(ServerPlayer player, String selectedType, String draftMapName, BlockPos pos1, BlockPos pos2,
                            DeploymentCreationJournal intent) {
        if (player == null || !player.server.isSameThread() || !player.isAlive()
                || !com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper.hasAdminAccess(player))
            return Result.failure("denied", "screen.codpattern.deploy.denied");
        String type = GameModeRegistry.canonicalize(selectedType);
        FPSMCore core = FPSMCore.getInstance();
        if (!core.checkGameType(type)) {
            return Result.failure("invalid_type", "message.fpsm.map_creator_tool.invalid_type");
        }

        String mapName = draftMapName == null ? "" : draftMapName.trim();
        var catalog = ModeModules.catalog();
        if (catalog.deploymentProvider(type).filter(p -> p.descriptor().create()).isEmpty())
            return Result.failure("unsupported", "screen.codpattern.deploy.unsupported");
        boolean extended = catalog.deployment(type).isEmpty();
        if (extended && (intent == null || !intent.authorizes(player, type, mapName)))
            return Result.failure("denied", "screen.codpattern.deploy.denied");
        if (mapName.isEmpty()) {
            return Result.failure("invalid_name", "message.fpsm.map_creator_tool.invalid_name");
        }

        var storage = ServerMapStorage.get(player.server);
        try {
            storage.requireCreate(type, mapName);
        } catch (RuntimeException e) {
            return Result.failure("storage_locked", "message.codpattern.storage.locked");
        }
        Optional<AreaData> area = createArea(pos1, pos2);
        if (area.isEmpty()) {
            return Result.failure("invalid_area", "message.fpsm.map_creator_tool.invalid_area");
        }

        if (core.isRegistered(type, mapName)) {
            return Result.failure("duplicate_map", "message.fpsm.map_creator_tool.duplicate_map", mapName);
        }

        Function3<ServerLevel, String, AreaData, BaseMap> factory = core.getPreBuildGame(type);
        if (factory == null) {
            return Result.failure("invalid_type", "message.fpsm.map_creator_tool.invalid_type");
        }

        var registration = storage.migration().registration(type);
        Path destination = storage.paths().map(registration.directory(), mapName);
        var acquired = new HashSet<String>();
        BaseMap newMap = null;
        boolean claimed = false;
        boolean ownInstance = false;
        try {
            // Claim exactly one empty directory. Never archive a pre-existing or concurrently created map.
            StorageFiles.checkPath(destination);
            Files.createDirectories(destination.getParent());
            Files.createDirectory(destination);
            claimed = true;
            if (intent != null) intent.claim(destination);
            try (var ignored = MapMutationResources.track(name -> {
                if (intent != null) intent.team(name);
                acquired.add(name);
            })) {
                newMap = factory.apply(player.serverLevel(), mapName, area.get());
            }
            if (newMap.getServerLevel() != player.serverLevel() || !type.equals(newMap.getGameType())
                    || core.isRegistered(newMap) || !mapName.equals(newMap.getMapName()) || !area.get().equals(newMap.getMapArea()))
                throw new IllegalStateException("Factory returned a different map");
            ownInstance = true;
            if (extended && !intent.authorizes(player, type, mapName))
                throw new IllegalStateException("Creation grant expired during construction");
            EndTeleportService.registerAndSaveNew(player.server, newMap);
            String revision = "";
            if (ModeMapPersistenceRegistry.find(type).orElseThrow() instanceof ModeMapMutationProvider provider) {
                var file = destination.resolve("map.json");
                StorageFiles.checkPath(file);
                var actual = registration.readDefinition(Files.readString(file));
                var expected = registration.prepareDefinition(mapName, null, provider.captureDefinition(newMap));
                if (!MapDefinitionComparison.compare(expected, actual).matches())
                    throw new IllegalStateException("New map definition mismatch");
                if (extended && !intent.authorizes(player, type, mapName))
                    throw new IllegalStateException("Creation grant expired during publication");
                if (intent != null) intent.seal(destination);
                revision = MapManagementService.revision(player.server, RoomId.of(type, mapName));
                if (revision.isBlank() || revision.equals("unsupported") || revision.equals("unpersisted"))
                    throw new IllegalStateException("New map has no durable revision");
            }
            return new Result(true, "ok", type, mapName, newMap, "commands.fpsm.create.success", List.of(mapName), revision);
        } catch (Exception | LinkageError e) {
            com.mojang.logging.LogUtils.getLogger().error("Failed to create map {}/{}", type, mapName, e);
            try {
                if (ownInstance) {
                    if (core.isRegistered(newMap)) core.unregisterMap(newMap);
                    newMap.getMapTeams().retireCreatedScoreboardTeams();
                } else {
                    // A constructor may fail after acquiring its spectator or some participating teams.
                    var scoreboard = player.serverLevel().getScoreboard();
                    for (String name : acquired) {
                        var team = scoreboard.getPlayerTeam(name);
                        if (team == null) continue;
                        if (!team.getPlayers().isEmpty()) throw new IllegalStateException("New team unexpectedly in use");
                        scoreboard.removePlayerTeam(team);
                    }
                }
                if (claimed && intent == null) storage.abandonCreation(type, mapName);
                if (claimed && intent != null) intent.quarantine(destination);
                if (claimed && !Files.notExists(destination, LinkOption.NOFOLLOW_LINKS))
                    throw new IllegalStateException("Failed creation remains in the active map directory");
            } catch (java.io.IOException | RuntimeException | LinkageError rollback) {
                storage.blockManagement(type);
                com.mojang.logging.LogUtils.getLogger().error("Cannot confirm map creation rollback {}/{}", type, mapName, rollback);
                return Result.failure("recovery_required", "message.codpattern.storage.locked");
            }
            if (e instanceof MapDefaultsStore.Unavailable)
                return Result.failure("defaults_unavailable", "screen.codpattern.end_teleport.defaults_unavailable");
            return Result.failure("save_failed_rolled_back", "message.codpattern.map.create_save_failed_rollback", type, mapName);
        }
    }

    private Optional<AreaData> createArea(BlockPos pos1, BlockPos pos2) {
        if (pos1 == null || pos2 == null) {
            return Optional.empty();
        }
        return Optional.of(new AreaData(pos1, pos2));
    }

    public record Result(
            boolean success,
            String code,
            String type,
            String mapName,
            BaseMap map,
            String messageKey,
            List<String> arguments,
            String revision
    ) {
        public Result(boolean success, String code, String type, String mapName, BaseMap map, String messageKey, List<String> arguments) {
            this(success, code, type, mapName, map, messageKey, arguments, "");
        }

        public static Result success(String type, String mapName, BaseMap map, String messageKey, String... args) {
            return new Result(true, "ok", type, mapName, map, messageKey, List.of(args));
        }

        public static Result failure(String code, String messageKey, String... args) {
            return new Result(false, code, "", "", null, messageKey, List.of(args));
        }
    }

    public record CreateRequest(
            String selectedType,
            String draftMapName,
            BlockPos pos1,
            BlockPos pos2
    ) {
        public CreateRequest {
            selectedType = selectedType == null ? "" : selectedType.trim();
            draftMapName = draftMapName == null ? "" : draftMapName;
        }
    }
}
