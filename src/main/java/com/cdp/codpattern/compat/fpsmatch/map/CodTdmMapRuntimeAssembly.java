package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.management.MapMutationResources;
import com.cdp.codpattern.app.teammatch.TeamMatchPolicy;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.app.tdm.port.CodTdmActionPort;
import com.cdp.codpattern.app.tdm.port.CodTdmReadPort;
import com.phasetranscrystal.fpsmatch.core.map.BaseTeam;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.Team;

import java.util.function.Consumer;
import java.util.function.Supplier;

final class CodTdmMapRuntimeAssembly {
    private CodTdmMapRuntimeAssembly() {
    }

    record BootstrapResult(
            CodTdmKitsRuntime kitsRuntime,
            CodTdmMapLifecycleRuntime lifecycleRuntime,
            CodTdmActionPort actionPort,
            CodTdmReadPort readPort
    ) {
    }

    static BootstrapResult bootstrap(
            TeamMatchPolicy policy,
            CodTdmMap map,
            Consumer<ServerPlayer> leaveFromBaseMapAction,
            Supplier<String> mapNameSupplier,
            Runnable markStartedAction,
            Runnable markStoppedAction
    ) {
        CodTdmMatchRuntimeState matchState = new CodTdmMatchRuntimeState(TeamRegistry.current().rules(policy.gameType()));
        CodTdmPlayerRuntimeState playerState = new CodTdmPlayerRuntimeState();
        CodTdmMapSetupState mapSetupState = new CodTdmMapSetupState();
        CodTdmKitsRuntime kitsRuntime = new CodTdmKitsRuntime(mapSetupState, () -> map.getMapTeams().getTeams());
        CodTdmEndTeleportRuntime endTeleportRuntime = new CodTdmEndTeleportRuntime(mapSetupState, map::teleportToPoint);
        CodTdmRespawnRuntime respawnRuntime = new CodTdmRespawnRuntime(
                playerState,
                map::getServerLevel,
                player -> map.checkGameHasPlayer(player)
                        && RoomTerminationService.get(player.server).activeMember(map, player.getUUID()),
                map::teleportPlayerToReSpawnPoint,
                map::givePlayerKits,
                () -> Math.max(1, policy.configuration().respawnDelayTicks()),
                () -> Math.max(0, policy.configuration().invincibilityTicks())
        );
        CodTdmMapAssemblyOutput assemblyResult = assemble(
                policy,
                map,
                playerState,
                matchState,
                respawnRuntime,
                endTeleportRuntime,
                leaveFromBaseMapAction,
                mapNameSupplier,
                markStartedAction,
                markStoppedAction
        );
        return new BootstrapResult(
                kitsRuntime,
                assemblyResult.lifecycleRuntime(),
                assemblyResult.actionPort(),
                assemblyResult.readPort()
        );
    }

    private static CodTdmMapAssemblyOutput assemble(
            TeamMatchPolicy policy,
            CodTdmMap map,
            CodTdmPlayerRuntimeState playerState,
            CodTdmMatchRuntimeState matchState,
            CodTdmRespawnRuntime respawnRuntime,
            CodTdmEndTeleportRuntime endTeleportRuntime,
            Consumer<ServerPlayer> leaveFromBaseMapAction,
            Supplier<String> mapNameSupplier,
            Runnable markStartedAction,
            Runnable markStoppedAction
    ) {
        CodTdmMapComposition.Components components = CodTdmMapComponentsAssembler.compose(
                policy,
                map,
                playerState,
                matchState,
                respawnRuntime,
                endTeleportRuntime,
                mapNameSupplier,
                leaveFromBaseMapAction
        );
        CodTdmMapRuntimeBundleBuilder.RuntimeBundle runtimeBundle = CodTdmMapRuntimeBundleBuilder.build(
                map,
                playerState,
                matchState,
                respawnRuntime,
                components
        );
        for (BaseTeam team : map.getMapTeams().createRegisteredTeams()) {
            if (!MapMutationResources.borrowingScoreboardTeams()) applyDefaultNameTagRule(team);
            matchState.putTeamScore(team.name, 0);
        }
        return CodTdmMapAssemblyOutputBuilder.build(
                policy,
                map,
                matchState,
                respawnRuntime,
                endTeleportRuntime,
                runtimeBundle,
                mapNameSupplier,
                markStartedAction,
                markStoppedAction
        );
    }

    private static void applyDefaultNameTagRule(BaseTeam team) {
        if (team == null || team.getPlayerTeam() == null) {
            return;
        }
        // Hide nametags from enemy team while preserving teammate visibility.
        team.getPlayerTeam().setNameTagVisibility(Team.Visibility.HIDE_FOR_OTHER_TEAMS);
    }
}
