package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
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

import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;

import static com.cdp.codpattern.app.tdm.model.TdmTeamNames.KORTAC;
import static com.cdp.codpattern.app.tdm.model.TdmTeamNames.SPECGRU;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class TdmVictoryGameTests {
    @GameTest(template = "empty", batch = "tdm_victory")
    public static void awardPreservesScoresAndExpiresAfterSettlement(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var spawn = helper.absolutePos(new BlockPos(1, 2, 1));
        var area = new AreaData(spawn.offset(-3, -2, -3), spawn.offset(3, 3, 3));
        String name = "award-" + UUID.randomUUID();
        for (var map : new CodTdmMap[]{new CodTdmMap(level, name, area), new CodTacticalTdmMap(level, name, area)}) {
            var point = new SpawnPointData(level.dimension(), spawn, 0, 0);
            map.addTeam(KORTAC, 4).addSpawnPointData(point);
            map.addTeam(SPECGRU, 4).addSpawnPointData(point);
            map.setMatchEndTeleportPoint(point);
            var red = MapDeletionGameTests.player(helper);
            var blue = MapDeletionGameTests.player(helper);
            FPSMCore.getInstance().registerMap(map.getGameType(), map);
            try {
                MapDeletionGameTests.online(red, true);
                MapDeletionGameTests.online(blue, true);
                map.join(KORTAC, red);
                map.join(SPECGRU, blue);
                start(helper, map);
                helper.assertFalse(map.forceVictory(null) || map.forceVictory("spectator"), "invalid winner");
                boolean tied = map instanceof CodTacticalTdmMap;
                if (!tied) map.actionPort().onPlayerKill(blue, red);
                var scores = Map.of(KORTAC, 0, SPECGRU, tied ? 0 : 1);
                helper.assertTrue(scores.equals(map.readPort().getTeamScoresSnapshot()), "starting score");
                boolean accepted = tied ? map.actionPort().forceVictory(SPECGRU) : map.forceVictory(" KORTAC ");
                helper.assertTrue(accepted && "ENDED".equals(map.readPort().phaseName()), "settlement starts immediately");
                helper.assertFalse(map.forceVictory(tied ? KORTAC : SPECGRU), "award cannot be replaced");
                map.victory();
                helper.assertTrue(scores.equals(map.readPort().getTeamScoresSnapshot()), "award changed scores");
                verifyExport(helper, map, tied ? SPECGRU : KORTAC, "FORCED_VICTORY", scores);

                for (int i = 0; i < TdmSettlementTiming.TOTAL_TICKS; i++) map.tick();
                start(helper, map);
                map.victory();
                verifyExport(helper, map, "TIE", "NORMAL_END", Map.of(KORTAC, 0, SPECGRU, 0));
            } finally {
                map.resetGame();
                MapDeletionGameTests.online(red, false);
                MapDeletionGameTests.online(blue, false);
                FPSMCore.getInstance().unregisterMap(map);
            }
        }
        helper.succeed();
    }

    private static void start(GameTestHelper helper, CodTdmMap map) {
        helper.assertTrue(map.readPort().isWaitingPhase() && !map.forceVictory(KORTAC), "waiting room");
        map.startGame();
        helper.assertFalse(map.forceVictory(SPECGRU), "award during countdown");
        for (int i = 0; i < MatchOpeningTiming.beforeTeleportTicks(); i++) map.tick();
        helper.assertFalse(map.forceVictory(KORTAC), "award during warmup");
        for (int i = 0; i < MatchOpeningTiming.afterTeleportTicks(); i++) map.tick();
        helper.assertTrue(map.readPort().isPlayingPhase(), "expected a live match");
    }

    private static void verifyExport(GameTestHelper helper, CodTdmMap map, String winner, String reason,
                                     Map<String, Integer> scores) throws IOException {
        var server = helper.getLevel().getServer();
        String generation = RoomTerminationService.get(server).generation(RoomTerminationService.id(map)).toString();
        int matches = 0;
        try (var files = Files.list(map.teamMatchPolicy().resolveMatchRecordDirectory(server))) {
            for (var file : files.filter(path -> path.getFileName().toString().contains(map.mapName)).toList()) {
                var record = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                if (!generation.equals(record.get("matchGeneration").getAsString())) continue;
                matches++;
                helper.assertTrue(winner.equals(record.get("winnerTeam").getAsString()), "exported winner");
                helper.assertTrue(reason.equals(record.get("terminationReason").getAsString()), "exported reason");
                var exported = record.getAsJsonObject("teamScores");
                scores.forEach((team, score) -> helper.assertTrue(exported.get(team).getAsInt() == score, "score for " + team));
            }
        }
        helper.assertTrue(matches == 1, "exactly one export per match");
    }
}
