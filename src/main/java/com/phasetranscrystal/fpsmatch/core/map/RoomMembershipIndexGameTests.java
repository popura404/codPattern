package com.phasetranscrystal.fpsmatch.core.map;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.RoomTransferRecord;
import com.cdp.codpattern.app.match.service.RoomTransferService;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchCoreGateway;
import com.cdp.codpattern.compat.fpsmatch.map.CodTacticalTdmMap;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.TeamSpawnProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class RoomMembershipIndexGameTests {
    private static final AreaData AREA = new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8));
    private static final FpsMatchCoreGateway GATEWAY = new FpsMatchCoreGateway();

    private static void compare(GameTestHelper helper, ServerPlayer player, int step) {
        var core = FPSMCore.getInstance();
        var id = player.getUUID();
        BaseMap participant = null, byId = null, viewer = null, registered = null;
        for (var group : core.getAllMaps().values()) for (var map : group) {
            if (participant == null && map.checkGameHasPlayer(player)) participant = map;
            if (byId == null && map.checkGameHasPlayer(id)) byId = map;
            if (viewer == null && (map.checkGameHasPlayer(player) || map.checkSpecHasPlayer(player))) viewer = map;
            if (registered == null && map.hasRegisteredMember(player)) registered = map;
        }
        helper.assertTrue(core.getMapByPlayer(player).orElse(null) == participant
                        && core.getMapByPlayer(id).orElse(null) == byId
                        && core.getMapByPlayerWithSpec(player).orElse(null) == viewer
                        && core.registeredRoomOf(player).map(FPSMCore.RegisteredRoom::map).orElse(null) == registered,
                "index must agree with authoritative scan at step " + step);
        helper.assertTrue(GATEWAY.isInMatch(id) == (viewer != null && core.getPlayerByUUID(id).isPresent())
                        && GATEWAY.findPlayerRoomLifecyclePort(player).orElse(null)
                            == (viewer == null ? null : ((CodTdmMap) viewer).roomHandle().lifecyclePort())
                        && GATEWAY.findParticipantRoom(player).orElse(null)
                            == (participant == null ? null : ((CodTdmMap) participant).roomHandle().summaryPort()),
                "gateway role or online status mismatch at step " + step);
    }

    @GameTest(template = "empty", batch = "membership_index")
    public static void randomizedMembershipAgreesWithinSameTick(GameTestHelper helper) throws Exception {
        var core = FPSMCore.getInstance();
        var random = new Random(0xCD01);
        var rooms = new ArrayList<CodTdmMap>();
        var players = new ArrayList<ServerPlayer>();
        try {
            for (int i = 0; i < 4; i++) {
                String name = "index-" + UUID.randomUUID();
                rooms.add(new CodTdmMap(helper.getLevel(), name, AREA));
                rooms.add(new CodTacticalTdmMap(helper.getLevel(), name, AREA));
            }
            for (var room : rooms) {
                room.actionPort().applyTeamSpawnProfile("missing", 3, TeamSpawnProfile.empty());
                core.registerMap(room.getGameType(), room);
                var alias = room instanceof CodTacticalTdmMap
                        ? BuiltInGameModes.LEGACY_CDP_TACTICAL_TDM : BuiltInGameModes.LEGACY_CDP_TDM;
                helper.assertTrue(GATEWAY.findRoomLifecyclePort(RoomId.of(alias, room.mapName)).orElseThrow()
                        == room.roomHandle().lifecyclePort() && !room.getMapTeams().checkTeam("missing"),
                        "legacy mode alias and same-name disambiguation");
                var player = MapDeletionGameTests.player(helper);
                players.add(player);
                MapDeletionGameTests.online(player, true);
            }
            for (int step = 0; step < 512; step++) {
                var player = players.get(random.nextInt(players.size()));
                var room = rooms.get(random.nextInt(rooms.size()));
                var roster = room.getMapTeams();
                var team = roster.getTeams().get(random.nextInt(2));
                int operation = random.nextInt(9);
                if (operation < 6) {
                    for (var source : rooms) source.getMapTeams().removePlayer(player.getUUID());
                }
                switch (operation) {
                    case 0 -> team.join(player);
                    case 1 -> roster.getSpectatorTeam().join(player);
                    case 2 -> roster.joinUnteamed(player);
                    case 3 -> {
                        roster.joinTeam(team.name, player);
                        player.setGameMode(GameType.SPECTATOR); // death camera retains team membership
                    }
                    case 4 -> {
                        roster.joinUnteamed(player);
                        roster.joinTeam(team.name, player);
                        roster.joinTeam(roster.getTeams().get(0).name, player);
                    }
                    case 5 -> {
                        team.join(player);
                        team.delPlayer(player.getUUID());
                        player.getScoreboard().removePlayerFromTeam(player.getScoreboardName());
                    }
                    case 6 -> MapDeletionGameTests.online(player, core.getPlayerByUUID(player.getUUID()).isEmpty());
                    case 7 -> roster.removeOfflinePlayers();
                    case 8 -> roster.leaveTeam(player);
                }
                for (var subject : players) compare(helper, subject, step);
            }
        } finally {
            for (var room : rooms) {
                for (var player : players) room.getMapTeams().leaveTeam(player);
                core.unregisterMap(room);
                room.getMapTeams().retireCreatedScoreboardTeams();
            }
            for (var player : players) MapDeletionGameTests.online(player, false);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "membership_index")
    public static void conflictsAndSameNameReplacementRespectRegistration(GameTestHelper helper) throws Exception {
        var core = FPSMCore.getInstance();
        var player = MapDeletionGameTests.player(helper);
        var first = new CodTdmMap(helper.getLevel(), "old-" + UUID.randomUUID(), AREA);
        var second = new CodTdmMap(helper.getLevel(), "second-" + UUID.randomUUID(), AREA);
        var replacement = new CodTdmMap(helper.getLevel(), first.mapName, AREA);
        MapDeletionGameTests.online(player, true);
        try {
            core.registerMap(first.getGameType(), first);
            core.registerMap(second.getGameType(), second);
            second.getMapTeams().joinUnteamed(player);
            first.getSpectatorTeam().join(player);
            compare(helper, player, 0);
            first.getMapTeams().leaveTeam(player);
            compare(helper, player, 1);
            first.getMapTeams().joinUnteamed(player);
            compare(helper, player, 2);
            core.unregisterMap(first);
            compare(helper, player, 3);
            second.getMapTeams().leaveTeam(player);
            compare(helper, player, 4);
            replacement.getMapTeams().joinUnteamed(player);
            core.registerMap(replacement.getGameType(), replacement);
            first.getMapTeams().leaveTeam(player);
            compare(helper, player, 5);
            helper.assertTrue(GATEWAY.findRoomLifecyclePort(RoomTerminationService.id(first)).orElseThrow()
                    == replacement.roomHandle().lifecyclePort(), "replacement owns the new handle");
            try (var ignored = ServerMapStorage.get(player.server).beginManagement(first.getGameType())) {
                helper.assertTrue(!GATEWAY.isInMatch(player.getUUID())
                        && core.registeredRoomOf(player).orElseThrow().map() == replacement
                        && FPSMCore.isMemberOfOtherRoom(player, RoomTerminationService.id(second)),
                        "storage restrictions hide handles without losing admission ownership");
            }
            compare(helper, player, 6);
        } finally {
            for (var map : List.of(replacement, second, first)) {
                map.getMapTeams().leaveTeam(player);
                core.unregisterMap(map);
                map.getMapTeams().retireCreatedScoreboardTeams();
            }
            MapDeletionGameTests.online(player, false);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "membership_index")
    public static void customPlayerPredicateAndInterruptedTransfer(GameTestHelper helper) throws Exception {
        var player = MapDeletionGameTests.player(helper);
        var core = FPSMCore.getInstance();
        var source = new CodTdmMap(helper.getLevel(), "source-" + UUID.randomUUID(), AREA) {
            boolean virtual = true;
            @Override public boolean checkGameHasPlayer(Player p) {
                return virtual && p == player || super.checkGameHasPlayer(p);
            }
        };
        var target = new CodTdmMap(helper.getLevel(), "target-" + UUID.randomUUID(), AREA);
        var service = RoomTerminationService.get(player.server);
        MapDeletionGameTests.online(player, true);
        try {
            core.registerMap(source.getGameType(), source);
            core.registerMap(target.getGameType(), target);
            compare(helper, player, 0);
            source.virtual = false;
            compare(helper, player, 1);
            source.joinSpec(player);
            var view = ServerRoomViews.current(player);
            source.leave(player);
            target.joinSpec(player);
            compare(helper, player, 2);
            var room = RoomTerminationService.id(target);
            service.saveRoomTransfer(player.getUUID(), new RoomTransferRecord(UUID.randomUUID(), view, room,
                    service.generation(room), null, null, RoomTransferRecord.Stage.ENTERING));
            RoomTransferService.get(player.server).tick();
            helper.assertTrue(!service.roomTransfers().containsKey(player.getUUID()) && !target.hasRegisteredMember(player)
                    && ServerRoomViews.current(player) == null, "rollback removed partial admission");
            compare(helper, player, 3);
            source.join(player);
            compare(helper, player, 4);
        } finally {
            for (var map : List.of(source, target)) {
                if (map.hasRegisteredMember(player)) map.leave(player);
                service.finishNormally(map);
                core.unregisterMap(map);
                map.getMapTeams().retireCreatedScoreboardTeams();
            }
            MapDeletionGameTests.online(player, false);
        }
        helper.succeed();
    }
}
