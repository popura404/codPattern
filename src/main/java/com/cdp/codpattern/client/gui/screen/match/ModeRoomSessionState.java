package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;

import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

public class ModeRoomSessionState {
    private final LobbySummaryState lobbySummaryState = new LobbySummaryState();
    private final JoinedRoomLiveState joinedRoomLiveState = new JoinedRoomLiveState();
    private final SelectedRoomPreviewState selectedRoomPreviewState = new SelectedRoomPreviewState();
    private final BiPredicate<String, ModeRoomData> modeFilter;
    private String selectedRoom;
    private String joinedRoom;
    private RoomViewContext joinedView;

    public ModeRoomSessionState() {
        this(null);
    }

    public ModeRoomSessionState(BiPredicate<String, ModeRoomData> modeFilter) {
        this.modeFilter = modeFilter;
    }

    public boolean matchesModeFilter(String roomKey) {
        return modeFilter == null || modeFilter.test(roomKey, rooms().get(roomKey));
    }

    boolean applyPendingRoomList(long nowMs) {
        return lobbySummaryState.applyPending(nowMs, modeFilter);
    }

    public LobbySummaryState lobbySummaryState() {
        return lobbySummaryState;
    }

    public void closeLobby() {
        lobbySummaryState.close();
        selectedRoomPreviewState.clear();
        joinedRoomLiveState.clear();
        selectedRoom = joinedRoom = null;
        joinedView = null;
    }

    public JoinedRoomLiveState joinedRoomLiveState() {
        return joinedRoomLiveState;
    }

    public SelectedRoomPreviewState selectedRoomPreviewState() {
        return selectedRoomPreviewState;
    }

    public Map<String, ModeRoomData> rooms() {
        return lobbySummaryState.rooms();
    }

    public void setRooms(Map<String, ModeRoomData> rooms) {
        lobbySummaryState.applySnapshot(rooms, lobbySummaryState.snapshotVersion(), System.currentTimeMillis());
        selectedRoomPreviewState.syncFromLobby(lobbySummaryState, System.currentTimeMillis());
    }

    public String selectedRoom() {
        return selectedRoom;
    }

    public void setSelectedRoom(String selectedRoom) {
        this.selectedRoom = selectedRoom;
        selectedRoomPreviewState.updateSelection(selectedRoom, lobbySummaryState, System.currentTimeMillis());
    }

    public void beginSelectedRoomPreviewRosterLoad() {
        selectedRoomPreviewState.beginRosterLoading(System.currentTimeMillis());
    }

    public void updateSelectedRoomPreviewRoster(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        selectedRoomPreviewState.applyRoster(roomKey, rosterVersion, teamPlayers, System.currentTimeMillis());
    }

    public String joinedRoom() {
        return joinedRoom;
    }

    public RoomViewContext joinedView() { return joinedView; }

    public void setJoinedRoom(String joinedRoom) {
        this.joinedRoom = joinedRoom;
        this.joinedView = ClientRoomViews.forRoom(joinedRoom);
        if (joinedRoom == null || joinedRoom.isBlank()) {
            joinedRoomLiveState.clear();
            return;
        }
        joinedRoomLiveState.setRoomKey(joinedRoom);
    }

    public Map<String, List<PlayerInfo>> teamPlayers() {
        return joinedRoomLiveState.teamPlayers();
    }

    // Legacy entry point. The packet handler has already updated ClientMatchState.
    public void setTeamPlayers(Map<String, List<PlayerInfo>> teamPlayers) {
        joinedRoomLiveState.refreshFromClientState();
    }

    public void clearTeamPlayers() {
        joinedRoomLiveState.clear();
        if (joinedRoom != null && !joinedRoom.isBlank()) {
            joinedRoomLiveState.setRoomKey(joinedRoom);
        }
    }

    public boolean restoreJoinedRoomFromClientState() {
        if (joinedRoom != null && !joinedRoom.isBlank()) {
            return false;
        }
        String clientRoomContext = ClientRoomViews.currentRoomKey();
        if (clientRoomContext == null || clientRoomContext.isBlank() || !matchesModeFilter(clientRoomContext)) {
            return false;
        }
        setJoinedRoom(clientRoomContext);
        return true;
    }

    public void refreshJoinedRoomLiveState() {
        restoreJoinedRoomFromClientState();
        if (joinedRoom == null || joinedRoom.isBlank()) {
            joinedRoomLiveState.clear();
            return;
        }
        joinedRoomLiveState.setRoomKey(joinedRoom);
        joinedRoomLiveState.refreshFromClientState();
    }

    /** A restored membership needs one resync. A normal tick or a transfer uses the existing packet flow. */
    public boolean syncJoinedRoom(boolean refreshExisting) {
        if (joinedRoom == null || joinedRoom.isBlank()) {
            if (!restoreJoinedRoomFromClientState()) {
                if (refreshExisting) sanitizeModeFilter();
                return false;
            }
            if (selectedRoom == null || selectedRoom.isBlank()) setSelectedRoom(joinedRoom);
            refreshJoinedRoomLiveState();
            if (refreshExisting) sanitizeModeFilter();
            return true;
        }

        sanitizeModeFilter();
        if (!refreshExisting || joinedRoom == null) return false;
        String current = ClientRoomViews.currentRoomKey();
        if (current != null && !current.isBlank() && !current.equals(joinedRoom)) {
            if (!matchesModeFilter(current)) {
                clearFilteredRoom();
                return false;
            }
            setJoinedRoom(current);
        }
        refreshJoinedRoomLiveState();
        return false;
    }

    public void sanitizeModeFilter() {
        if (modeFilter == null) return;
        if (joinedRoom != null && !joinedRoom.isBlank() && !matchesModeFilter(joinedRoom)) clearFilteredRoom();
        if (selectedRoom != null && !selectedRoom.isBlank() && !matchesModeFilter(selectedRoom)) setSelectedRoom(null);
        if ((selectedRoom == null || selectedRoom.isBlank()) && joinedRoom != null && !joinedRoom.isBlank()) {
            setSelectedRoom(joinedRoom);
        }
    }

    private void clearFilteredRoom() {
        if (joinedRoom.equals(selectedRoom)) setSelectedRoom(null);
        setJoinedRoom(null);
    }

    public String currentRoomState(String fallbackPhase) {
        return ModeRoomStateEvaluator.currentRoomState(
                joinedRoom,
                rooms(),
                joinedRoomLiveState.phase(),
                fallbackPhase);
    }
}
