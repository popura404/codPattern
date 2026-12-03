package com.cdp.codpattern.client;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.gui.minimap.MinimapClient;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class ClientModeRuntimeState {
    private static final Map<String, ModeRuntimeStateSnapshot> SNAPSHOTS_BY_ROOM = new HashMap<>();

    private ClientModeRuntimeState() {
    }

    public static void update(ModeRuntimeStateSnapshot snapshot) {
        updateIfFresh(snapshot);
    }

    public static boolean updateIfFresh(ModeRuntimeStateSnapshot snapshot) {
        if (snapshot == null || snapshot.roomKey().isBlank()) {
            return false;
        }
        ModeRuntimeStateSnapshot previous = SNAPSHOTS_BY_ROOM.get(snapshot.roomKey());
        if (previous != null && snapshot.revision() < previous.revision()) {
            return false;
        }
        if (previous != null && !previous.phaseKey().equals(snapshot.phaseKey())) {
            DamageDirectionClient.clearRoom(snapshot.roomKey());
        }
        // The first lobby snapshot may arrive after a mode has already requested the map.
        boolean returnedToLobby = "WAITING".equals(snapshot.phaseKey()) && previous != null;
        if (("ENDED".equals(snapshot.phaseKey()) || returnedToLobby)
                && (previous == null || !snapshot.phaseKey().equals(previous.phaseKey()))) {
            MinimapClient.endMatch(snapshot.roomKey());
        }
        SNAPSHOTS_BY_ROOM.put(snapshot.roomKey(), snapshot);
        return true;
    }

    public static Optional<ModeRuntimeStateSnapshot> snapshot(String roomKey) {
        if (roomKey == null || roomKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(SNAPSHOTS_BY_ROOM.get(roomKey));
    }

    /** Only an accepted phase of the player's own room can restrict the native TaCZ screen. */
    public static boolean restrictsNativeRefit() {
        return snapshot(ClientRoomViews.currentRoomKey()).map(view -> switch (view.phaseKey()) {
            case "COUNTDOWN", "WARMUP", "PLAYING", "ROUND_RESOLVED", "ROUND_END", "ENDED",
                    "OPENING_COUNTDOWN", "INTERMISSION", "WAVE_ACTIVE", "VICTORY", "FAILED", "ENDING" -> true;
            default -> false;
        }).orElse(false);
    }

    /** The accepted phase frame already orders these hints; its existing handler owns HUD and dialog transitions. */
    public static void applyPhaseActions(ModeRuntimeStateSnapshot view) {
        SNAPSHOTS_BY_ROOM.put(view.roomKey(), view);
    }

    public static Map<String, ModeRuntimeStateSnapshot> snapshots() {
        return Map.copyOf(SNAPSHOTS_BY_ROOM);
    }

    public static void clear(String roomKey) {
        if (roomKey != null) {
            SNAPSHOTS_BY_ROOM.remove(roomKey);
        }
    }

    public static void clearAll() {
        SNAPSHOTS_BY_ROOM.clear();
    }
}
