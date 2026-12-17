package com.phasetranscrystal.fpsmatch.core.map;

import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class UnteamedMembershipGameTests {
    @GameTest(template = "empty", batch = "unteamed_membership")
    public static void participantsRemainVisibleWithoutTeams(GameTestHelper helper) throws Exception {
        var player = MapDeletionGameTests.player(helper);
        var area = new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8));
        var map = new CodTdmMap(helper.getLevel(), "roster-" + UUID.randomUUID(), area);
        var other = new CodTdmMap(helper.getLevel(), "other-" + UUID.randomUUID(), area);
        var core = FPSMCore.getInstance();
        core.registerMap(map.getGameType(), map);
        var roster = map.getMapTeams();
        var scoreboard = roster.createdScoreboardTeamNames();
        var id = player.getUUID();
        try {
            MapDeletionGameTests.online(player, true);
            helper.assertTrue(!map.joinUnteamed(player) && !map.hasRegisteredMember(player),
                    "a team mode cannot use the public unteamed entry point");

            // Exercise the underlying roster directly without installing a new playable mode.
            roster.joinUnteamed(player);
            roster.joinUnteamed(player);
            helper.assertTrue(map.checkGameHasPlayer(id) && map.hasRegisteredMember(player)
                    && roster.getJoinedUUID().equals(List.of(id)) && roster.getJoinedPlayers().get(0).getOwner().equals(id)
                    && roster.getTeamByPlayer(player).isEmpty() && scoreboard.equals(roster.createdScoreboardTeamNames()),
                    "unteamed admission must not add a scoreboard team or duplicate the player");
            other.joinSpec(player);
            helper.assertTrue(!other.hasRegisteredMember(player) && core.registeredRoomOf(player).orElseThrow().map() == map,
                    "an unteamed player still belongs to exactly one room");
            map.joinSpec(player);
            helper.assertTrue(!map.checkGameHasPlayer(id) && map.checkSpecHasPlayer(player)
                    && roster.getJoinedPlayersWithSpec().equals(List.of(id)), "participant to spectator");
            roster.joinUnteamed(player);
            helper.assertTrue(!map.checkSpecHasPlayer(player) && map.checkGameHasPlayer(id), "spectator to participant");
            map.leave(player);
            helper.assertTrue(!map.hasRegisteredMember(player), "ordinary departure");
            roster.joinUnteamed(player);
            helper.assertTrue(roster.removePlayer(id) && !roster.removePlayer(id), "UUID eviction");
            roster.joinUnteamed(player);
            helper.assertTrue(roster.removeOfflinePlayers().isEmpty(), "online member retained");
            MapDeletionGameTests.online(player, false);
            helper.assertTrue(roster.removeOfflinePlayers().equals(List.of(id)) && !map.hasRegisteredMember(player),
                    "offline member removed");
        } finally {
            if (map.hasRegisteredMember(player)) map.leave(player);
            if (other.hasRegisteredMember(player)) other.leave(player);
            MapDeletionGameTests.online(player, false);
            core.unregisterMap(map);
            roster.retireCreatedScoreboardTeams();
            other.getMapTeams().retireCreatedScoreboardTeams();
        }
        helper.succeed();
    }
}
