package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.app.match.management.MapMutationResources;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.google.gson.JsonParser;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Probe the existing constructor and rename guard without registering a replacement or writing a map. */
@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class MapReplacementBaselineGameTests {
    private MapReplacementBaselineGameTests() { }

    @GameTest(template = "empty", batch = "map_replacement_baseline")
    public static void sameNameCandidateKeepsOriginalLiveAndRecomputesSpectator(GameTestHelper helper) throws Exception {
        var core = FPSMCore.getInstance();
        var level = helper.getLevel();
        var scoreboard = level.getScoreboard();
        var before = new HashSet<>(scoreboard.getTeamNames());
        var originals = new ArrayList<BaseMap>();
        String name = "bounds-" + UUID.randomUUID().toString().substring(0, 8);
        var definition = JsonParser.parseString("""
                {"mapName":"%s","levelName":"%s",
                 "areaData":{"Position1":[0,60,0],"Position2":[10,80,10]},
                 "teams":{"kortac":{"name":"kortac","playerLimit":3,"spawnPoints":[
                    {"Dimension":"minecraft:overworld","Position":[1,64,3],"Yaw":90,"Pitch":-12.5}]}},
                 "matchEndTeleportPoint":{"Dimension":"minecraft:the_nether","Position":[8,72,6],"Yaw":45}}
                """.formatted(name, level.dimension().location())).getAsJsonObject();
        try {
            for (String mode : List.of(BuiltInGameModes.FRONTLINE, BuiltInGameModes.TEAM_DEATHMATCH)) {
                var source = provider(mode).createRenamed(level, definition, name);
                originals.add(source);
                core.registerMap(mode, source);
            }
            var owned = new HashSet<String>();
            for (var source : originals) {
                var names = source.getMapTeams().createdScoreboardTeamNames();
                helper.assertTrue(names.size() == source.getMapTeams().getTeams().size() + 1
                                && names.stream().noneMatch(owned::contains),
                        "same map name in the other mode must not alias any participant or spectator team");
                owned.addAll(names);
                probeCandidate(helper, source);
            }
        } finally {
            for (var source : originals) {
                core.unregisterMap(source);
                provider(source.getGameType()).retire(source);
            }
        }
        helper.assertTrue(before.equals(new HashSet<>(scoreboard.getTeamNames())), "probe leaked scoreboard teams");
        helper.succeed();
    }

    private static void probeCandidate(GameTestHelper helper, BaseMap source) throws Exception {
        var core = FPSMCore.getInstance();
        var level = helper.getLevel();
        var provider = provider(source.getGameType());
        var original = provider.captureDefinition(source);
        var changed = original.deepCopy();
        var bounds = new AreaData(new BlockPos(13, 90, 12), new BlockPos(-20, 54, -16));
        changed.add("areaData", MapDefinitionCodec.encode(AreaData.CODEC, bounds));
        var created = new ArrayList<String>();
        boolean rejected = false;
        try (var ignored = MapMutationResources.track(created::add)) {
            provider.createRenamed(level, changed, source.getMapName());
        } catch (IllegalStateException conflict) {
            rejected = conflict.getMessage().contains("Scoreboard team already exists");
        }
        helper.assertTrue(rejected && created.isEmpty(), "the rename guard must reject shared resources before acquisition");

        var owners = source.getMapTeams().createdScoreboardTeamNames();
        var candidate = provider.createRenamed(level, changed, source.getMapName());
        try {
            helper.assertTrue(core.getMapByTypeWithName(source.getGameType(), source.getMapName()).orElseThrow() == source
                            && !core.isRegistered(candidate), "constructing a candidate changed the active registry");
            var previousTeams = source.getMapTeams();
            var nextTeams = candidate.getMapTeams();
            helper.assertTrue(nextTeams.createdScoreboardTeamNames().isEmpty()
                            && nextTeams.getSpectatorTeam().getPlayerTeam() == previousTeams.getSpectatorTeam().getPlayerTeam(),
                    "reuse alone cannot transfer retirement responsibility");
            for (var team : previousTeams.getTeams()) {
                var next = nextTeams.getTeamByName(team.name).orElseThrow();
                helper.assertTrue(team != next && team.getPlayerTeam() == next.getPlayerTeam(),
                        "runtime teams must be distinct while referencing the same scoreboard entry");
            }
            helper.assertTrue(center(source).equals(new BlockPos(5, 70, 5)) && center(candidate).equals(new BlockPos(-4, 72, -2)),
                    "the spectator center must follow the new bounds with negative coordinates rounded down");
            helper.assertTrue(bounds.getBlockInclusiveAABB().getXsize() == 34 && !bounds.isBlockPosInArea(bounds.pos1()),
                    "preview includes the last selected block while runtime membership remains half-open");
            var comparison = MapDefinitionComparison.compare(changed, provider.captureDefinition(candidate));
            helper.assertTrue(comparison.matches(), "candidate changed unrelated data: " + comparison);
        } finally {
            provider.retire(candidate);
        }
        helper.assertTrue(owners.equals(source.getMapTeams().createdScoreboardTeamNames())
                        && owners.stream().allMatch(name -> level.getScoreboard().getPlayerTeam(name) != null)
                        && MapDefinitionComparison.compare(original, provider.captureDefinition(source)).matches(),
                "discarding the candidate must preserve the original definition and ownership");
    }

    private static BlockPos center(BaseMap map) {
        return map.getMapTeams().getSpectatorTeam().getSpawnPointsData().get(0).getPosition();
    }

    private static ModeMapMutationProvider provider(String mode) {
        return (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(mode).orElseThrow();
    }
}
