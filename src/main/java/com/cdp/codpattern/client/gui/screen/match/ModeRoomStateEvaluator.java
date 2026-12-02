package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ModeRoomStateEvaluator {
    private ModeRoomStateEvaluator() {
    }

    public static String currentRoomState(
            String joinedRoom,
            Map<String, ModeRoomData> rooms,
            String livePhase,
            String fallbackPhase
    ) {
        if (joinedRoom == null) {
            return null;
        }
        if (livePhase != null && !livePhase.isBlank()) {
            return livePhase;
        }
        ModeRoomData joined = rooms.get(joinedRoom);
        if (joined != null) {
            return joined.state;
        }
        return fallbackPhase;
    }

    public static boolean isTeamSwitchAllowed(String currentRoomState) {
        return "WAITING".equals(currentRoomState);
    }

    public static boolean canStartVote(String currentRoomState) {
        return "WAITING".equals(currentRoomState);
    }

    public static boolean canEndVote(String currentRoomState) {
        return "WARMUP".equals(currentRoomState) || "PLAYING".equals(currentRoomState);
    }

    public static boolean actionAllowed(ModeCapability action, String phase, ModeRuntimeStateSnapshot viewerState) {
        if (viewerState != null) {
            var availability = viewerState.actionAvailability(action);
            if (availability.isPresent()) return availability.get();
        }
        return switch (action) {
            case TEAM_SELECTION -> isTeamSwitchAllowed(phase);
            case READY_STATE -> "WAITING".equals(phase);
            case START_VOTE -> canStartVote(phase);
            case END_VOTE -> canEndVote(phase);
            default -> false;
        };
    }

    public static boolean isLocalPlayerReady(UUID localPlayerId, Map<String, List<PlayerInfo>> teamPlayers) {
        if (localPlayerId == null) {
            return false;
        }
        for (List<PlayerInfo> players : teamPlayers.values()) {
            for (PlayerInfo info : players) {
                if (info.uuid().equals(localPlayerId)) {
                    return info.isReady();
                }
            }
        }
        return false;
    }
}
