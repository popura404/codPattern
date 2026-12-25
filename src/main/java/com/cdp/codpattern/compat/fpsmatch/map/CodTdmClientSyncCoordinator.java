package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.model.MinimapArea;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.runtime.roster.RoomRosterSyncCoordinator;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.app.tdm.model.TdmGamePhase;
import com.cdp.codpattern.app.tdm.service.PhaseStateMachine;
import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.match.CombatMarkerConfigPacket;
import com.cdp.codpattern.network.match.GamePhasePacket;
import com.cdp.codpattern.network.match.RoomPlayerDeltaPacket;
import com.cdp.codpattern.network.match.RoomPreviewRosterPacket;
import com.cdp.codpattern.network.match.RoomRosterDelta;
import com.cdp.codpattern.network.match.ScoreUpdatePacket;
import com.cdp.codpattern.network.match.TeamPlayerListPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.lang.ref.WeakReference;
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
    private final Supplier<MinimapArea> minimapArea;
    private final RoomRosterSyncCoordinator<ServerPlayer> rosterCoordinator;
    private Map<String, List<PlayerInfo>> settlementRoster;
    private boolean emptyWaitingRoom;

    CodTdmClientSyncCoordinator(
            CodTdmClientSyncPort port,
            Supplier<TdmGamePhase> phaseSupplier,
            IntSupplier phaseTimerSupplier,
            IntSupplier gameTimeTicksSupplier,
            Supplier<Map<String, Integer>> teamScoresSupplier,
            Supplier<String> forcedWinnerSupplier,
            Supplier<MinimapArea> minimapArea
    ) {
        this.port = port;
        this.phaseSupplier = phaseSupplier;
        this.phaseTimerSupplier = phaseTimerSupplier;
        this.gameTimeTicksSupplier = gameTimeTicksSupplier;
        this.teamScoresSupplier = teamScoresSupplier;
        this.forcedWinnerSupplier = forcedWinnerSupplier;
        this.minimapArea = minimapArea;
        this.rosterCoordinator = new RoomRosterSyncCoordinator<>(
                new TdmRosterSource(),
                new TdmRosterPublisher(),
                RoomRosterSyncCoordinator.Settings.deltaEnabled(
                        ROSTER_DELTA_FLUSH_MS,
                        ROSTER_FULL_SNAPSHOT_MS),
                System::currentTimeMillis);
    }

    private static final int HEARTBEAT_TICKS = 20;
    private final Map<UUID, Viewer> viewers = new java.util.HashMap<>();
    private Scores lastScores;
    private Phase lastPhase;
    private Markers lastMarkers;
    private int ticksSinceHeartbeat;

    private record Scores(Map<String, Integer> scores, int time) {}
    private record Phase(TdmGamePhase phase, int remaining, int limit, String winner) {}
    private record Markers(float angle, int focus, double distance, int grace) {}
    private record Viewer(WeakReference<ServerPlayer> player, RoomViewContext view,
                          ResourceKey<Level> dimension, String team) {}

    void syncToClient() { publish(false); }

    /** Only called by the dispatcher immediately after this instance's completed roster tick. */
    void syncAfterRosterTick() { publish(true); }

    private void publish(boolean afterTick) {
        TdmGamePhase phase = phaseSupplier.get();
        if (skipEmptyWaitingRoom(phase)) return;
        Map<UUID, ServerPlayer> recipients = currentRecipients();
        if (phase == TdmGamePhase.ENDED) {
            if (settlementRoster == null) {
                settlementRoster = port.getTeamPlayers(true);
                // Deliver the deciding kill and both rosters before starting the presentation.
                rosterCoordinator.broadcastFullSnapshot(recipients);
            } else if (!afterTick) {
                rosterCoordinator.synchronize(false, recipients);
            }
        } else {
            settlementRoster = null;
        }
        viewers.keySet().retainAll(recipients.keySet());
        if (!recipients.isEmpty()) publishState(phase, recipients.values(), afterTick);
        if (!afterTick && phase != TdmGamePhase.ENDED) rosterCoordinator.synchronize(false, recipients);
    }

    private void publishState(TdmGamePhase phase, Collection<ServerPlayer> recipients, boolean afterTick) {
        CodTdmConfig config = CodTdmConfig.getConfig();
        int time = gameTimeTicksSupplier.getAsInt();
        int remaining = PhaseStateMachine.getRemainingTimeTicks(phase, phaseTimerSupplier.getAsInt(), time, config);
        var scores = new Scores(Map.copyOf(teamScoresSupplier.get()), time);
        var state = new Phase(phase, remaining, config.getScoreLimit(), forcedWinnerSupplier.get());
        var markers = new Markers(config.getMarkerFocusHalfAngleDegrees(), config.getMarkerFocusRequiredTicks(),
                config.getMarkerBarMaxDistance(), config.getMarkerVisibleGraceTicks());
        boolean heartbeat = !afterTick || ++ticksSinceHeartbeat >= HEARTBEAT_TICKS;
        if (heartbeat) ticksSinceHeartbeat = 0;
        boolean sendScore = heartbeat || !scores.equals(lastScores);
        boolean sendPhase = heartbeat || !state.equals(lastPhase);
        boolean sendMarkers = heartbeat || !markers.equals(lastMarkers);
        ScoreUpdatePacket scorePacket = null;
        GamePhasePacket phasePacket = null;
        CombatMarkerConfigPacket markerPacket = null;
        for (var player : recipients) {
            var previous = viewers.get(player.getUUID());
            var view = ServerRoomViews.current(player);
            var dimension = player.level().dimension();
            var playerTeam = player.getTeam();
            String team = playerTeam == null ? "" : playerTeam.getName();
            boolean fresh = previous == null || previous.player().get() != player || view == null
                    || !view.equals(previous.view()) || dimension != previous.dimension() || !team.equals(previous.team());
            // Only immutable room data is shared. sendToPlayer stamps a separate frame for this membership.
            if (sendScore || fresh) {
                if (scorePacket == null) scorePacket = new ScoreUpdatePacket(scores.scores(), time);
                ModNetworkChannel.sendToPlayer(scorePacket, player);
            }
            if (sendPhase || fresh) {
                if (phasePacket == null) phasePacket = phasePacket(state);
                ModNetworkChannel.sendToPlayer(phasePacket, player);
            }
            if (sendMarkers || fresh) {
                if (markerPacket == null) markerPacket = new CombatMarkerConfigPacket(
                        markers.angle(), markers.focus(), markers.distance(), markers.grace());
                ModNetworkChannel.sendToPlayer(markerPacket, player);
            }
            if (fresh) viewers.put(player.getUUID(), new Viewer(new WeakReference<>(player), view, dimension, team));
        }
        lastScores = scores;
        lastPhase = state;
        lastMarkers = markers;
    }

    private GamePhasePacket phasePacket(Phase state) {
        var phase = state.phase();
        boolean waiting = phase == TdmGamePhase.WAITING;
        var roomView = new ModeRuntimeStateSnapshot(port.roomKey(), phase.name(), state.remaining(),
                List.of(), Map.of(), List.of(), 0L).withActionAvailability(Map.of(
                ModeCapability.TEAM_SELECTION, waiting,
                ModeCapability.READY_STATE, waiting,
                ModeCapability.START_VOTE, waiting,
                ModeCapability.END_VOTE, phase == TdmGamePhase.WARMUP || phase == TdmGamePhase.PLAYING));
        return new GamePhasePacket(roomView, state.limit(), state.winner(),
                phase == TdmGamePhase.PLAYING ? minimapArea.get() : null);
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
            viewers.clear();
            rosterCoordinator.clearAudience();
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
