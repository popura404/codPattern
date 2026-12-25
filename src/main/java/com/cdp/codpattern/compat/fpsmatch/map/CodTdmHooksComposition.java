package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.tdm.model.TdmGamePhase;
import com.cdp.codpattern.app.match.team.TeamRules;

import com.cdp.codpattern.app.tdm.service.PhaseStateMachine;
import com.cdp.codpattern.app.tdm.service.PlayerDeathService;
import com.cdp.codpattern.app.tdm.service.ScoreService;
import com.cdp.codpattern.app.tdm.service.VoteService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import java.util.function.Supplier;

final class CodTdmHooksComposition {
    private CodTdmHooksComposition() {
    }

    record SupportHooksBundle(
            CodTdmJoinedPlayerBroadcaster joinedPlayerBroadcaster,
            ScoreService.Hooks scoreServiceHooks,
            PlayerDeathService.Hooks playerDeathHooks,
            VoteService voteService
    ) {
    }

    interface MapPort {
        List<ServerPlayer> joinedPlayers();

        Optional<String> findTeamNameByPlayer(ServerPlayer player);

        ServerLevel serverLevel();

        Player findPlayerById(UUID playerId);
    }

    interface PhasePort {
        void showCountdownActionBar(int secondsLeft);

        void clearCountdownActionBar();

        void teleportAllPlayersToSpawn();

        void giveAllPlayersKits();

        void giveAllPlayersKitsSilently();

        void lockWarmupMovement();

        void unlockAllRoomPlayersMovement();

        void clearAllPlayersInventory();

        void restoreAllRoomPlayersToAdventure();

        void onMatchEnded();

        boolean hasMatchEndTeleportPoint();

        Iterable<ServerPlayer> joinedPlayers();

        boolean teleportPlayerToMatchEndPoint(ServerPlayer player);

        String mapName();

        String gameType();

        void resetGame();
    }

    static SupportHooksBundle createSupportHooks(
            CodTdmPlayerRuntimeState playerState,
            TeamRules rules,
            MapPort mapPort,
            Consumer<ServerPlayer> clearPlayerInventoryAction,
            Consumer<ServerPlayer> scheduleRespawnAction,
            Supplier<TdmGamePhase> phaseSupplier,
            BooleanSupplier hasMatchEndTeleportPointSupplier,
            Supplier<String> mapNameSupplier,
            Runnable startGameAction,
            LongFunction<VoteService.StartVoteAttempt> startVoteRequests,
            Runnable transitionToEndedAction
    ) {
        Supplier<List<ServerPlayer>> joinedPlayersSupplier = mapPort::joinedPlayers;
        CodTdmJoinedPlayerBroadcaster joinedPlayerBroadcaster = new CodTdmJoinedPlayerBroadcaster(joinedPlayersSupplier);

        ScoreService.Hooks scoreServiceHooks = new CodTdmScoreHooks(
                new CodTdmScoreHooksMapPortAdapter(mapPort::findTeamNameByPlayer),
                joinedPlayerBroadcaster, rules
        );

        PlayerDeathService.Hooks playerDeathHooks = CodTdmMapHooks.createPlayerDeathHooks(
                new CodTdmPlayerDeathHooksMapPortAdapter(
                        clearPlayerInventoryAction,
                        mapPort::serverLevel,
                        scheduleRespawnAction
                ),
                playerState,
                joinedPlayerBroadcaster
        );

        VoteService voteService = new VoteService(CodTdmMapHooks.createVoteHooks(
                new CodTdmVoteHooksMapPortAdapter(
                        mapPort::findPlayerById,
                        joinedPlayersSupplier,
                        phaseSupplier,
                        hasMatchEndTeleportPointSupplier,
                        mapNameSupplier,
                        startGameAction,
                        transitionToEndedAction
                ),
                playerState.readyStates(),
                joinedPlayerBroadcaster
        ), startVoteRequests);

        return new SupportHooksBundle(
                joinedPlayerBroadcaster,
                scoreServiceHooks,
                playerDeathHooks,
                voteService
        );
    }

    static PhaseStateMachine.Hooks createPhaseStateHooks(
            CodTdmPlayerRuntimeState playerState,
            CodTdmJoinedPlayerBroadcaster joinedPlayerBroadcaster,
            PhasePort phasePort
    ) {
        return CodTdmMapHooks.createPhaseHooks(
                new CodTdmPhaseHooksMapPortAdapter(
                        phasePort::showCountdownActionBar,
                        phasePort::clearCountdownActionBar,
                        phasePort::teleportAllPlayersToSpawn,
                        phasePort::giveAllPlayersKits,
                        phasePort::giveAllPlayersKitsSilently,
                        phasePort::lockWarmupMovement,
                        phasePort::unlockAllRoomPlayersMovement,
                        phasePort::clearAllPlayersInventory,
                        phasePort::restoreAllRoomPlayersToAdventure,
                        phasePort::onMatchEnded,
                        phasePort::hasMatchEndTeleportPoint,
                        phasePort::joinedPlayers,
                        phasePort::teleportPlayerToMatchEndPoint,
                        phasePort::mapName,
                        phasePort::gameType,
                        phasePort::resetGame
                ),
                playerState,
                joinedPlayerBroadcaster
        );
    }
}
