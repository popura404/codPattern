package com.cdp.codpattern.client.gui.screen.match;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class SelectedRoomPreviewState {
    private String roomKey;
    private ModeRoomData summarySnapshot;
    private long lastPreviewUpdatedAtMs = 0L;
    private Map<String, List<PlayerInfo>> teamPlayers = new HashMap<>();
    private int rosterVersion = 0;
    private long lastRosterUpdatedAtMs = 0L;
    private long lastRosterRequestedAtMs = 0L;
    private int requestedPlayerCount = -1;
    private boolean rosterReceived;
    private boolean rosterLoading = false;

    public void updateSelection(String selectedRoom, LobbySummaryState lobbySummaryState, long nowMs) {
        String normalizedRoom = (selectedRoom == null || selectedRoom.isBlank()) ? null : selectedRoom;
        if (!Objects.equals(roomKey, normalizedRoom)) {
            clearRoster();
        }
        roomKey = normalizedRoom;
        syncFromLobby(lobbySummaryState, nowMs);
    }

    public void syncFromLobby(LobbySummaryState lobbySummaryState, long nowMs) {
        if (roomKey == null || roomKey.isBlank()) {
            summarySnapshot = null;
            lastPreviewUpdatedAtMs = 0L;
            clearRoster();
            return;
        }
        if (lobbySummaryState == null) {
            summarySnapshot = null;
            return;
        }
        summarySnapshot = lobbySummaryState.rooms().get(roomKey);
        if (summarySnapshot != null) {
            lastPreviewUpdatedAtMs = nowMs;
        } else {
            clearRoster();
        }
    }

    public void clear() {
        roomKey = null;
        summarySnapshot = null;
        lastPreviewUpdatedAtMs = 0L;
        clearRoster();
    }

    public void beginRosterLoading(long nowMs) {
        if (roomKey == null || roomKey.isBlank()) {
            return;
        }
        rosterLoading = true;
        lastRosterRequestedAtMs = nowMs;
        requestedPlayerCount = summarySnapshot == null ? -1 : summarySnapshot.playerCount;
    }

    public boolean shouldRequestRoster(long nowMs, int expectedPlayerCount, long refreshIntervalMs, long retryIntervalMs) {
        if (roomKey == null || roomKey.isBlank() || summarySnapshot == null) {
            return false;
        }
        if (rosterLoading) return nowMs - lastRosterRequestedAtMs >= retryIntervalMs;
        // A reserved offline slot belongs to the summary but has no visible preview row.
        // Compare consecutive request counts, including changes while a reply was in flight.
        return !rosterReceived || (expectedPlayerCount >= 0 && expectedPlayerCount != requestedPlayerCount)
                || nowMs - lastRosterUpdatedAtMs >= refreshIntervalMs;
    }

    public void applyRoster(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers, long nowMs) {
        // A new registration under the same key may answer our request with a reset version.
        if (this.roomKey == null || !this.roomKey.equals(roomKey)
                || (!rosterLoading && rosterReceived && rosterVersion < this.rosterVersion)) {
            return;
        }
        this.teamPlayers = teamPlayers == null ? new HashMap<>() : new HashMap<>(teamPlayers);
        this.rosterVersion = Math.max(0, rosterVersion);
        this.lastRosterUpdatedAtMs = nowMs;
        this.rosterReceived = true;
        this.rosterLoading = false;
    }

    public void clearRoster() {
        if (!teamPlayers.isEmpty()) teamPlayers = new HashMap<>();
        rosterVersion = 0;
        requestedPlayerCount = -1;
        rosterReceived = false;
        lastRosterUpdatedAtMs = 0L;
        lastRosterRequestedAtMs = 0L;
        rosterLoading = false;
    }

    public String roomKey() {
        return roomKey;
    }

    public ModeRoomData summarySnapshot() {
        return summarySnapshot;
    }

    public long lastPreviewUpdatedAtMs() {
        return lastPreviewUpdatedAtMs;
    }

    public Map<String, List<PlayerInfo>> teamPlayers() {
        return teamPlayers;
    }

    public int rosterVersion() {
        return rosterVersion;
    }

    public long lastRosterUpdatedAtMs() {
        return lastRosterUpdatedAtMs;
    }

    public boolean isRosterLoading() {
        return rosterLoading;
    }

    public boolean hasRosterSnapshot() {
        return rosterReceived;
    }

    public int totalPlayerCount() {
        int total = 0;
        for (List<PlayerInfo> players : teamPlayers.values()) {
            total += players == null ? 0 : players.size();
        }
        return total;
    }

    public boolean hasPreview() {
        return roomKey != null && !roomKey.isBlank() && summarySnapshot != null;
    }
}
