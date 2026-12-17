package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.compat.fpsmatch.data.CodTdmMapData;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.Level;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

import static com.cdp.codpattern.app.tdm.model.TdmTeamNames.KORTAC;
import static com.cdp.codpattern.app.tdm.model.TdmTeamNames.SPECGRU;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class TdmTeamStorageGameTests {
    @GameTest(template = "empty", batch = "tdm_team_storage")
    public static void restoreTeamsByIdAndPreserveMissingAddon(GameTestHelper helper) {
        var level = helper.getLevel();
        var legacy = JsonParser.parseString("""
                {
                  "mapName":"legacy", "levelName":"%s",
                  "areaData":{"Position1":[0,60,0],"Position2":[10,80,10]},
                  "teams":{
                    "kortac":{"name":"kortac","playerLimit":3,
                      "spawnPoints":[{"Dimension":"minecraft:overworld","Position":[1,64,3],"Yaw":90,"Pitch":-12.5}],
                      "dynamicSpawnCandidates":[{"Dimension":"minecraft:overworld","Position":[2,64,2],"Yaw":20}]},
                    "OldAddon":{"name":"OldAddon","playerLimit":9,
                      "spawnPoints":[{"Dimension":"minecraft:overworld","Position":[4,71,5],"Yaw":30,"Pitch":14}]}
                  },
                  "matchEndTeleportPoint":{"Dimension":"minecraft:the_nether","Position":[8,72,6],"Yaw":45}
                }
                """.formatted(level.dimension().location())).getAsJsonObject();
        for (String mode : List.of(BuiltInGameModes.FRONTLINE, BuiltInGameModes.TEAM_DEATHMATCH)) {
            var provider = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(mode).orElseThrow();
            String name = "storage-" + UUID.randomUUID();
            var map = (CodTdmMap) provider.createRenamed(level, legacy, name);
            try {
                var teams = map.getMapTeams();
                var team = teams.getTeamByName(KORTAC).orElseThrow();
                var profile = team.getSpawnProfile();
                helper.assertTrue(team.getPlayerLimit() == 3 && profile.initialSpawnPoints().size() == 1
                        && profile.initialSpawnPoints().get(0).getPitch() == -12.5F
                        && profile.dynamicSpawnCandidates().get(0).getPosition().equals(new BlockPos(2, 64, 2)),
                        "legacy team settings lost in " + mode);
                helper.assertTrue(teams.checkTeam(SPECGRU) && !teams.checkTeam("OldAddon")
                        && !map.readPort().getTeamScoresSnapshot().containsKey("OldAddon"),
                        "only registered teams may participate");
                for (var registered : TeamRegistry.current().forMode(mode)) {
                    if (!KORTAC.equals(registered.name())) {
                        var added = teams.getTeamByName(registered.name()).orElseThrow();
                        helper.assertTrue(added.getPlayerLimit() == registered.maxPlayers()
                                && added.getSpawnPointsData().isEmpty(), "missing profile must use registered defaults");
                    }
                }
                helper.assertTrue(map.readPort().matchEndTeleportPoint().orElseThrow().getDimension().equals(Level.NETHER),
                        "cross-dimension end point lost");

                var snapshot = provider.capturePayload(map);
                team.resetSpawnPointData();
                provider.applyPayload(map, snapshot);
                helper.assertTrue(team == teams.getTeamByName(KORTAC).orElseThrow()
                        && profile.equals(team.getSpawnProfile()), "restore must reuse the registered team");
                var saved = provider.captureDefinition(map);
                var inactive = MapDefinitionCodec.decode(CodTdmMapData.TeamData.CODEC,
                        saved.getAsJsonObject("teams").getAsJsonObject("OldAddon"));
                helper.assertTrue(inactive.playerLimit() == 9 && inactive.initialSpawnPoints().get(0).getPitch() == 14,
                        "missing addon must not lose its team settings");
                var copy = provider.createRenamed(level, saved, name + "-copy");
                try {
                    helper.assertTrue(MapDefinitionCodec.withName(saved, copy.getMapName()).equals(provider.captureDefinition(copy)),
                            "second save must preserve the complete map definition");
                } finally {
                    provider.retire(copy);
                }
            } finally {
                provider.retire(map);
            }
        }
        helper.succeed();
    }
}
