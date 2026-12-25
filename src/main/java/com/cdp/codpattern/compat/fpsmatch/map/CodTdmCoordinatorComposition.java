package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.match.model.MinimapArea;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.tdm.model.TdmGamePhase;
import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.app.tdm.service.TeamPlayerSnapshotService;
import com.cdp.codpattern.app.tdm.service.VoteService;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

final class CodTdmCoordinatorComposition {
    private CodTdmCoordinatorComposition() {
    }

    record CoordinatorsBundle(
            CodTdmVoteCoordinator voteCoordinator,
            CodTdmTeamMembershipCoordinator teamMembershipCoordinator,
            CodTdmRoundLifecycleCoordinator roundLifecycleCoordinator,
            CodTdmClientSyncCoordinator clientSyncCoordinator
    ) {
    }

    interface MapPort {
        boolean hasMembers();

        boolean containsJoinedPlayer(UUID playerId);

        void syncToClient();

        List<TeamRules.TeamSnapshot> teamBalanceSnapshots();

        boolean hasTeam(String teamName);

        boolean isTeamFull(String teamName);

        Optional<String> findTeamNameByPlayer(ServerPlayer player);

        void joinTeam(String teamName, ServerPlayer player);

        void clearDepartureInventory(ServerPlayer player);

        boolean expireDisconnectedMember(UUID playerId);

        String gameType();

        ServerLevel serverLevel();

        AreaData mapArea();

        List<ServerPlayer> joinedPlayers();

        List<ServerPlayer> spectatorPlayers();

        List<String> randomizeAllTeamSpawnsAndCollectMissingTeams();

        boolean teleportPlayerToRoundStartPoint(ServerPlayer player);

        void givePlayerKits(ServerPlayer player);

        void givePlayerKitsSilently(ServerPlayer player);

        List<TeamPlayerSnapshotService.TeamRoster> teamRosters();
    }

    static CoordinatorsBundle create(
            MapPort mapPort,
            CodTdmPlayerRuntimeState playerState,
            CodTdmMatchRuntimeState matchState,
            VoteService voteService,
            Supplier<String> mapNameSupplier,
            Consumer<ServerPlayer> scheduleRespawnAction,
            Consumer<ServerPlayer> clearPlayerInventoryAction,
            Consumer<ServerPlayer> leaveFromBaseMapAction,
            BooleanSupplier hasMatchEndTeleportPointSupplier,
            Function<ServerPlayer, Boolean> teleportToMatchEndPointAction,
            Runnable resetGameAction
    ) {
        CodTdmVoteCoordinator voteCoordinator = new CodTdmVoteCoordinator(
                playerState.readyStates(),
                voteService,
                matchState::phase,
                mapPort::containsJoinedPlayer,
                mapPort::syncToClient
        );
        CodTdmTeamSwitchBalanceChecker teamSwitchBalanceChecker =
                (currentTeam, targetTeam, maxTeamDiff) -> matchState.rules.canSwitch(
                        List.copyOf(mapPort.teamBalanceSnapshots()),
                        currentTeam,
                        targetTeam,
                        maxTeamDiff
                );

        CodTdmTeamMembershipCoordinator teamMembershipCoordinator = new CodTdmTeamMembershipCoordinator(
                new CodTdmTeamMembershipMapPortAdapter(
                        playerState::clearTransientPlayerState,
                        playerState::removePlayerCombatStats,
                        voteCoordinator::removePlayer,
                        hasMatchEndTeleportPointSupplier,
                        teleportToMatchEndPointAction,
                        mapPort::clearDepartureInventory,
                        mapPort::syncToClient,
                        playerState::setSpectatorPreferredJoinTeam,
                        playerState::getSpectatorPreferredJoinTeam,
                        playerState::clearSpectatorPreferredJoinTeam,
                        () -> matchState.phase() == TdmGamePhase.WAITING,
                        () -> mapPort.teamBalanceSnapshots().stream().anyMatch(snapshot -> snapshot.playerCount() > 0),
                        playerState::markDisconnected,
                        playerState::clearDisconnected,
                        playerState::disconnectedGraceTimers,
                        mapPort::expireDisconnectedMember,
                        mapPort::hasTeam,
                        mapPort::isTeamFull,
                        mapPort::findTeamNameByPlayer,
                        teamSwitchBalanceChecker,
                        mapPort::joinTeam,
                        mapPort::serverLevel,
                        mapNameSupplier
                ),
                leaveFromBaseMapAction,
                resetGameAction
        );

        CodTdmRoundLifecycleCoordinator roundLifecycleCoordinator = new CodTdmRoundLifecycleCoordinator(
                new CodTdmRoundLifecycleMapPortAdapter(
                        mapPort::joinedPlayers,
                        mapPort::spectatorPlayers,
                        mapPort::randomizeAllTeamSpawnsAndCollectMissingTeams,
                        mapPort::teleportPlayerToRoundStartPoint,
                        mapPort::givePlayerKits,
                        mapPort::givePlayerKitsSilently,
                        clearPlayerInventoryAction,
                        scheduleRespawnAction
                )
        );

        CodTdmClientSyncCoordinator clientSyncCoordinator = new CodTdmClientSyncCoordinator(
                new CodTdmClientSyncMapPortAdapter(
                        mapPort::hasMembers,
                        () -> RoomId.of(mapPort.gameType(), mapNameSupplier.get()).encode(),
                        includeOffline -> TeamPlayerSnapshotService.buildTeamPlayers(
                                mapPort.teamRosters(),
                                uuid -> mapPort.serverLevel().getPlayerByUUID(uuid),
                                playerState.readyStates(),
                                playerState.playerKills(),
                                playerState.playerDeaths(),
                                playerState.maxKillStreaks(),
                                playerState.respawnTimers().keySet(),
                                playerState.invinciblePlayers(),
                                id -> {
                                    if (!includeOffline) return null;
                                    var profiles = mapPort.serverLevel().getServer().getProfileCache();
                                    return profiles == null ? id.toString()
                                            : profiles.get(id).map(com.mojang.authlib.GameProfile::getName).orElse(id.toString());
                                }
                        ),
                        mapPort::joinedPlayers,
                        mapPort::spectatorPlayers
                ),
                matchState::phase,
                matchState::phaseTimer,
                matchState::gameTimeTicks,
                matchState::teamScores,
                matchState::forcedWinnerTeam,
                () -> MinimapArea.fromBlockBounds(mapPort.serverLevel().dimension().location(),
                        mapPort.mapArea().getBlockInclusiveAABB())
        );

        return new CoordinatorsBundle(
                voteCoordinator,
                teamMembershipCoordinator,
                roundLifecycleCoordinator,
                clientSyncCoordinator
        );
    }
}
