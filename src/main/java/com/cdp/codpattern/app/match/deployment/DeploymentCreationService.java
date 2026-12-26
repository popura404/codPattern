package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.management.MapMutationService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import com.phasetranscrystal.fpsmatch.common.service.MapCreationService;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.UUID;

/** The session dispatcher verifies the grant. Recheck all mutable world facts before invoking the creation factory. */
public final class DeploymentCreationService {
    private DeploymentCreationService() { }

    public static DeploymentResult create(ServerPlayer player, DeploymentCreation request) {
        return create(player, request, null, null);
    }

    static DeploymentResult createExtended(ServerPlayer player, DeploymentCreation request, UUID operation, String digest) {
        if (operation == null || digest == null || !digest.matches("[0-9a-f]{64}")) return DeploymentResult.fail("invalid_target");
        return create(player, request, operation, digest);
    }

    static DeploymentResult status(ServerPlayer player, RoomId room, UUID operation, String digest) {
        if (player == null || !player.server.isSameThread() || room == null || operation == null
                || !DeploymentSources.allows(DeploymentSessionService.find(player), room.gameType(), Access.CREATE))
            return DeploymentResult.fail("denied");
        try {
            return DeploymentCreationJournal.status(player, room, operation, digest);
        } catch (IOException | RuntimeException failure) {
            LogUtils.getLogger().error("Cannot inspect map creation result {}", operation, failure);
            return DeploymentResult.fail("recovery_required");
        }
    }

    private static DeploymentResult create(ServerPlayer player, DeploymentCreation request, UUID operation, String digest) {
        if (player == null || !player.server.isSameThread() || !player.isAlive() || !ToolAccessHelper.hasAdminAccess(player))
            return DeploymentResult.fail("denied");
        if (request == null) return DeploymentResult.fail("incomplete");
        String mode = GameModeRegistry.canonicalize(request.mode());
        if (operation == null && !BuiltInGameModes.FRONTLINE.equals(mode) && !BuiltInGameModes.TEAM_DEATHMATCH.equals(mode))
            return DeploymentResult.fail("unsupported");
        if (operation != null && (!mode.equals(request.mode()) || !DeploymentSources.allows(
                DeploymentSessionService.find(player), mode, Access.CREATE))) return DeploymentResult.fail("denied");
        var input = new DeploymentCreation(mode, request.name(), request.first(), request.second(), request.minY(), request.maxY());
        String error = input.validate();
        if (!error.isEmpty()) return DeploymentResult.fail(error);
        var room = RoomId.of(mode, input.name());
        if (operation != null) {
            var old = status(player, room, operation, digest);
            if (!"unknown_result".equals(old.error())) return old;
        }
        var level = player.serverLevel();
        var a = input.a();
        var b = input.b();
        if (!level.isInWorldBounds(a) || !level.isInWorldBounds(b)
                || !level.getWorldBorder().isWithinBounds(a) || !level.getWorldBorder().isWithinBounds(b))
            return DeploymentResult.fail("border");
        error = DeploymentPicking.verify(player, input.first(), false);
        if (error.isEmpty()) error = DeploymentPicking.verify(player, input.second(), false);
        if (!error.isEmpty()) return DeploymentResult.fail(error);
        DeploymentCreationJournal intent = null;
        try {
            if (MapMutationService.destinationOccupied(player.server, room)) return DeploymentResult.fail("duplicate_map");
            if (operation != null) {
                var storage = ServerMapStorage.get(player.server);
                if (ModeModules.catalog().definitions().stream().anyMatch(d -> storage.managementReserved(d.gameType())))
                    return DeploymentResult.fail("storage_locked");
                storage.requireCreate(mode, room.mapName());
                if (!(ModeMapPersistenceRegistry.find(mode).orElse(null) instanceof ModeMapMutationProvider provider)
                        || provider.hasPendingResources(player.server, room)) return DeploymentResult.fail("storage_locked");
                intent = DeploymentCreationJournal.begin(player, room, operation, digest);
            }
        } catch (IOException | RuntimeException failure) {
            LogUtils.getLogger().warn("Cannot inspect deployment destination {}", room, failure);
            return DeploymentResult.fail("storage_locked");
        }
        try {
            var created = MapCreationService.instance().createMap(player, mode, room.mapName(), a, b, intent);
            var result = created.success() ? new DeploymentResult(room, created.revision(), "")
                    : DeploymentResult.fail(switch (created.code()) {
                        case "duplicate_map", "storage_locked", "defaults_unavailable", "recovery_required" -> created.code();
                        default -> "create_failed";
                    });
            if (intent != null && !"recovery_required".equals(result.error())) intent.finish(result);
            return result;
        } catch (IOException | RuntimeException | LinkageError failure) {
            ServerMapStorage.get(player.server).blockManagement(mode);
            LogUtils.getLogger().error("Unconfirmed map creation {} for {}", operation, room, failure);
            return DeploymentResult.fail("recovery_required");
        }
    }
}
