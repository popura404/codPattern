package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.management.MapMutationService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.compat.fpsmatch.data.CodTdmMapData;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.TeamSpawnProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.Level;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static com.cdp.codpattern.app.tdm.model.TdmTeamNames.KORTAC;
import static com.cdp.codpattern.app.tdm.model.TdmTeamNames.SPECGRU;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class TdmTeamStorageGameTests {
    @GameTest(template = "empty", batch = "tdm_team_storage")
    public static void saveEditReloadRenameExtendedMap(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var server = level.getServer();
        var storage = ServerMapStorage.get(server);
        var core = FPSMCore.getInstance();
        for (String mode : List.of(BuiltInGameModes.FRONTLINE, BuiltInGameModes.TEAM_DEATHMATCH)) {
            var provider = (ModeMapMutationProvider) ModeMapPersistenceRegistry.find(mode).orElseThrow();
            String name = "ext-" + UUID.randomUUID().toString().substring(0, 8);
            String target = name + "-new";
            var room = RoomId.of(mode, name);
            var directory = storage.migration().registration(mode).directory();
            Path source = storage.paths().map(directory, name);
            Path file = source.resolve("map.json");
            var original = JsonParser.parseString("""
                    {"mapName":"%s","levelName":"%s","schemaVersion":1,
                     "areaData":{"Position2":[10,80,10],"extra":null},
                     "extra":[{},[],null,false,"42",12345678901234567890123456789],
                     "teams":{
                       "kortac":{"name":"kortac","playerLimit":3,"extra":{"k":null},
                         "initialSpawnPoints":[],"spawnPoints":[
                            {"Dimension":"minecraft:overworld","Position":[1,64,3],"Yaw":90,"tag":"a"},
                            {"Dimension":"minecraft:overworld","Position":[2,64,3],"Yaw":20,"tag":"b"}]},
                       "Away":{"name":"Away","playerLimit":8,"extra":[],"dynamicSpawnCandidates":[
                            {"Dimension":"minecraft:overworld","Position":[7,60,4],"Yaw":4,"tag":"c"}]}},
                     "matchEndTeleportPoint":{"Dimension":"minecraft:overworld","Yaw":3,"extra":true}}
                    """.formatted(name, level.dimension().location())).getAsJsonObject();
            Files.createDirectories(source.resolve("rules"));
            Files.writeString(source.resolve("rules/custom.json"), "{\"v\":42}");
            Files.writeString(file, original.toString());
            var map = (CodTdmMap) provider.createRenamed(level, read(file), name);
            core.registerMap(mode, map);
            try {
                provider.save(map, core.getFPSMDataManager());
                var saved = read(file);
                helper.assertTrue(saved.has("extra") && MapDefinitionComparison.compare(original.get("extra"), saved.get("extra")).matches()
                                && saved.getAsJsonObject("areaData").get("extra").isJsonNull()
                                && saved.getAsJsonObject("matchEndTeleportPoint").get("extra").getAsBoolean(),
                        "disk save lost unknown fields or exact numbers in " + mode);
                var team = map.getMapTeams().getTeamByName(KORTAC).orElseThrow();
                var points = team.getSpawnProfile().initialSpawnPoints();
                team.restoreSettings(5, TeamSpawnProfile.fromLegacy(List.of(points.get(1), points.get(0))));
                map.setMatchEndTeleportPoint(null);
                provider.save(map, core.getFPSMDataManager());
                var edited = read(file);
                var red = edited.getAsJsonObject("teams").getAsJsonObject(KORTAC);
                helper.assertTrue(!edited.has("matchEndTeleportPoint") && !red.has("spawnPoints")
                                && red.getAsJsonObject("extra").get("k").isJsonNull()
                                && red.getAsJsonArray("initialSpawnPoints").get(0).getAsJsonObject().get("tag").getAsString().equals("b")
                                && red.getAsJsonArray("initialSpawnPoints").get(1).getAsJsonObject().get("tag").getAsString().equals("a"),
                        "point extras must follow identity, cleared known fields must stay cleared");
                core.unregisterMap(map);
                provider.retire(map);
                map = (CodTdmMap) provider.createRenamed(level, edited, name);
                core.registerMap(mode, map);
                var reloaded = map.getMapTeams().getTeamByName(KORTAC).orElseThrow();
                helper.assertTrue(reloaded.getPlayerLimit() == 5 && !map.getMapTeams().checkTeam("Away"),
                        "reload lost edited capacity or activated absent team");
                reloaded.resetSpawnPointData();
                var external = edited.deepCopy();
                external.getAsJsonObject("teams").getAsJsonObject(KORTAC).addProperty("playerLimit", 7);
                Files.writeString(file, external.toString());
                helper.assertTrue(MapMutationService.rename(server, room, MapManagementService.revision(server, room), target)
                                .outcome() == MapMutationService.Outcome.STALE
                                && Files.readString(file).equals(external.toString()),
                        "local spawn edits must not overwrite external team changes");
                Files.writeString(file, edited.toString());
                var result = MapMutationService.rename(server, room, MapManagementService.revision(server, room), target);
                helper.assertTrue(result.outcome() == MapMutationService.Outcome.RENAMED, "extended rename " + result);
                var replacement = core.getMapByTypeWithName(mode, target).orElseThrow();
                Path renamed = storage.paths().map(directory, target);
                Path after = renamed.resolve("map.json");
                String once = Files.readString(after);
                provider.save(replacement, core.getFPSMDataManager());
                var disk = read(after);
                var inactive = disk.getAsJsonObject("teams").getAsJsonObject("Away");
                var cleared = disk.getAsJsonObject("teams").getAsJsonObject(KORTAC);
                helper.assertTrue(!cleared.has("spawnPoints") && !cleared.has("initialSpawnPoints")
                                && !disk.has("matchEndTeleportPoint") && inactive.get("playerLimit").getAsInt() == 8
                                && inactive.getAsJsonArray("extra").isEmpty()
                                && inactive.getAsJsonArray("dynamicSpawnCandidates").get(0).getAsJsonObject().get("tag").getAsString().equals("c")
                                && MapDefinitionComparison.compare(original.get("extra"), disk.get("extra")).matches()
                                && Files.readString(renamed.resolve("rules/custom.json")).equals("{\"v\":42}")
                                && Files.readString(after).equals(once), "rename/save lost extensions or resurrected old spawns");
                var targetId = RoomId.of(mode, target);
                helper.assertTrue(MapMutationService.delete(server, targetId, MapManagementService.revision(server, targetId)).success(),
                        "extended map cleanup");
            } finally {
                for (String id : List.of(name, target)) {
                    core.getMapByTypeWithName(mode, id).ifPresent(active -> {
                        core.unregisterMap(active);
                        provider.retire(active);
                    });
                }
            }
        }
        helper.succeed();
    }

    private static JsonObject read(Path file) throws java.io.IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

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
