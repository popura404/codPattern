package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.client.runtime.StartVotePresentationRules;
import com.cdp.codpattern.client.extension.StartVotePresentationRule;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.gui.CodTheme;
import com.cdp.codpattern.client.network.ModeRoomClientPackets;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public class ModeRoomActionController {
    private static final long CONFIRM_WINDOW_MS = 3000L;
    private static final long ACTION_ACK_TIMEOUT_MS = 5000L;
    private static final long ROOM_NOTICE_DURATION_MS = 4500L;
    private static final long PREVIEW_ROSTER_REFRESH_MS = 2500L;
    private static final long PREVIEW_ROSTER_RETRY_MS = 900L;

    private final ModeRoomSessionState roomState;
    private final ModeRoomUiState uiState;
    private final Runnable buttonStateUpdater;
    private RoomViewContext confirmView;
    private UUID switchRequest;
    private String switchTargetRoom;
    private long switchReadyTimeout;

    public ModeRoomActionController(ModeRoomSessionState roomState, ModeRoomUiState uiState, Runnable buttonStateUpdater) {
        this.roomState = roomState;
        this.uiState = uiState;
        this.buttonStateUpdater = buttonStateUpdater;
    }

    public void tick() {
        long now = System.currentTimeMillis();
        if (roomState.lobbySummaryState().needsRenewal(now)) requestRoomList();
        uiState.expireNotice(now);

        ModeRoomUiState.ConfirmAction expiredConfirm = uiState.consumeExpiredConfirm(now);
        if (expiredConfirm == ModeRoomUiState.ConfirmAction.LEAVE_ROOM) {
            executeLeaveRoom();
            return;
        }
        if (expiredConfirm == ModeRoomUiState.ConfirmAction.SWITCH_ROOM) {
            if (ModeRoomClientPackets.commitTransfer(switchRequest, switchTargetRoom)) {
                switchRequest = null;
            } else {
                clearSwitchFlow();
            }
            buttonStateUpdater.run();
            return;
        }
        if (switchRequest != null && !ClientRoomViews.isPendingJoin(switchRequest, switchTargetRoom)) {
            cancelSwitch();
        } else if (switchReadyTimeout > 0 && now >= switchReadyTimeout) {
            cancelSwitch();
            showRoomNotice(Component.translatable("screen.codpattern.room.notice.timeout.join_room").getString(),
                    CodTheme.TEXT_DANGER);
        }
        if (uiState.hasConfirmPending(now)) {
            buttonStateUpdater.run();
        }

        requestSelectedPreviewRosterIfNeeded(false);

        ModeRoomUiState.PendingAction expiredAction = uiState.consumeExpiredPendingAction(now);
        if (expiredAction != ModeRoomUiState.PendingAction.NONE) {
            String timeoutMessage = switch (expiredAction) {
                case JOINING -> Component.translatable("screen.codpattern.room.notice.timeout.join_room").getString();
                case LEAVING -> Component.translatable("screen.codpattern.room.notice.timeout.leave_room").getString();
                default -> "";
            };
            if (!timeoutMessage.isEmpty()) {
                showRoomNotice(timeoutMessage, CodTheme.TEXT_DANGER);
            }
            buttonStateUpdater.run();
        }
    }

    public void requestRoomList() {
        roomState.lobbySummaryState().beginLoading();
        ModeRoomClientPackets.subscribeRoomList();
    }

    public void unsubscribeRoomList() {
        ModeRoomClientPackets.unsubscribeRoomList();
    }

    public void joinSelectedRoom() {
        switchToRoom(roomState.selectedRoom());
    }

    public void switchToRoom(String targetRoom) {
        if (targetRoom == null || targetRoom.isBlank() || hasPendingAction()) {
            return;
        }
        if (targetRoom.equals(switchTargetRoom)) {
            cancelSwitch();
            buttonStateUpdater.run();
            return;
        }
        cancelSwitch();
        clearPendingConfirm();
        clearRoomNotice();
        String joinedRoom = ClientRoomViews.currentRoomKey();
        if (targetRoom.equals(joinedRoom)) return;
        if (joinedRoom == null) {
            ModeRoomClientPackets.joinRoom(targetRoom);
            startPendingAction(ModeRoomUiState.PendingAction.JOINING, targetRoom);
        } else {
            switchTargetRoom = targetRoom;
            switchRequest = ModeRoomClientPackets.beginTransfer(targetRoom);
            switchReadyTimeout = System.currentTimeMillis() + ACTION_ACK_TIMEOUT_MS;
        }
        buttonStateUpdater.run();
    }

    public void transferReady(UUID requestId, String targetRoom) {
        clearPendingConfirm();
        clearPendingAction();
        clearRoomNotice();
        roomState.setSelectedRoom(targetRoom);
        switchTargetRoom = targetRoom;
        switchRequest = requestId;
        switchReadyTimeout = 0L;
        uiState.startSwitchConfirm(targetRoom, System.currentTimeMillis(), CONFIRM_WINDOW_MS);
        buttonStateUpdater.run();
    }

    public void selectTeam(String teamName) {
        if (roomState.joinedRoom() == null) {
            return;
        }
        if (!joinedRoomHasCapability(ModeCapability.TEAM_SELECTION)) {
            return;
        }
        if (!allows(ModeCapability.TEAM_SELECTION)) {
            showRoomNotice(Component.translatable("message.codpattern.game.team_switch_locked").getString(),
                    CodTheme.TEXT_DANGER);
            return;
        }
        if (teamName == null || teamName.isBlank()
                || ModeRoomTextFormatter.roomTeams(roomState.joinedView().room().gameType()).stream()
                .noneMatch(team -> team.teamName().equals(teamName))) {
            return;
        }
        ModeRoomClientPackets.selectTeam(roomState.joinedRoom(), teamName, roomState.joinedView());
    }

    public void leaveRoom() {
        if (roomState.joinedRoom() == null || hasPendingAction()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (uiState.isLeavePending(now)) {
            clearPendingConfirm();
            clearSwitchFlow();
            buttonStateUpdater.run();
            return;
        }
        clearPendingConfirm();
        cancelSwitch();
        confirmView = roomState.joinedView();
        uiState.startLeaveConfirm(now, CONFIRM_WINDOW_MS);
        buttonStateUpdater.run();
    }

    public void toggleReady() {
        if (!allows(ModeCapability.READY_STATE)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        UUID localPlayerId = mc.player == null ? null : mc.player.getUUID();
        boolean ready = ModeRoomStateEvaluator.isLocalPlayerReady(localPlayerId, roomState.teamPlayers());
        ModeRoomClientPackets.setReadyState(!ready, roomState.joinedView());
    }

    public void voteStart() {
        if (!allows(ModeCapability.START_VOTE) || !startVotePresentation(true).allows()) return;
        ModeRoomClientPackets.voteStart(roomState.joinedView());
    }

    public void voteEnd() {
        if (!allows(ModeCapability.END_VOTE)) {
            return;
        }
        ModeRoomClientPackets.voteEnd(roomState.joinedView());
    }

    public void updateRoomList(long snapshotVersion, Map<String, ModeRoomData> rooms) {
        long now = System.currentTimeMillis();
        roomState.lobbySummaryState().applySnapshot(rooms, snapshotVersion, now);
        roomListUpdated(now);
    }

    public boolean flushPendingRoomList(long now) {
        if (!roomState.applyPendingRoomList(now)) return false;
        roomListUpdated(now);
        return true;
    }

    private void roomListUpdated(long now) {
        roomState.selectedRoomPreviewState().syncFromLobby(roomState.lobbySummaryState(), now);
        if (switchRequest != null && !roomState.rooms().containsKey(switchTargetRoom)) {
            cancelSwitch();
            showRoomNotice(Component.translatable("screen.codpattern.room.error.map_not_found").getString(),
                    CodTheme.TEXT_DANGER);
        }
        String selectedRoom = roomState.selectedRoom();
        if (selectedRoom != null
                && !selectedRoom.isBlank()
                && !roomState.rooms().containsKey(selectedRoom)
                && !selectedRoom.equals(roomState.joinedRoom())) {
            roomState.setSelectedRoom(null);
        }
        requestSelectedPreviewRosterIfNeeded(false);
        buttonStateUpdater.run();
    }

    public void updatePlayerList(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        roomState.setJoinedRoom(roomKey);
        roomState.refreshJoinedRoomLiveState();
        if (uiState.pendingAction() == ModeRoomUiState.PendingAction.JOINING
                && roomKey != null
                && roomKey.equals(uiState.pendingRoomName())) {
            clearPendingAction();
        }
        buttonStateUpdater.run();
    }

    public void updatePlayerDelta(String roomKey, int rosterVersion) {
        if (roomKey == null || !roomKey.equals(roomState.joinedRoom())) {
            return;
        }
        roomState.refreshJoinedRoomLiveState();
        buttonStateUpdater.run();
    }

    public void updatePreviewPlayerList(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        if (roomKey == null || !roomKey.equals(roomState.selectedRoom()) || roomKey.equals(roomState.joinedRoom())) return;
        roomState.updateSelectedRoomPreviewRoster(roomKey, rosterVersion, teamPlayers);
        buttonStateUpdater.run();
    }

    public void setJoinedRoom(String roomKey) {
        roomState.setJoinedRoom(roomKey);
        roomState.setSelectedRoom(roomKey);
        roomState.selectedRoomPreviewState().clearRoster();
        roomState.refreshJoinedRoomLiveState();
        clearPendingAction();
        buttonStateUpdater.run();
    }

    public void roomViewChanged(String roomKey) {
        clearPendingConfirm();
        clearPendingAction();
        // A committed transfer delivers its view change immediately before its join result.
        if (!ClientRoomViews.transferSubmitted() && (switchRequest != null || !Objects.equals(switchTargetRoom, roomKey))) {
            cancelSwitch();
        }
        roomState.setJoinedRoom(roomKey);
        roomState.clearTeamPlayers();
        if (roomKey != null && roomState.selectedRoom() == null) roomState.setSelectedRoom(roomKey);
        buttonStateUpdater.run();
    }

    public void handleJoinResult(boolean success, String roomKey, String reasonCode, String reasonMessage) {
        boolean switchJoinAttempt = roomKey != null && roomKey.equals(switchTargetRoom);
        if (switchJoinAttempt) clearPendingConfirm();
        if (uiState.pendingAction() == ModeRoomUiState.PendingAction.JOINING) {
            clearPendingAction();
        }
        if (success) {
            roomState.clearTeamPlayers();
            roomState.setJoinedRoom(roomKey);
            roomState.setSelectedRoom(roomKey);
            roomState.refreshJoinedRoomLiveState();
            clearRoomNotice();
            if (switchJoinAttempt && roomKey != null && !roomKey.isBlank()) {
                LobbySounds.accept();
                showRoomNotice(
                        Component.translatable("screen.codpattern.room.switch_success", roomLabel(roomKey))
                                .getString(),
                        CodTheme.TEXT_SECONDARY);
            }
            clearSwitchFlow();
            buttonStateUpdater.run();
            return;
        }
        String reason = resolveReasonText(reasonCode, reasonMessage);
        String message = switchJoinAttempt
                ? Component.translatable("screen.codpattern.room.error.switch_failed", reason).getString()
                : Component.translatable("screen.codpattern.room.error.join_failed", reason).getString();
        clearSwitchFlow();
        showRoomNotice(message, CodTheme.TEXT_DANGER);
        buttonStateUpdater.run();
    }

    public void handleLeaveResult(boolean success, String roomKey, String reasonCode, String reasonMessage) {
        if (uiState.pendingAction() == ModeRoomUiState.PendingAction.LEAVING) {
            clearPendingAction();
        }
        if (success) {
            roomState.setJoinedRoom(null);
            LobbySounds.accept();
            showRoomNotice(Component.translatable("screen.codpattern.room.notice.left_room").getString(),
                    CodTheme.TEXT_SECONDARY);
            clearSwitchFlow();
            if (roomKey != null && roomKey.equals(roomState.selectedRoom())) {
                roomState.setSelectedRoom(roomKey);
            }
        } else {
            String reason = resolveReasonText(reasonCode, reasonMessage);
            String message = Component.translatable("screen.codpattern.room.error.leave_failed", reason).getString();
            clearSwitchFlow();
            showRoomNotice(message, CodTheme.TEXT_DANGER);
        }
        buttonStateUpdater.run();
    }

    public String currentRoomState() {
        return roomState.currentRoomState(ClientMatchState.currentPhase());
    }

    public boolean hasPendingAction() {
        return uiState.hasPendingAction() || ClientRoomViews.transferSubmitted();
    }

    public boolean isLeavePending() {
        return uiState.isLeavePending(System.currentTimeMillis());
    }

    public boolean hasConfirmPending() {
        return switchRequest != null || uiState.hasConfirmPending(System.currentTimeMillis());
    }

    /** Back cancels the current offer first. A submitted transfer cannot be recalled. */
    public boolean cancelConfirmation() {
        if (!hasConfirmPending()) return false;
        cancelSwitch();
        clearPendingConfirm();
        buttonStateUpdater.run();
        return true;
    }

    public boolean isPreviewingOtherRoom() {
        String joinedRoom = ClientRoomViews.currentRoomKey();
        String selectedRoom = roomState.selectedRoom();
        return joinedRoom != null
                && !joinedRoom.isBlank()
                && selectedRoom != null
                && !selectedRoom.isBlank()
                && !selectedRoom.equals(joinedRoom)
                && roomState.selectedRoomPreviewState().hasPreview();
    }

    public boolean joinedRoomHasCapability(ModeCapability capability) {
        String joinedRoom = roomState.joinedRoom();
        if (joinedRoom == null || joinedRoom.isBlank()) {
            return false;
        }
        ModeRoomData roomData = roomState.rooms().get(joinedRoom);
        if (roomData != null) return roomData.hasCapability(capability);
        try {
            return GameModeRegistry.hasCapability(RoomId.decode(joinedRoom).gameType(), capability);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public boolean allows(ModeCapability capability) {
        if (hasPendingAction() || roomState.joinedView() == null
                || !roomState.joinedView().equals(ClientRoomViews.current()) || !joinedRoomHasCapability(capability)) return false;
        var snapshot = ClientModeRuntimeState.snapshot(roomState.joinedRoom()).orElse(null);
        return ModeRoomStateEvaluator.actionAllowed(capability, currentRoomState(), snapshot);
    }

    public StartVotePresentationRule.Result startVotePresentation(boolean available) {
        return StartVotePresentationRules.evaluate(roomState.joinedRoom(), available);
    }

    public String pendingSwitchTargetRoom() {
        return switchRequest == null ? null : switchTargetRoom;
    }

    public String confirmHintText() {
        long now = System.currentTimeMillis();
        if (switchReadyTimeout > 0L) {
            return Component.translatable("screen.codpattern.room.switch_preparing", roomLabel(switchTargetRoom)).getString();
        }
        if (!uiState.hasConfirmPending(now)) {
            return "";
        }
        int secondsRemaining = uiState.confirmSecondsRemaining(now);
        return switch (uiState.confirmAction()) {
            case LEAVE_ROOM -> Component.translatable(
                    "screen.codpattern.room.leave_room_pending",
                    secondsRemaining).getString();
            case SWITCH_ROOM -> Component.translatable(
                    "screen.codpattern.room.switch_room_pending",
                    roomLabel(uiState.confirmTargetRoom()),
                    secondsRemaining).getString();
            default -> "";
        };
    }

    public int confirmHintColor() {
        return switchRequest != null
                ? CodTheme.SELECTED_BORDER
                : 0xFFFFD75E;
    }

    public boolean hasRoomNotice() {
        return uiState.hasNotice();
    }

    public String roomNoticeText() {
        return uiState.roomNoticeText();
    }

    public int roomNoticeColor() {
        return uiState.roomNoticeColor();
    }

    public void reset() {
        cancelSwitch();
        uiState.reset();
    }

    public void selectRoom(String roomName) {
        if (switchRequest != null && !switchTargetRoom.equals(roomName)) cancelSwitch();
        roomState.setSelectedRoom(roomName);
        requestSelectedPreviewRosterIfNeeded(true);
        buttonStateUpdater.run();
    }

    private void executeLeaveRoom() {
        RoomViewContext view = confirmView;
        clearPendingConfirm();
        ModeRoomClientPackets.leaveRoom(view);
        startPendingAction(ModeRoomUiState.PendingAction.LEAVING, roomState.joinedRoom());
        buttonStateUpdater.run();
    }

    private void startPendingAction(ModeRoomUiState.PendingAction action, String roomName) {
        uiState.startPendingAction(action, roomName, ACTION_ACK_TIMEOUT_MS, System.currentTimeMillis());
    }

    private void clearPendingAction() {
        uiState.clearPendingAction();
    }

    private void clearPendingConfirm() {
        confirmView = null;
        uiState.clearConfirm();
    }

    private void showRoomNotice(String message, int color) {
        showRoomNotice(message, color, ROOM_NOTICE_DURATION_MS);
    }

    private void showRoomNotice(String message, int color, long durationMs) {
        if (message == null || message.isBlank()) {
            return;
        }
        uiState.showNotice(message, color, durationMs, System.currentTimeMillis());
    }

    private void clearRoomNotice() {
        uiState.clearNotice();
    }

    private void requestSelectedPreviewRosterIfNeeded(boolean force) {
        String selectedRoom = roomState.selectedRoom();
        String joinedRoom = roomState.joinedRoom();
        SelectedRoomPreviewState previewState = roomState.selectedRoomPreviewState();
        if (selectedRoom == null || selectedRoom.isBlank() || selectedRoom.equals(joinedRoom)) {
            previewState.clearRoster();
            return;
        }
        ModeRoomData summary = previewState.summarySnapshot();
        long now = System.currentTimeMillis();
        if (!force && !previewState.shouldRequestRoster(
                now,
                summary == null ? -1 : summary.playerCount,
                PREVIEW_ROSTER_REFRESH_MS,
                PREVIEW_ROSTER_RETRY_MS)) {
            return;
        }
        previewState.beginRosterLoading(now);
        ModeRoomClientPackets.requestRoomPreviewRoster(selectedRoom);
    }

    private void clearSwitchFlow() {
        switchRequest = null;
        switchTargetRoom = null;
        switchReadyTimeout = 0L;
    }

    public void cancelSwitch() {
        if (switchRequest != null) ModeRoomClientPackets.cancelTransfer(switchRequest);
        if (uiState.confirmAction() == ModeRoomUiState.ConfirmAction.SWITCH_ROOM) clearPendingConfirm();
        clearSwitchFlow();
    }

    private String resolveReasonText(String reasonCode, String reasonMessage) {
        String code = reasonCode == null ? "" : reasonCode.trim();
        if (!code.isEmpty()) {
            return switch (code) {
                case "TRANSFER_UNSUPPORTED" -> Component.translatable("screen.codpattern.room.error.transfer_unsupported").getString();
                case "TRANSFER_BUSY" -> Component.translatable("screen.codpattern.room.error.transfer_busy").getString();
                case "TRANSFER_FAILED" -> Component.translatable("screen.codpattern.room.error.transfer_failed").getString();
                case "STALE" -> Component.translatable("message.codpattern.room.stale_action").getString();
                case "RECOVERY_PENDING" -> Component.translatable("screen.codpattern.room.error.recovery_pending").getString();
                case "MAP_NOT_FOUND" -> Component.translatable("screen.codpattern.room.error.map_not_found")
                        .getString();
                case "PHASE_LOCKED" -> Component.translatable("screen.codpattern.room.error.phase_locked")
                        .getString();
                case "TEAM_NOT_FOUND" -> Component.translatable("screen.codpattern.room.error.team_not_found")
                        .getString();
                case "TEAM_FULL" -> Component.translatable("screen.codpattern.room.error.team_full").getString();
                case "TEAM_BALANCE_EXCEEDED" -> Component.translatable(
                        "screen.codpattern.room.error.team_balance_exceeded").getString();
                case "NOT_IN_ROOM" -> Component.translatable("screen.codpattern.room.error.not_in_room")
                        .getString();
                case "UNKNOWN" -> Component.translatable("screen.codpattern.room.error.unknown").getString();
                default -> {
                    if (reasonMessage != null && !reasonMessage.isBlank()) {
                        yield reasonMessage;
                    }
                    yield Component.translatable("screen.codpattern.room.error.unknown").getString();
                }
            };
        }
        if (reasonMessage != null && !reasonMessage.isBlank()) {
            return reasonMessage;
        }
        return Component.translatable("screen.codpattern.room.error.unknown").getString();
    }

    private String roomLabel(String roomKey) {
        ModeRoomData room = roomKey == null ? null : roomState.rooms().get(roomKey);
        if (room == null || room.mapName == null || room.mapName.isBlank()) {
            return roomKey == null ? "" : roomKey;
        }
        return room.mapName;
    }

}
