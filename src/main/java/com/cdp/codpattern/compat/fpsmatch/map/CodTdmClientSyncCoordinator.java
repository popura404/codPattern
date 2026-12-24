package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.runtime.roster.RoomRosterSyncCoordinator;
import com.cdp.codpattern.app.tdm.model.TdmGamePhase;
import com.cdp.codpattern.app.tdm.service.PhaseStateMachine;
import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.match.CombatMarkerConfigPacket;
import com.cdp.codpattern.network.match.GamePhasePacket;
import com.cdp.codpattern.network.match.RoomPlayerDeltaPacket;
import com.cdp.codpattern.network.match.RoomPreviewRosterPacket;
import com.cdp.codpattern.network.match.RoomRosterDelta;
import com.cdp.codpattern.network.match.ScoreUpdatePacket;
import com.cdp.codpattern.network.match.TeamPlayerListPacket;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** TDM packet/presentation facade over the shared roster synchronization coordinator. */
final class CodTdmClientSyncCoordinator {
    private static final long ROSTER_DELTA_FLUSH_MS = 150L;
    private static final long ROSTER_FULL_SNAPSHOT_MS = 7000L;

    private final CodTdmClientSyncPort port;
    private final Supplier<TdmGamePhase> phaseSupplier;
    private final IntSupplier phaseTimerSupplier;
    private final IntSupplier gameTimeTicksSupplier;
    private final Supplier<Map<String, Integer>> teamScoresSupplier;
    private final Supplier<String> forcedWinnerSupplier;
    private final RoomRosterSyncCoordinator<ServerPlayer> rosterCoordinator;
    private Map<String, List<PlayerInfo>> settlementRoster;
    private boolean emptyWaitingRoom;

    CodTdmClientSyncCoordinator(
            CodTdmClientSyncPort port,
            Supplier<TdmGamePhase> phaseSupplier,
            IntSupplier phaseTimerSupplier,
            IntSupplier gameTimeTicksSupplier,
            Supplier<Map<String, Integer>> teamScoresSupplier,
            Supplier<String> forcedWinnerSupplier
    ) {
        this.port = port;
        this.phaseSupplier = phaseSupplier;
        this.phaseTimerSupplier = phaseTimerSupplier;
        this.gameTimeTicksSupplier = gameTimeTicksSupplier;
        this.teamScoresSupplier = teamScoresSupplier;
        this.forcedWinnerSupplier = forcedWinnerSupplier;
        this.rosterCoordinator = new RoomRosterSyncCoordinator<>(
                new TdmRosterSource(),
                new TdmRosterPublisher(),
                RoomRosterSyncCoordinator.Settings.deltaEnabled(
                        ROSTER_DELTA_FLUSH_MS,
                        ROSTER_FULL_SNAPSHOT_MS),
                System::currentTimeMillis);
    }

    void syncToClient() {
        TdmGamePhase phase = phaseSupplier.get();
        if (skipEmptyWaitingRoom(phase)) return;
        int phaseTimer = phaseTimerSupplier.getAsInt();
        int gameTimeTicks = gameTimeTicksSupplier.getAsInt();
        Map<String, Integer> teamScores = teamScoresSupplier.get();
        CodTdmConfig config = CodTdmConfig.getConfig();
        int remainingTime = PhaseStateMachine.getRemainingTimeTicks(phase, phaseTimer, gameTimeTicks, config);

        boolean waiting = phase == TdmGamePhase.WAITING;
        var roomView = new ModeRuntimeStateSnapshot(port.roomKey(), phase.name(), remainingTime,
                List.of(), Map.of(), List.of(), 0L).withActionAvailability(Map.of(
                ModeCapability.TEAM_SELECTION, waiting,
                ModeCapability.READY_STATE, waiting,
                ModeCapability.START_VOTE, waiting,
                ModeCapability.END_VOTE, phase == TdmGamePhase.WARMUP || phase == TdmGamePhase.PLAYING));
        GamePhasePacket phasePacket = new GamePhasePacket(roomView, config.getScoreLimit(), forcedWinnerSupplier.get());
        ScoreUpdatePacket scorePacket = new ScoreUpdatePacket(teamScores, gameTimeTicks);
        CombatMarkerConfigPacket markerConfigPacket = new CombatMarkerConfigPacket(
                config.getMarkerFocusHalfAngleDegrees(),
                config.getMarkerFocusRequiredTicks(),
                config.getMarkerBarMaxDistance(),
                config.getMarkerVisibleGraceTicks());

        Map<UUID, ServerPlayer> recipients = currentRecipients();
        if (phase == TdmGamePhase.ENDED) {
            if (settlementRoster == null) {
                settlementRoster = port.getTeamPlayers(true);
                // Deliver the deciding kill and both rosters before starting the presentation.
                rosterCoordinator.broadcastFullSnapshot(recipients);
            } else {
                // Bootstrap new recipients before their first ENDED packet.
                rosterCoordinator.synchronize(false, recipients);
            }
        } else {
            settlementRoster = null;
        }
        for (ServerPlayer player : recipients.values()) {
            ModNetworkChannel.sendToPlayer(scorePacket, player);
            ModNetworkChannel.sendToPlayer(phasePacket, player);
            ModNetworkChannel.sendToPlayer(markerConfigPacket, player);
        }
        if (phase != TdmGamePhase.ENDED) {
            rosterCoordinator.synchronize(false, recipients);
        }
        CodTdmRoomManager.getInstance().markRoomListDirty();
    }

    void tick() {
        if (skipEmptyWaitingRoom(phaseSupplier.get())) return;
        rosterCoordinator.synchronize(true, currentRecipients());
    }

    // This guard covers presentation only. Phase logic, votes and delayed work still run in the map tick.
    private boolean skipEmptyWaitingRoom(TdmGamePhase phase) {
        if (phase != TdmGamePhase.WAITING || port.hasMembers()) {
            emptyWaitingRoom = false;
            return false;
        }
        if (!emptyWaitingRoom) {
            settlementRoster = null;
            rosterCoordinator.clearAudience();
            CodTdmRoomManager.getInstance().markRoomListDirty();
            emptyWaitingRoom = true;
        }
        return true;
    }

    void requestRosterResync(ServerPlayer player) {
        if (skipEmptyWaitingRoom(phaseSupplier.get())) return;
        rosterCoordinator.requestResync(player);
    }

    void requestRosterPreview(ServerPlayer player) {
        rosterCoordinator.requestPreview(player);
    }

    private Map<UUID, ServerPlayer> currentRecipients() {
        Map<UUID, ServerPlayer> recipients = new LinkedHashMap<>();
        for (ServerPlayer player : port.getJoinedPlayers()) {
            recipients.put(player.getUUID(), player);
        }
        for (ServerPlayer player : port.getSpectatorPlayers()) {
            recipients.put(player.getUUID(), player);
        }
        return recipients;
    }

    private final class TdmRosterSource implements RoomRosterSyncCoordinator.Source<ServerPlayer> {
        @Override
        public String roomKey() {
            return port.roomKey();
        }

        @Override
        public Map<String, List<PlayerInfo>> rosterSnapshot() {
            return phaseSupplier.get() == TdmGamePhase.ENDED && settlementRoster != null
                    ? settlementRoster : port.getTeamPlayers(false);
        }

        @Override
        public Map<String, List<PlayerInfo>> previewRosterSnapshot() {
            return port.getTeamPlayers(false);
        }

        @Override
        public Collection<ServerPlayer> liveRecipients() {
            return currentRecipients().values();
        }

        @Override
        public UUID recipientId(ServerPlayer recipient) {
            return recipient.getUUID();
        }

        @Override
        public boolean canRequestResync(ServerPlayer requester) {
            return currentRecipients().containsKey(requester.getUUID());
        }
    }

    private static final class TdmRosterPublisher implements RoomRosterSyncCoordinator.Publisher<ServerPlayer> {
        @Override
        public void publishFull(
                String roomKey,
                int version,
                Map<String, List<PlayerInfo>> snapshot,
                Collection<ServerPlayer> recipients
        ) {
            TeamPlayerListPacket packet = new TeamPlayerListPacket(roomKey, version, snapshot);
            for (ServerPlayer player : recipients) {
                ModNetworkChannel.sendToPlayer(packet, player);
            }
        }

        @Override
        public void publishDelta(
                String roomKey,
                int version,
                List<RoomRosterDelta> updates,
                Collection<ServerPlayer> recipients
        ) {
            RoomPlayerDeltaPacket packet = new RoomPlayerDeltaPacket(roomKey, version, updates);
            for (ServerPlayer player : recipients) {
                ModNetworkChannel.sendToPlayer(packet, player);
            }
        }

        @Override
        public void publishPreview(
                String roomKey,
                int version,
                Map<String, List<PlayerInfo>> snapshot,
                ServerPlayer requester
        ) {
            ModNetworkChannel.sendToPlayer(new RoomPreviewRosterPacket(roomKey, version, snapshot), requester);
        }
    }
}
