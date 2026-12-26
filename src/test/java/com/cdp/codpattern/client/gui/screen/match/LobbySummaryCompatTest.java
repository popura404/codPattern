package com.cdp.codpattern.client.gui.screen.match;

import java.util.Map;

/** Deterministic lobby state checks. The renderer keys its sorted rows by published map identity. */
public final class LobbySummaryCompatTest {
    public static void main(String[] args) {
        rowMotion();
        var state = new ModeRoomSessionState((key, room) -> room.gameType.equals("frontline"));
        var lobby = state.lobbySummaryState();
        lobby.beginLoading(100);
        check(!lobby.needsRenewal(3099) && lobby.needsRenewal(3100), "retry a missing first response");
        lobby.beginLoading(3100);
        check(!lobby.needsRenewal(3101), "a retry must not repeat every tick");
        lobby.queueSnapshot(rooms(1), 21, 3200);
        check(state.applyPendingRoomList(3200) && lobby.rooms().size() == 1, "first filtered snapshot");
        var first = lobby.rooms();
        state.setSelectedRoom("frontline|same");

        for (int second = 1; second <= 60; second++) {
            long now = 3200L + second * 1000L;
            lobby.queueSnapshot(rooms(1), 21, now);
            check(!state.applyPendingRoomList(now + 60) && lobby.rooms() == first
                    && lobby.lastUpdatedAtMs() == now + 60 && !lobby.needsRenewal(now + 60),
                    "stable heartbeats refresh liveness without replacing rows");
        }
        lobby.queueSnapshot(rooms(3), 23, 64000);
        lobby.queueSnapshot(rooms(2), 22, 64030);
        lobby.queueSnapshot(rooms(3), 23, 64050);
        check(!state.applyPendingRoomList(64059) && state.applyPendingRoomList(64060)
                        && lobby.snapshotVersion() == 23 && lobby.rooms().get("frontline|same").playerCount == 3,
                "an old packet cannot replace pending data and a duplicate cannot postpone it");
        lobby.queueSnapshot(rooms(1), 21, 65000);
        check(!state.applyPendingRoomList(65060) && lobby.lastUpdatedAtMs() == 64060
                        && lobby.isStale(67060) && lobby.needsRenewal(67060),
                "a late old packet cannot renew a stale subscription");

        lobby.beginLoading(67060);
        lobby.queueSnapshot(rooms(4), 23, 67061);
        check(state.applyPendingRoomList(67061) && lobby.rooms().get("frontline|same").playerCount == 4
                && !lobby.isLoading(), "same-version manual refresh from an older server");
        lobby.queueSnapshot(rooms(5), 24, 67100);
        state.closeLobby();
        lobby.queueSnapshot(rooms(6), 25, 67200);
        check(!state.applyPendingRoomList(70000) && !lobby.needsRenewal(70000) && !lobby.hasLoaded()
                && lobby.isEmpty() && lobby.snapshotVersion() == 0 && lobby.lastUpdatedAtMs() == 0
                && state.selectedRoom() == null && !state.selectedRoomPreviewState().hasPreview(),
                "close releases the pending queue, displayed rooms, old version and preview");
        lobby.beginLoading(71000);
        lobby.queueSnapshot(rooms(7), 1, 71001);
        check(state.applyPendingRoomList(71001) && lobby.snapshotVersion() == 1
                && lobby.rooms().get("frontline|same").playerCount == 7,
                "a new world can start at one under the same room name");
        state.closeLobby();
        lobby.beginLoading(72000);
        lobby.queueSnapshot(Map.of(), 1, 72001);
        check(state.applyPendingRoomList(72001) && lobby.isEmpty() && lobby.hasLoaded(),
                "reopening can immediately publish an empty list");
        System.out.println("PASS lobby summary client lifecycle");
    }

    private static void rowMotion() {
        var motion = new LobbyModeEffects.Motion();
        motion.update(true, 1000);
        check(motion.highlight() == 0f && motion.railCoverage(false) == .45f
                && motion.railCoverage(true) == .70f, "joining changes the idle rail independently of preview");
        motion.update(true, 1085);
        float halfway = motion.highlight();
        check(halfway == .5f, "row highlight is elapsed-time based");
        motion.update(false, 1085);
        check(motion.highlight() == halfway, "reversing the pointer does not jump");
        motion.update(false, 1125);
        check(motion.highlight() > 0 && motion.highlight() < halfway, "row eases back after leaving");
        motion.update(true, 1300);
        motion.update(true, 1485);
        check(motion.highlight() == 1f && motion.railCoverage(false) == 1f && motion.railCoverage(true) == 1f,
                "both room and mode selection finish at full height");
        motion.update(false, 1485);
        motion.update(false, 4000);
        check(motion.highlight() == 0f && motion.railCoverage(false) == .45f, "a long idle frame settles exactly");
    }

    private static Map<String, ModeRoomData> rooms(int count) {
        var visible = new ModeRoomData("frontline", "same", "WAITING", count, 8, Map.of(), Map.of(), 0, true);
        var hidden = new ModeRoomData("other", "same", "WAITING", 0, 8, Map.of(), Map.of(), 0, true);
        return Map.of("frontline|same", visible, "other|same", hidden);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
