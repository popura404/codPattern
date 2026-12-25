package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.management.MapMutationService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import com.phasetranscrystal.fpsmatch.common.service.MapCreationService;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;

/** The session dispatcher verifies the grant. Recheck all mutable world facts before invoking the creation factory. */
public final class DeploymentCreationService {
    private DeploymentCreationService() { }

    public static DeploymentResult create(ServerPlayer player, DeploymentCreation request) {
        if (player == null || !player.server.isSameThread() || !player.isAlive() || !ToolAccessHelper.hasAdminAccess(player))
            return DeploymentResult.fail("denied");
        if (request == null) return DeploymentResult.fail("incomplete");
        String mode = GameModeRegistry.canonicalize(request.mode());
        if (!BuiltInGameModes.FRONTLINE.equals(mode) && !BuiltInGameModes.TEAM_DEATHMATCH.equals(mode))
            return DeploymentResult.fail("unsupported");
        var input = new DeploymentCreation(mode, request.name(), request.first(), request.second(), request.minY(), request.maxY());
        String error = input.validate();
        if (!error.isEmpty()) return DeploymentResult.fail(error);
        var level = player.serverLevel();
        var a = input.a();
        var b = input.b();
        if (!level.isInWorldBounds(a) || !level.isInWorldBounds(b)
                || !level.getWorldBorder().isWithinBounds(a) || !level.getWorldBorder().isWithinBounds(b))
            return DeploymentResult.fail("border");
        error = DeploymentPicking.verify(player, input.first(), false);
        if (error.isEmpty()) error = DeploymentPicking.verify(player, input.second(), false);
        if (!error.isEmpty()) return DeploymentResult.fail(error);
        var room = RoomId.of(mode, input.name());
        try {
            if (MapMutationService.destinationOccupied(player.server, room)) return DeploymentResult.fail("duplicate_map");
        } catch (IOException | RuntimeException failure) {
            LogUtils.getLogger().warn("Cannot inspect deployment destination {}", room, failure);
            return DeploymentResult.fail("storage_locked");
        }
        var created = MapCreationService.instance().createMap(player, mode, room.mapName(), a, b);
        if (created.success()) return new DeploymentResult(room, created.revision(), "");
        return DeploymentResult.fail(switch (created.code()) {
            case "duplicate_map", "storage_locked", "defaults_unavailable", "recovery_required" -> created.code();
            default -> "create_failed";
        });
    }
}
