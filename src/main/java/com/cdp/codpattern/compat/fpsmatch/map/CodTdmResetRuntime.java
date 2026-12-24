package com.cdp.codpattern.compat.fpsmatch.map;

import com.phasetranscrystal.fpsmatch.core.map.BaseTeam;

import java.util.function.Supplier;

final class CodTdmResetRuntime {
    private final CodTdmMatchRuntimeState matchState;
    private final CodTdmPlayerRuntimeState playerState;
    private final CodTdmVoteRuntime voteRuntime;
    private final Supplier<Iterable<BaseTeam>> teamsSupplier;
    private final Runnable removeOfflinePlayersAction;

    CodTdmResetRuntime(
            CodTdmMatchRuntimeState matchState,
            CodTdmPlayerRuntimeState playerState,
            CodTdmVoteRuntime voteRuntime,
            Supplier<Iterable<BaseTeam>> teamsSupplier,
            Runnable removeOfflinePlayersAction
    ) {
        this.matchState = matchState;
        this.playerState = playerState;
        this.voteRuntime = voteRuntime;
        this.teamsSupplier = teamsSupplier;
        this.removeOfflinePlayersAction = removeOfflinePlayersAction;
    }

    void resetGameState() {
        // The termination coordinator arms offline recovery before it invokes mode cleanup.
        removeOfflinePlayersAction.run();
        matchState.resetCoreState();
        playerState.clearAll();
        voteRuntime.clearAll();

        for (BaseTeam team : teamsSupplier.get()) {
            matchState.putTeamScore(team.name, 0);
        }
    }
}
