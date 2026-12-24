package com.cdp.codpattern.fixture.team;

import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.app.tdm.service.TdmSettlementTiming;
import com.cdp.codpattern.compat.fpsmatch.map.CodTacticalTdmMap;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.google.gson.JsonParser;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.cdp.codpattern.app.match.BuiltInGameModes.FRONTLINE;
import static com.cdp.codpattern.app.match.BuiltInGameModes.TEAM_DEATHMATCH;
import static com.cdp.codpattern.app.tdm.model.TdmTeamNames.KORTAC;
import static com.cdp.codpattern.app.tdm.model.TdmTeamNames.SPECGRU;
import static com.cdp.codpattern.fixture.team.TeamTestAddon.AMBER;

@GameTestHolder(TeamTestAddon.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TeamAddonGameTests {
    private static final Map<String, Integer> ZERO = Map.of(KORTAC, 0, SPECGRU, 0, AMBER, 0);

    @GameTest(template = "empty", batch = "team_fixture")
    public static void thirdTeamOnNewAndLegacyMaps(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var spawn = helper.absolutePos(new BlockPos(1, 2, 1));
        var area = new AreaData(spawn.offset(-3, -2, -3), spawn.offset(3, 3, 3));
        var provider = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(TEAM_DEATHMATCH).orElseThrow();
        String name = "teams-" + UUID.randomUUID();
        var tdm = new CodTacticalTdmMap(level, name, area);
        var frontline = new CodTdmMap(level, name, area);
        try {
            helper.assertTrue(tdm.teams().getAllTeams().stream().map(TeamDescriptor::teamName).toList()
                    .equals(List.of(KORTAC, SPECGRU, AMBER)) && ZERO.equals(tdm.teams().scores()), "New TDM roster");
            helper.assertTrue(frontline.teams().scores().equals(Map.of(KORTAC, 0, SPECGRU, 0))
                    && !frontline.getMapTeams().checkTeam(AMBER)
                    && TeamRegistry.current().rules(FRONTLINE).killPoints(KORTAC, SPECGRU) == 1,
                    "The extension must not change Frontline");
        } finally {
            provider.retire(tdm);
            frontline.getMapTeams().retireCreatedScoreboardTeams();
        }

        var legacy = JsonParser.parseString("""
                {
                  "mapName":"old", "levelName":"%s",
                  "areaData":{"Position1":[0,60,0],"Position2":[10,80,10]},
                  "teams":{
                    "kortac":{"name":"kortac","playerLimit":2,"spawnPoints":[]},
                    "specgru":{"name":"specgru","playerLimit":3,"spawnPoints":[]}
                  }
                }
                """.formatted(level.dimension().location())).getAsJsonObject();
        var map = (CodTacticalTdmMap) provider.createRenamed(level, legacy, name + "-old");
        try {
            var handle = map.roomHandle();
            helper.assertTrue(map.getMapTeams().getTeamByName(AMBER).orElseThrow().getPlayerLimit() == 4
                    && map.readPort().getMaxPlayerCapacity() == 9 && ZERO.equals(map.teams().scores()),
                    "Combine saved capacities with the registered team");
            var point = new SpawnPointData(level.dimension(), spawn, 0, 0);
            map.getMapTeams().getTeams().forEach(team -> team.addSpawnPointData(point));
            map.setMatchEndTeleportPoint(point);
            helper.assertTrue(handle == map.roomHandle()
                            && handle.summaryPort().configuredEndPoint().orElseThrow().equals(point),
                    "The same room handle must reflect later map edits");
            var saved = provider.captureDefinition(map);
            var copy = provider.createRenamed(level, saved, name + "-copy");
            try {
                var renamed = ((CodTacticalTdmMap) copy).roomHandle();
                helper.assertTrue(renamed != handle && renamed.roomId().mapName().equals(name + "-copy")
                                && handle.roomId().mapName().equals(name + "-old"),
                        "A renamed map must own a separate handle and leave the source identity intact");
                helper.assertTrue(copy.getMapTeams().getTeamByName(AMBER).orElseThrow()
                        .getSpawnProfile().initialSpawnPoints().get(0).getPosition().equals(spawn),
                        "Added team spawn lost on save and reload");
            } finally {
                provider.retire(copy);
            }
            play(helper, map);
        } finally {
            provider.retire(map);
        }
        helper.succeed();
    }

    private static void play(GameTestHelper helper, CodTacticalTdmMap map) throws Exception {
        var players = List.of(MapDeletionGameTests.player(helper), MapDeletionGameTests.player(helper),
                MapDeletionGameTests.player(helper));
        var names = List.of(KORTAC, SPECGRU, AMBER);
        FPSMCore.getInstance().registerMap(TEAM_DEATHMATCH, map);
        try {
            var teams = map.teams();
            helper.assertFalse(teams.join(players.get(0), "").success()
                    || teams.join(players.get(0), "missing").success(), "Unknown IDs must not auto-join");
            for (int i = 0; i < names.size(); i++) {
                var player = players.get(i);
                MapDeletionGameTests.online(player, true);
                var result = i == 2 ? teams.autoJoin(player) : teams.join(player, names.get(i));
                helper.assertTrue(result.success() && teams.getPlayerTeam(player).orElseThrow().equals(names.get(i)),
                        "Join " + names.get(i) + ": " + result.code());
                helper.assertTrue(FPSMCore.getInstance().getMapByPlayer(player.getUUID()).orElseThrow() == map
                                && FPSMCore.getInstance().registeredRoomOf(player).orElseThrow().map() == map,
                        "Team immediately visible to match and admission lookups: " + names.get(i));
            }
            helper.assertTrue(teams.isEnemy(players.get(2), players.get(1))
                    && teams.getPlayers(AMBER).equals(List.of(players.get(2).getUUID())), "Room membership");
            helper.assertFalse(teams.switchTeam(players.get(0), AMBER), "Switch must obey balance");
            helper.assertFalse(teams.addScore(AMBER, 4) || map.forceVictory(AMBER), "Waiting room is locked");
            map.startGame();
            for (int n = 0; n < MatchOpeningTiming.beforeTeleportTicks() + MatchOpeningTiming.afterTeleportTicks(); n++)
                map.tick();
            helper.assertTrue(map.readPort().isPlayingPhase(), "Three-team start");
            map.actionPort().onPlayerKill(players.get(2), players.get(0));
            var scores = Map.of(KORTAC, 0, SPECGRU, 5, AMBER, 3);
            helper.assertTrue(!teams.addScore("unknown", 1) && teams.addScore(SPECGRU, 5)
                    && teams.scores().equals(scores), "Custom kill points and explicit points");
            helper.assertTrue(map.forceVictory(AMBER) && "ENDED".equals(map.readPort().phaseName())
                    && !map.forceVictory(SPECGRU) && teams.scores().equals(scores), "Force a trailing team to win");
            var directory = map.teamMatchPolicy().resolveMatchRecordDirectory(helper.getLevel().getServer());
            try (var files = Files.list(directory)) {
                var record = files.filter(file -> file.getFileName().toString().contains(map.getMapName()))
                        .findFirst().orElseThrow();
                var json = JsonParser.parseString(Files.readString(record)).getAsJsonObject();
                helper.assertTrue(AMBER.equals(json.get("winnerTeam").getAsString())
                        && json.getAsJsonObject("teamScores").get(AMBER).getAsInt() == 3,
                        "Exported result must contain the actual winning team and score");
            }
            for (int n = 0; n < TdmSettlementTiming.TOTAL_TICKS; n++) map.tick();
            helper.assertTrue(map.readPort().isWaitingPhase() && teams.scores().equals(ZERO),
                    "All three scores reset for the next round");
        } finally {
            map.resetGame();
            for (var player : players) {
                if (map.checkGameHasPlayer(player.getUUID())) map.leave(player);
                helper.assertTrue(FPSMCore.getInstance().registeredRoomOf(player).isEmpty(), "No membership after leave");
                MapDeletionGameTests.online(player, false);
            }
            FPSMCore.getInstance().unregisterMap(map);
        }
    }
}
