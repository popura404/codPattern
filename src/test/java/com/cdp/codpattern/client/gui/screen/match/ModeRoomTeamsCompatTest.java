package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.app.match.model.MetricDisplay;
import com.cdp.codpattern.app.match.model.RoomSummaryMetric;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.team.FreeForAll;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ModeRoomTeamsCompatTest {
    public static void main(String[] args) {
        teamPages();
        registeredScores();
        freeForAll();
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
