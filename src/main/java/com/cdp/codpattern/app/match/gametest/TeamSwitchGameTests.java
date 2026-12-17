package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.compat.fpsmatch.map.CodTacticalTdmMap;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder("codpattern_room_views")
@PrefixGameTestTemplate(false)
public final class TeamSwitchGameTests {
    private TeamSwitchGameTests() { }

    @GameTest(template = "empty", batch = "room_views")
    public static void spectatorAndTeamSwitchKeepMembershipAndRecovery(GameTestHelper helper) throws Exception {
        var area = new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8));
        String name = "switch-" + UUID.randomUUID();
        verifySwitch(helper, new CodTdmMap(helper.getLevel(), name, area));
        verifySwitch(helper, new CodTacticalTdmMap(helper.getLevel(), name, area));
        helper.succeed();
    }

    private static void verifySwitch(GameTestHelper helper, CodTdmMap map) throws Exception {
        var player = MapDeletionGameTests.player(helper);
        var origin = player.position();
        var teams = map.getMapTeams().getTeams();
        var first = teams.get(0);
        var second = teams.get(1);
        FPSMCore.getInstance().registerMap(map.getGameType(), map);
        MapDeletionGameTests.online(player, true);
        try {
            map.joinSpec(player);
            var view = ServerRoomViews.current(player);
            helper.assertTrue(view != null && map.checkSpecHasPlayer(player) && player.isSpectator(),
                    "Spectator admission must establish a room view");
            player.moveTo(origin.x + 2, origin.y, origin.z, 0, 0);
            helper.assertTrue(map.teams().switchTeam(player, first.name)
                            && !map.checkSpecHasPlayer(player) && map.checkGameHasPlayer(player)
                            && player.gameMode.getGameModeForPlayer() == GameType.ADVENTURE
                            && view.equals(ServerRoomViews.current(player)),
                    "Selecting a team must restore Adventure without leaving the room");
            helper.assertTrue(map.teams().switchTeam(player, second.name)
                            && !first.hasPlayer(player.getUUID()) && second.hasPlayer(player.getUUID())
                            && view.equals(ServerRoomViews.current(player)),
                    "Switching teams must keep the same room membership and generation");
            map.leave(player);
            helper.assertTrue(ServerRoomViews.current(player) == null && !map.hasRegisteredMember(player)
                            && player.position().distanceToSqr(origin) < 0.01
                            && player.gameMode.getGameModeForPlayer() == GameType.ADVENTURE,
                    "Leaving must restore the position captured before spectating");
        } finally {
            cleanup(map, player);
        }
    }

    @GameTest(template = "empty", batch = "room_views")
    public static void rejectedAdmissionPreservesPreviousTeamAndState(GameTestHelper helper) throws Exception {
        var player = MapDeletionGameTests.player(helper);
        var map = new CodTdmMap(helper.getLevel(), "reject-" + UUID.randomUUID(),
                new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8))) {
            boolean reject = true;
            int rejected;

            @Override public void join(String teamName, ServerPlayer member) {
                if (reject) rejected++;
                else super.join(teamName, member);
            }
        };
        var teams = map.getMapTeams().getTeams();
        var first = teams.get(0);
        var second = teams.get(1);
        FPSMCore.getInstance().registerMap(map.getGameType(), map);
        MapDeletionGameTests.online(player, true);
        try {
            map.joinSpec(player);
            var view = ServerRoomViews.current(player);
            player.getFoodData().setFoodLevel(6);
            helper.assertFalse(map.teams().switchTeam(player, first.name), "A refused spectator must not join");
            helper.assertTrue(map.rejected == 1 && player.isSpectator() && map.checkSpecHasPlayer(player)
                            && player.getFoodData().getFoodLevel() == 6 && view.equals(ServerRoomViews.current(player)),
                    "A denied switch must keep spectator membership without applying participant effects");

            map.reject = false;
            helper.assertTrue(map.teams().switchTeam(player, first.name), "The next admission should succeed");
            var previous = first.getPlayerData(player.getUUID()).orElseThrow();
            map.actionPort().setSpectatorPreferredTeam(player, second.name);
            map.reject = true;
            helper.assertFalse(map.teams().switchTeam(player, second.name), "A refused team switch must fail");
            helper.assertTrue(map.rejected == 2 && first.getPlayerData(player.getUUID()).orElse(null) == previous
                            && !second.hasPlayer(player.getUUID()) && view.equals(ServerRoomViews.current(player))
                            && map.actionPort().consumeSpectatorPreferredTeam(player).filter(second.name::equals).isPresent(),
                    "A rejected switch must preserve the existing team entry, room view and player state");
            helper.succeed();
        } finally {
            cleanup(map, player);
        }
    }

    private static void cleanup(CodTdmMap map, ServerPlayer player) throws Exception {
        if (map.hasRegisteredMember(player)) map.leave(player);
        RoomTerminationService.get(player.server).finishNormally(map);
        FPSMCore.getInstance().unregisterMap(map);
        MapDeletionGameTests.online(player, false);
        map.getMapTeams().retireCreatedScoreboardTeams();
    }
}
