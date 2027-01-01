package com.cdp.codpattern.compat.fpsmatch.data;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceProvider;
import com.google.gson.JsonObject;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import com.phasetranscrystal.fpsmatch.core.data.TeamSpawnProfile;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import com.phasetranscrystal.fpsmatch.core.map.BaseTeam;
import org.slf4j.Logger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;

public final class CodMapPersistence {
    private static final Logger LOGGER = LogUtils.getLogger();

    // V1 team settings can be changed in memory and saved by a later management operation.
    // Keep the last loaded or published native values, including pitch, under this instance only.
    private record Source(byte[] teams, String settings) {
        static Source of(CodTdmMapData.MapData data) {
            var settings = new CodTdmMapData.MapData(data.mapName(), data.levelName(), data.areaData(),
                    Map.of(), data.matchEndTeleportPoint());
            return new Source(teamDigest(data.teams()),
                    MapDefinitionCodec.encode(CodTdmMapData.MapData.CODEC, settings).toString());
        }
    }
    private static final Map<BaseMap, Source> SAVED = new WeakHashMap<>();

    static void remember(BaseMap map, CodTdmMapData.MapData data) {
        SAVED.put(map, Source.of(data));
    }

    static void remember(BaseMap map, CodTacticalTdmMapData.MapData data) {
        remember(map, new CodTdmMapData.MapData(data.mapName(), data.levelName(), data.areaData(),
                data.teams(), data.matchEndTeleportPoint()));
    }

    /** A shutdown write may include unsaved V1 edits, but cannot erase an external change. */
    public static void requireBatchSource(String mode, String name, JsonObject previous) {
        if (!BuiltInGameModes.FRONTLINE.equals(mode) && !BuiltInGameModes.TEAM_DEATHMATCH.equals(mode)) return;
        var map = FPSMCore.getInstance().getMapByTypeWithName(mode, name).orElseThrow();
        var baseline = SAVED.get(map);
        if (baseline == null && previous == null) return;
        if (baseline != null && previous != null) {
            var disk = Source.of(MapDefinitionCodec.decode(CodTdmMapData.MapData.CODEC, previous));
            if (disk.settings.equals(baseline.settings) && MessageDigest.isEqual(disk.teams, baseline.teams)) return;
        }
        throw new IllegalStateException("V1 map changed outside editor: " + mode + "/" + name);
    }

    private static byte[] teamDigest(Map<String, CodTdmMapData.TeamData> teams) {
        var byName = new TreeMap<String, JsonObject>();
        for (var team : teams.values()) {
            if (byName.put(team.name(), MapDefinitionCodec.encode(CodTdmMapData.TeamData.CODEC, team)) != null)
                throw new IllegalArgumentException("Duplicate persisted team " + team.name());
        }
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            for (var value : byName.values()) {
                hash.update(value.toString().getBytes(StandardCharsets.UTF_8));
                hash.update((byte) 0);
            }
            return hash.digest();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static boolean unchangedTeams(BaseMap map, JsonObject source) {
        var baseline = SAVED.get(map);
        return baseline != null && MessageDigest.isEqual(baseline.teams,
                teamDigest(MapDefinitionCodec.decode(CodTdmMapData.MapData.CODEC, source).teams()));
    }

    /** Validate before PREPARED. The commit callback only swaps an already computed baseline. */
    public static Runnable preparePointCommit(BaseMap map, JsonObject expected) {
        if (!SAVED.containsKey(map)) return () -> {};
        var next = Source.of(MapDefinitionCodec.decode(CodTdmMapData.MapData.CODEC, expected));
        return () -> SAVED.put(map, next);
    }

    private CodMapPersistence() {
    }

    public static void saveMap(BaseMap map) {
        if (map == null) {
            throw new IllegalArgumentException("Cannot persist null map");
        }
        FPSMCore core = FPSMCore.getInstance();
        try {
            ModeMapPersistenceProvider provider = ModeMapPersistenceRegistry.find(map.getGameType())
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Unsupported map type: " + map.getClass().getName()));
            provider.save(map, core.getFPSMDataManager());
            return;
        } catch (RuntimeException e) {
            LOGGER.error("Failed to persist map {}/{}", map.getGameType(), map.getMapName(), e);
            throw e;
        }
    }

    public static void saveMapOrRollback(BaseMap map, Runnable rollback) {
        try {
            saveMap(map);
        } catch (RuntimeException e) {
            if (rollback != null) {
                rollback.run();
            }
            throw e;
        }
    }

    public static void restoreSpawnProfile(BaseMap map, BaseTeam team, TeamSpawnProfile previousProfile) {
        if (team == null) {
            return;
        }
        team.setSpawnProfile(previousProfile);
        team.clearPlayerSpawnPointAssignments();
        if (map != null && map.isStart) {
            team.assignNextSpawnPoints(SpawnPointKind.INITIAL);
        }
    }
}
