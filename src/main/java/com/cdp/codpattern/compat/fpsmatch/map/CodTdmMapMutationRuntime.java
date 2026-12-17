package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.tdm.model.CodTdmTeamPersistenceSnapshot;
import com.phasetranscrystal.fpsmatch.core.data.TeamSpawnProfile;
import com.phasetranscrystal.fpsmatch.core.map.BaseTeam;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

final class CodTdmMapMutationRuntime {
    private final BiConsumer<String, ServerPlayer> joinTeamAction;
    private final Consumer<ServerPlayer> joinSpectatorAction;
    private final Runnable syncToClientAction;
    private final Consumer<CodTdmTeamPersistenceSnapshot> rememberInactiveTeam;
    private final Function<String, Optional<BaseTeam>> findTeamByNameAction;

    CodTdmMapMutationRuntime(
            BiConsumer<String, ServerPlayer> joinTeamAction,
            Consumer<ServerPlayer> joinSpectatorAction,
            Runnable syncToClientAction,
            Consumer<CodTdmTeamPersistenceSnapshot> rememberInactiveTeam,
            Function<String, Optional<BaseTeam>> findTeamByNameAction
    ) {
        this.joinTeamAction = joinTeamAction;
        this.joinSpectatorAction = joinSpectatorAction;
        this.syncToClientAction = syncToClientAction;
        this.rememberInactiveTeam = rememberInactiveTeam;
        this.findTeamByNameAction = findTeamByNameAction;
    }

    void joinTeam(String teamName, ServerPlayer player) {
        joinTeamAction.accept(teamName, player);
    }

    void joinSpectator(ServerPlayer player) {
        joinSpectatorAction.accept(player);
    }

    void syncToClient() {
        syncToClientAction.run();
    }

    void applyTeamSpawnProfile(String teamName, int playerLimit, TeamSpawnProfile spawnProfile) {
        findTeamByNameAction.apply(teamName).ifPresentOrElse(
                team -> team.restoreSettings(playerLimit, spawnProfile),
                () -> rememberInactiveTeam.accept(new CodTdmTeamPersistenceSnapshot(teamName, playerLimit, spawnProfile)));
    }
}
