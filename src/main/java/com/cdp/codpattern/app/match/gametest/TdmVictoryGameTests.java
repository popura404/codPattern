package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.tdm.service.TdmSettlementTiming;
import com.cdp.codpattern.compat.fpsmatch.map.CodTacticalTdmMap;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.google.gson.JsonParser;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.TeamSpawnProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.cdp.codpattern.app.tdm.model.TdmTeamNames.KORTAC;
import static com.cdp.codpattern.app.tdm.model.TdmTeamNames.SPECGRU;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class TdmVictoryGameTests {
    /** No overrides on either room. Players use the existing test connection and online lookup. */
    @GameTest(template = "empty", batch = "tdm_live_rounds", timeoutTicks = 300)
    public static void combatRespawnAndBothEndPaths(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var origin = helper.absolutePos(BlockPos.ZERO).atY(level.getMaxBuildHeight() - 46);
        var pads = List.of(origin, origin.east(6), origin.south(5), origin.offset(6, 0, 5), origin.north(3));
        for (var pad : pads) {
            helper.assertTrue(level.hasChunkAt(pad) && level.isEmptyBlock(pad.below()) && level.isEmptyBlock(pad)
                    && level.isEmptyBlock(pad.above()), "Expected a loaded, empty test pad at " + pad);
        }
        try {
            for (var pad : pads) level.setBlock(pad.below(), Blocks.STONE.defaultBlockState(), 2);
            for (boolean tactical : new boolean[]{false, true}) {
                for (boolean forced : new boolean[]{false, true}) liveRound(helper, tactical, forced, pads);
            }
        } finally {
            for (var pad : pads) level.setBlock(pad.below(), Blocks.AIR.defaultBlockState(), 2);
        }
        helper.succeed();
    }

    private static void liveRound(GameTestHelper helper, boolean tactical, boolean forced, List<BlockPos> pads)
            throws Exception {
        var level = helper.getLevel();
        var server = level.getServer();
        var name = "live-" + UUID.randomUUID().toString().substring(0, 8);
        var bounds = new AreaData(pads.get(0).below(), pads.get(3).above(3));
        var map = tactical ? new CodTacticalTdmMap(level, name, bounds) : new CodTdmMap(level, name, bounds);
        var service = RoomTerminationService.get(server);
        var room = RoomTerminationService.id(map);
        var red = MapDeletionGameTests.player(helper);
        var blue = MapDeletionGameTests.player(helper);
        var home = red.blockPosition();
        var read = map.readPort();
        var points = pads.stream().map(p -> new SpawnPointData(level.dimension(), p, 40, 0)).toList();
        var kortac = map.getMapTeams().getTeamByName(KORTAC).orElseThrow();
        var specgru = map.getMapTeams().getTeamByName(SPECGRU).orElseThrow();
        kortac.restoreSettings(4, new TeamSpawnProfile(List.of(points.get(0)), List.of(points.get(2))));
        specgru.restoreSettings(4, new TeamSpawnProfile(List.of(points.get(1)), List.of(points.get(3))));
        map.setMatchEndTeleportPoint(points.get(4));
        var core = FPSMCore.getInstance();
        core.registerMap(map.getGameType(), map);
        try {
            MapDeletionGameTests.online(red, true);
            MapDeletionGameTests.online(blue, true);
            for (var player : List.of(red, blue))
                player.setRespawnPosition(level.dimension(), home, 15, true, false);
            map.joinSpec(red);
            helper.assertTrue(red.isSpectator() && map.checkSpecHasPlayer(red), "spectator membership");
            helper.assertTrue(map.teams().switchTeam(red, SPECGRU) && map.teams().switchTeam(red, KORTAC),
                    "spectator admission and team change");
            map.join(SPECGRU, blue);
            helper.assertTrue(red.getTeam() == kortac.getPlayerTeam() && blue.getTeam() == specgru.getPlayerTeam()
                    && !map.checkSpecHasPlayer(red) && !red.isSpectator(), "scoreboard ownership after switch");
            var attack = level.damageSources().playerAttack(red);
            helper.assertTrue(MinecraftForge.EVENT_BUS.post(new LivingHurtEvent(blue, attack, 3)), "lobby damage");
            start(helper, map);
            helper.assertTrue(red.blockPosition().equals(pads.get(0)) && blue.blockPosition().equals(pads.get(1)),
                    "initial spawn " + red.blockPosition() + " / " + blue.blockPosition());
            var generation = service.generation(room);
            var hit = new LivingHurtEvent(blue, attack, 3);
            helper.assertFalse(MinecraftForge.EVENT_BUS.post(hit) || hit.getAmount() != 3, "enemy damage");
            blue.getInventory().setItem(8, new ItemStack(Items.STICK));
            blue.setHealth(2);
            helper.assertTrue(MinecraftForge.EVENT_BUS.post(new LivingDeathEvent(blue, attack))
                    && blue.isSpectator() && blue.getHealth() == blue.getMaxHealth()
                    && blue.getInventory().isEmpty(), "death camera, inventory and health");
            helper.assertTrue(read.getTeamScoresSnapshot().equals(Map.of(KORTAC, 1, SPECGRU, 0)), "kill score");
            int delay = Math.max(1, map.teamMatchPolicy().configuration().respawnDelayTicks());
            for (int i = 1; i < delay; i++) map.tick();
            helper.assertTrue(blue.isSpectator(), "early respawn");
            map.tick();
            var respawn = pads.get(tactical ? 3 : 1);
            helper.assertTrue(!blue.isSpectator() && blue.blockPosition().equals(respawn)
                    && read.isPlayerInvincible(blue.getUUID())
                    && MinecraftForge.EVENT_BUS.post(new LivingHurtEvent(blue, attack, 3)),
                    "respawn pad or protection " + map.getGameType() + " " + blue.blockPosition() + " expected " + respawn);
            FPSMCore.handlePlayerLogout(blue);
            MapDeletionGameTests.online(blue, false);
            map.tick();
            helper.assertTrue(map.checkGameHasPlayer(blue) && !service.playerPending(blue.getUUID()), "reconnect seat");
            MapDeletionGameTests.online(blue, true);
            FPSMCore.handlePlayerLogin(blue);
            helper.assertTrue(!blue.isSpectator() && blue.blockPosition().equals(respawn)
                    && blue.getTeam() == specgru.getPlayerTeam(), "reconnect lost placement or scoreboard");
            for (var player : List.of(red, blue)) player.getInventory().setItem(8, new ItemStack(Items.STICK));
            int score = 1;
            if (forced) {
                var report = MapManagementService.forceEnd(server.createCommandSourceStack(), room, generation);
                helper.assertTrue(report.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "admin end " + report);
                var duplicate = MapManagementService.forceEnd(server.createCommandSourceStack(), room, generation);
                helper.assertTrue(duplicate.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "end replay " + duplicate);
            } else {
                score = CodTdmConfig.getConfig().getScoreLimit();
                helper.assertTrue(score > 1 && map.actionPort().addTeamScore(KORTAC, score - 1)
                        && map.victoryGoal(), "score limit");
                map.mapTick();
                helper.assertTrue("ENDED".equals(read.phaseName()) && !read.canDealDamage(), "settlement start");
                for (int i = 1; i < TdmSettlementTiming.TOTAL_TICKS; i++) map.tick();
            }
            verifyExport(helper, map, KORTAC, forced ? "ADMIN_FORCE_END" : "NORMAL_END", Map.of(KORTAC, score, SPECGRU, 0));
            helper.assertTrue(service.terminated(room) && !service.hasLease(room) && read.isWaitingPhase()
                    && read.getTeamScoresSnapshot().equals(Map.of(KORTAC, 0, SPECGRU, 0)), "room not reset");
            for (var player : List.of(red, blue)) {
                helper.assertTrue(player.gameMode.getGameModeForPlayer() == GameType.ADVENTURE
                        && player.getInventory().isEmpty() && !service.playerPending(player.getUUID())
                        && home.equals(player.getRespawnPosition())
                        && player.position().distanceToSqr(Vec3.atBottomCenterOf(pads.get(4))) < .01,
                        "end restoration " + player.position() + " expected " + pads.get(4));
                helper.assertTrue(player.getTeam() == (player == red ? kortac : specgru).getPlayerTeam(),
                        "waiting room lost scoreboard");
                map.leave(player);
                helper.assertTrue(!map.hasRegisteredMember(player) && player.getTeam() == null, "departure membership");
            }
            System.out.println("PASS T15 " + map.getGameType() + " " + (forced ? "admin" : "normal")
                    + " score=" + score + " delay=" + delay + " spawn=" + respawn + " return=" + pads.get(4));
        } finally {
            map.resetGame();
            for (var player : List.of(red, blue)) {
                if (map.hasRegisteredMember(player)) map.leave(player);
                MapDeletionGameTests.online(player, false);
            }
            core.unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
        }
    }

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
