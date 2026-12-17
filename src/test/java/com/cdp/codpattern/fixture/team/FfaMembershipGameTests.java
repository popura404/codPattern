package com.cdp.codpattern.fixture.team;

import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.app.match.runtime.termination.ModeForceEndHandler;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.app.match.team.FreeForAll;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(TeamTestAddon.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FfaMembershipGameTests {
    @GameTest(template = "empty", batch = "team_fixture")
    public static void unteamedAdmissionAndIndividualScoring(GameTestHelper helper) throws Exception {
        var area = new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8));
        var map = new BaseMap(helper.getLevel(), "ffa-" + UUID.randomUUID(), area) {
            @Override public String getGameType() { return TeamTestAddon.FFA; }
            @Override public ModeForceEndHandler forceEndHandler() { throw new AssertionError("Unexpected force end"); }
            @Override public void syncToClient() {}
            @Override public void startGame() {}
            @Override public void victory() {}
            @Override public boolean victoryGoal() { return false; }
            @Override public void resetGame() {}
        };
        var players = List.of(MapDeletionGameTests.player(helper), MapDeletionGameTests.player(helper));
        var scores = new FreeForAll();
        var teams = map.getMapTeams();
        var before = teams.createdScoreboardTeamNames();
        try {
            for (var player : players) {
                MapDeletionGameTests.online(player, true);
                helper.assertTrue(map.joinUnteamed(player) && scores.join(player.getUUID())
                        && map.hasRegisteredMember(player) && ServerRoomViews.current(player) != null, "FFA admission");
            }
            UUID a = players.get(0).getUUID(), b = players.get(1).getUUID();
            helper.assertTrue(teams.getTeams().isEmpty() && teams.getJoinedUUID().equals(List.of(a, b))
                    && before.equals(teams.createdScoreboardTeamNames()), "No per-player scoreboard teams");
            helper.assertTrue(scores.recordKill(a, b) && scores.recordKill(b, a) && scores.winner().isEmpty(),
                    "Tied individual scores");
            helper.assertTrue(scores.recordKill(b, a) && scores.scores().equals(Map.of(a, 1, b, 2))
                    && scores.winner().orElseThrow().equals(b), "Individual victory");
        } finally {
            for (var player : players) {
                if (map.hasRegisteredMember(player)) map.leave(player);
                scores.leave(player.getUUID());
                MapDeletionGameTests.online(player, false);
            }
            teams.retireCreatedScoreboardTeams();
        }
        helper.assertTrue(teams.getJoinedPlayersWithSpec().isEmpty() && scores.playerCount() == 0
                && players.stream().allMatch(p -> ServerRoomViews.current(p) == null), "FFA departure");
        helper.succeed();
    }
}
