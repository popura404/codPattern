package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.app.match.model.MetricDisplay;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomSummaryMetric;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.team.FreeForAll;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ModeRoomTeamsCompatTest {
    public static void main(String[] args) {
        RoomActionMotionTest.run();
        confirmationFeedback();
        teamPages();
        registeredScores();
        freeForAll();
        roomListUpdates();
        restoreMembership();
        liveRevisions();
    }

    private static void confirmationFeedback() {
        var ui = new ModeRoomUiState();
        var actions = new ModeRoomActionController(frontlineLobby(), ui, () -> {});
        require(ui.confirmProgress(0) < 0 && !actions.cancelConfirmation(), "no countdown during preflight");
        ui.startSwitchConfirm("frontline|b", 1000, 3000);
        require(ui.confirmProgress(900) == 1f && ui.confirmProgress(2500) == .5f
                && ui.confirmProgress(4000) == 0f, "use the authoritative confirmation window");
        require(ui.consumeExpiredConfirm(4000) == ModeRoomUiState.ConfirmAction.SWITCH_ROOM
                && ui.confirmProgress(4001) < 0, "painting progress must not consume the action");
        long now = System.currentTimeMillis();
        ui.startLeaveConfirm(now, 3000);
        require(actions.cancelConfirmation() && !actions.cancelConfirmation()
                && ui.consumeExpiredConfirm(now + 3000) == ModeRoomUiState.ConfirmAction.NONE,
                "back cancels leave exactly once");
        ui.startSwitchConfirm("frontline|c", now, 3000);
        require(actions.cancelConfirmation() && ui.confirmTargetRoom() == null && ui.confirmProgress(now) < 0,
                "back cancels a pending switch and clears its progress");
        ui.startLeaveConfirm(10, 2000);
        require(ui.confirmProgress(1010) == .5f, "leave progress uses its own duration");
        ui.reset();
        require(ui.confirmProgress(1010) < 0, "leaving the lobby clears feedback");
    }

    private static void liveRevisions() {
        var live = new JoinedRoomLiveState();
        var blue = player("blue", 1, 0);
        var red = player("red", 2, 1);
        String room = "frontline|one";
        try {
            ClientMatchState.updateTeamPlayers(room, 7, Map.of("blue", List.of(blue)));
            ClientMatchState.updateScore(Map.of("blue", 1), 0, 0, 30);
            live.refreshFromClientState(1000, 1000, 1000);
            ClientMatchState.updateTeamPlayers(room, 7, Map.of("red", List.of(red)));
            ClientMatchState.updateScore(Map.of("red", 2), 0, 0, 30);
            live.refreshFromClientState(1000, 1000, 1000);
            require(live.rosterVersion() == 7 && live.teamPlayers().equals(Map.of("red", List.of(red)))
                    && live.teamScores().equals(Map.of("red", 2)), "same millisecond full corrections replace both views");
            var roster = live.teamPlayers();
            var scores = live.teamScores();
            ClientMatchState.updateScore(Map.of("red", 2), 0, 0, 29);
            live.refreshFromClientState(1000, 2000, 1000);
            require(live.teamPlayers() == roster && live.teamScores() == scores
                    && !live.isStale(4999) && live.isStale(5000), "heartbeat changes freshness without copying data");
            live.clear();
            live.refreshFromClientState();
            require(live.teamPlayers().equals(roster) && live.teamScores().equals(scores),
                    "cleared screen re-reads unchanged client data");
            ClientMatchState.clearRoomContext();
            live.refreshFromClientState();
            require(live.teamPlayers().isEmpty() && live.teamScores().isEmpty() && live.rosterVersion() == 0,
                    "clearing client state invalidates both views");
            var emptyScores = live.teamScores();
            live.refreshFromClientState();
            require(live.teamScores() == emptyScores, "empty scores are reusable");
            ClientMatchState.updateTeamPlayers("frontline|two", 7, Map.of("blue", List.of(blue)));
            ClientMatchState.updateScore(Map.of("blue", 1), 0, 0, 30);
            live.refreshFromClientState(1000, 1000, 1000);
            require(live.teamPlayers().containsKey("blue") && live.teamScores().containsKey("blue"),
                    "wire versions can repeat in another room");
        } finally {
            ClientMatchState.clearRoomContext();
        }
    }

    private static ModeRoomSessionState frontlineLobby() {
        return new ModeRoomSessionState((key, summary) -> summary == null
                ? key.startsWith("frontline|") : "frontline".equals(summary.gameType));
    }

    private static void roomListUpdates() {
        var state = frontlineLobby();
        var lobby = state.lobbySummaryState();
        var actions = new ModeRoomActionController(state, new ModeRoomUiState(), () -> {});
        var first = new ModeRoomData("frontline", "a", "WAITING", 1, 4, Map.of(), Map.of(), 0, true);
        var second = new ModeRoomData("frontline", "b", "WAITING", 1, 4, Map.of(), Map.of(), 0, true);
        var hidden = new ModeRoomData("other", "a", "WAITING", 1, 4, Map.of(), Map.of(), 0, true);
        var source = new HashMap<>(Map.of(first.roomKey(), first, hidden.roomKey(), hidden));
        lobby.queueSnapshot(source, 1, 1000);
        source.clear();
        require(actions.flushPendingRoomList(1000) && state.rooms().equals(Map.of(first.roomKey(), first)),
                "first snapshot publishes immediately, filtered and detached from the packet");
        var previous = state.rooms();
        state.setSelectedRoom(first.roomKey());
        lobby.queueSnapshot(Map.of(first.roomKey(), first), 2, 1100);
        lobby.queueSnapshot(Map.of(second.roomKey(), second), 3, 1140);
        require(!actions.flushPendingRoomList(1199) && state.rooms() == previous && lobby.snapshotVersion() == 1,
                "a newer packet restarts the debounce window");
        require(actions.flushPendingRoomList(1200) && state.rooms() != previous && previous.containsKey(first.roomKey())
                && state.rooms().equals(Map.of(second.roomKey(), second)) && lobby.snapshotVersion() == 3
                && lobby.lastUpdatedAtMs() == 1200 && state.selectedRoom() == null,
                "publish only the latest map and clear a vanished preview");
        lobby.queueSnapshot(null, 4, 1250);
        lobby.discardPending();
        require(!actions.flushPendingRoomList(1310) && lobby.snapshotVersion() == 3, "closing discards pending data");
        lobby.queueSnapshot(null, 5, 1400);
        require(actions.flushPendingRoomList(1460) && lobby.isEmpty(), "empty update");
        lobby.queueSnapshot(Map.of(first.roomKey(), first), 6, 1461);
        require(actions.flushPendingRoomList(1461), "an empty lobby always accepts a snapshot immediately");
    }

    private static void restoreMembership() {
        UUID viewer = UUID.randomUUID();
        var a = new RoomViewContext(viewer, RoomId.of("frontline", "a"), UUID.randomUUID(), UUID.randomUUID());
        var b = new RoomViewContext(viewer, RoomId.of("frontline", "b"), UUID.randomUUID(), UUID.randomUUID());
        var other = new RoomViewContext(viewer, RoomId.of("other", "c"), UUID.randomUUID(), UUID.randomUUID());
        var state = frontlineLobby();
        ClientRoomViews.bindViewer(viewer);
        try {
            require(ClientRoomViews.change(null, a, 1) && state.syncJoinedRoom(false)
                    && a.equals(state.joinedView()) && a.room().encode().equals(state.selectedRoom()),
                    "restoring a room on screen open requests a roster");
            require(!state.syncJoinedRoom(true) && !state.syncJoinedRoom(false), "no second request on tick or resize");
            require(ClientRoomViews.change(a, b, 2) && !state.syncJoinedRoom(true)
                    && b.equals(state.joinedView()) && a.room().encode().equals(state.selectedRoom()),
                    "a transfer keeps the current preview and relies on server roster packets");
            state.setSelectedRoom(b.room().encode());
            require(ClientRoomViews.change(b, other, 3) && !state.syncJoinedRoom(true) && state.joinedRoom() == null
                    && state.selectedRoom() == null && !state.joinedRoomLiveState().hasLiveRoom()
                    && !state.syncJoinedRoom(true), "a different mode clears live controls and cannot trigger a resync");
        } finally {
            ClientRoomViews.clear();
        }
    }

    private static void teamPages() {
        for (int count : new int[]{0, 1, 2, 3, 7, 64}) {
            for (int width : new int[]{64, 115, 220, 450, 960}) {
                int start = 0;
                int index = 0;
                do {
                    var page = ModeRoomTeamPage.layout(count, index++, width, 56, 22, 3);
                    require(page.start() == start && page.end() <= count, "Skipped or duplicated team");
                    int visible = page.end() - start;
                    require(count == 0 || visible > 0, "Empty team page");
                    require(width - 2 * page.gutter() - Math.max(0, visible - 1) * 3 >= visible, "Buttons overflow");
                    if (count == 2 && width >= 115) require(visible == 2 && page.gutter() == 0, "Unnecessary pager");
                    start = page.end();
                } while (start < count);
                require(ModeRoomTeamPage.layout(count, index, width, 56, 22, 3).start() == 0, "Next wraps");
                require(ModeRoomTeamPage.layout(count, -1, width, 56, 22, 3).end() == count, "Previous wraps");
            }
        }
    }

    private static void registeredScores() {
        var z = new TeamDescriptor("z", "test.z", "test.z.short", 0xFF112233);
        var a = new TeamDescriptor("a", "test.a", "test.a.short", 0xFF445566);
        var m = new TeamDescriptor("m", "test.m", "test.m.short", 0xFF778899);
        var summary = new ModeRoomData("custom", "map", "PLAYING", 3, 6, Map.of(), Map.of("z", 0, "a", 0), 0,
                true, List.of(metric("a", 1), metric("m", 2), metric("z", 3)));
        var scores = ModeRoomTextFormatter.formatRoomScore(List.of(z, a, m), summary, Map.of("a", 9));
        require("z 3 | a 9 | m 2".equals(scores.getString()), "Use descriptor order and prefer live scores");
        require(scores.getSiblings().get(0).getStyle().getColor().getValue() == 0x112233, "Registered accent");
        require("3 | 1".equals(ModeRoomTextFormatter.formatRoomScore(List.of(z, a), summary, Map.of()).getString()),
                "Compact two-team scores");
        require("z 3".equals(ModeRoomTextFormatter.formatRoomScore(List.of(z), summary, Map.of()).getString()),
                "Explicit solo score");
        require(ModeRoomTextFormatter.formatRoomScore(List.of(), summary, Map.of("z", 4)).getString().isEmpty(),
                "No team scores for unteamed modes");
    }

    private static RoomSummaryMetric metric(String id, int value) {
        return new RoomSummaryMetric("team_score." + id, "test." + id, value, MetricDisplay.SCORE);
    }

    private static void freeForAll() {
        var bonusWinner = player("winner", 2, 3);
        var first = player("first", 5, 0);
        var second = player("second", 5, 1);
        var spectator = player("spectator", 9, 0);
        var ranked = ModeRoomRosterRenderer.rankedPlayers(Map.of(
                FreeForAll.ROSTER_KEY, List.of(bonusWinner, first, second, first), "spectator", List.of(spectator)));
        require(ranked.equals(List.of(bonusWinner, first, second)), "Full roster preserves server points order");
        var groups = ModeRoomRosterRenderer.rankedPlayers(Map.of(
                "one", List.of(second, bonusWinner), "two", List.of(first, second), "spectator", List.of(spectator)));
        require(groups.equals(List.of(first, second, bonusWinner)), "Flatten and sort legacy player groups");
    }

    private static PlayerInfo player(String name, int kills, int deaths) {
        return new PlayerInfo(UUID.randomUUID(), name, false, kills, deaths, 0, true, false, 0);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
