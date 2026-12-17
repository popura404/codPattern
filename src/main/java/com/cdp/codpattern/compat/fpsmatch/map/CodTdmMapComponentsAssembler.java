package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.teammatch.TeamMatchPolicy;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.Consumer;
import java.util.function.Supplier;

final class CodTdmMapComponentsAssembler {
    private CodTdmMapComponentsAssembler() {
    }

    static CodTdmMapComposition.Components compose(
            TeamMatchPolicy policy,
            CodTdmMap map,
            CodTdmPlayerRuntimeState playerState,
            CodTdmMatchRuntimeState matchState,
            CodTdmRespawnRuntime respawnRuntime,
            CodTdmEndTeleportRuntime endTeleportRuntime,
            Supplier<String> mapNameSupplier,
            Consumer<ServerPlayer> leaveFromBaseMapAction
    ) {
        return CodTdmMapComposition.compose(
                playerState,
                matchState,
                mapNameSupplier,
                map::clearPlayerInventory,
                leaveFromBaseMapAction,
                respawnRuntime::scheduleRespawn,
                endTeleportRuntime::hasMatchEndTeleportPoint,
                endTeleportRuntime::teleportPlayerToMatchEndPoint,
                new CodTdmMapPortAdapter(map),
                map::startGame,
                map::openStartVote,
                map::victory,
                map::resetGame,
                policy::resolveMatchRecordDirectory
        );
    }
}
