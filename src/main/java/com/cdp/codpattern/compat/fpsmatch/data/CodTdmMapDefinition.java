package com.cdp.codpattern.compat.fpsmatch.data;

import com.cdp.codpattern.config.storage.MapStorageRegistration;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import com.phasetranscrystal.fpsmatch.core.data.save.ISavePort;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The two built-in modes share a disk schema. Runtime codecs intentionally ignore extension fields. */
record CodTdmMapDefinition(List<String> modes, ISavePort<?> port) implements MapStorageRegistration.DefinitionPolicy {
    private static final String INITIAL = "initialSpawnPoints";
    private static final String DYNAMIC = "dynamicSpawnCandidates";
    private static final String LEGACY = "spawnPoints";
    private static final String EXIT = "matchEndTeleportPoint";
    private static final Set<String> ROOT = Set.of("mapName", "levelName", "areaData", "teams", EXIT);
    private static final Set<String> AREA = Set.of("Position1", "Position2");
    private static final Set<String> TEAM = Set.of("name", "playerLimit", INITIAL, DYNAMIC, LEGACY);
    private static final Set<String> POINT = Set.of("Dimension", "Position", "Yaw", "Pitch", "Kind");

    static MapStorageRegistration registration(String mode, String alias, ISavePort<?> port) {
        List<String> modes = List.of(mode, alias);
        return new MapStorageRegistration(mode, "codpattern", "builtin/" + mode, modes,
                new CodTdmMapDefinition(modes, port), null);
    }

    @Override
    public void accept(JsonObject json) {
        // Optional codecs can silently substitute defaults for damaged fields. Validate before any rewrite.
        if (json.has("schemaVersion") && integer(json.get("schemaVersion")) != CodTdmMapPersistenceSupport.SCHEMA_VERSION)
            throw new IllegalArgumentException("Unsupported map schemaVersion");
        if (json.has("gameType") && !modes.contains(string(json.get("gameType"))))
            throw new IllegalArgumentException("Wrong map mode");
        string(json.get("mapName"));
        dimension(json.get("levelName"));
        var area = json.getAsJsonObject("areaData");
        for (String key : AREA) position(area.get(key));
        if (present(json.get(EXIT))) point(json.getAsJsonObject(EXIT));
        Set<String> names = new HashSet<>();
        for (var entry : json.getAsJsonObject("teams").entrySet()) {
            var team = entry.getValue().getAsJsonObject();
            if (!names.add(string(team.get("name")))) throw new IllegalArgumentException("Duplicate team name");
            integer(team.get("playerLimit"));
            for (String key : List.of(INITIAL, DYNAMIC, LEGACY)) {
                for (var value : points(team, key)) point(value.getAsJsonObject());
            }
        }
        port.decodeFromJson(json);
    }

    @Override
    public void preserveExtensions(JsonObject previous, JsonObject encoded) {
        extras(previous, encoded, ROOT);
        var area = encoded.getAsJsonObject("areaData");
        var oldArea = previous.getAsJsonObject("areaData");
        extras(oldArea, area, AREA);
        for (String key : AREA) {
            if (!area.has(key) && position(oldArea.get(key)).equals(ORIGIN)) copy(oldArea, area, key);
        }
        if (present(previous.get(EXIT)) && present(encoded.get(EXIT))) {
            extras(previous.getAsJsonObject(EXIT), encoded.getAsJsonObject(EXIT), POINT);
        } else if (!encoded.has(EXIT) && !present(previous.get(EXIT))) {
            copy(previous, encoded, EXIT);
        }

        // The local team name is the runtime identity. Keep even a historical, differently spelled object key.
        var oldTeams = previous.getAsJsonObject("teams");
        Map<String, String> keys = new HashMap<>();
        oldTeams.entrySet().forEach(entry -> keys.put(entry.getValue().getAsJsonObject().get("name").getAsString(), entry.getKey()));
        var teams = new JsonObject();
        for (var entry : encoded.getAsJsonObject("teams").entrySet()) {
            var team = entry.getValue().getAsJsonObject();
            String oldKey = keys.remove(team.get("name").getAsString());
            String key = oldKey == null ? entry.getKey() : oldKey;
            if (teams.has(key)) throw new IllegalArgumentException("Conflicting team key: " + key);
            if (oldKey != null) {
                var old = oldTeams.getAsJsonObject(key);
                extras(old, team, TEAM);
                mergePoints(old, team, INITIAL);
                mergePoints(old, team, DYNAMIC);
            }
            teams.add(key, team);
        }
        if (!keys.isEmpty()) throw new IllegalArgumentException("Missing persisted teams: " + keys.keySet());
        encoded.add("teams", teams);
    }

    private static void mergePoints(JsonObject old, JsonObject team, String key) {
        boolean initial = key.equals(INITIAL);
        var prior = points(old, key);
        var legacy = initial ? points(old, LEGACY) : null;
        if (initial && prior.isEmpty()) prior = legacy;
        var current = points(team, key);
        var before = identities(prior);
        var after = identities(current);
        if (before.equals(after)) {
            // Retain the whole unchanged array, including missing vs empty, duplicate points and legacy spelling.
            copy(old, team, key);
            if (initial) copy(old, team, LEGACY);
            return;
        }
        if (initial) {
            team.remove(LEGACY); // An explicitly emptied layer must never fall back to obsolete points.
            if (prior != legacy && !current.isEmpty()) {
                for (var value : legacy) {
                    if (hasExtras(value.getAsJsonObject()))
                        throw new IllegalArgumentException("Ambiguous extensions in shadowed spawnPoints");
                }
            }
        }
        if (current.isEmpty()) return;
        Map<Point, Integer> source = new HashMap<>();
        Set<Point> ambiguous = new HashSet<>();
        Set<Point> targets = new HashSet<>();
        for (int i = 0; i < before.size(); i++) {
            if (source.put(before.get(i), i) != null) ambiguous.add(before.get(i));
        }
        for (Point id : after) if (!targets.add(id)) ambiguous.add(id);
        for (int i = 0; i < before.size(); i++) {
            var id = before.get(i);
            if (ambiguous.contains(id) && targets.contains(id) && hasExtras(prior.get(i).getAsJsonObject()))
                throw new IllegalArgumentException("Ambiguous spawn extension in " + key + ": " + id);
        }
        for (int i = 0; i < after.size(); i++) {
            Integer index = source.get(after.get(i));
            if (index != null) extras(prior.get(index).getAsJsonObject(), current.get(i).getAsJsonObject(), POINT);
        }
    }

    private static boolean hasExtras(JsonObject point) {
        return !POINT.containsAll(point.keySet());
    }

    private static void extras(JsonObject old, JsonObject target, Set<String> owned) {
        for (var entry : old.entrySet()) {
            if (!owned.contains(entry.getKey())) target.add(entry.getKey(), entry.getValue().deepCopy());
        }
    }

    private static void copy(JsonObject old, JsonObject target, String key) {
        if (old.has(key)) target.add(key, old.get(key).deepCopy());
        else target.remove(key);
    }

    private static JsonArray points(JsonObject team, String key) {
        return present(team.get(key)) ? team.getAsJsonArray(key) : new JsonArray();
    }

    private static List<Point> identities(JsonArray points) {
        var result = new ArrayList<Point>(points.size());
        for (var element : points) result.add(point(element.getAsJsonObject()));
        return result;
    }

    // Team and layer scope the key. SpawnPointData.equals omits legacy pitch, which can distinguish two entries.
    private record Point(ResourceLocation dimension, Position position, float yaw, float pitch) { }
    private record Position(int x, int y, int z) { }
    private static final Position ORIGIN = new Position(0, 0, 0);

    private static Point point(JsonObject json) {
        if (present(json.get("Kind"))) {
            String kind = string(json.get("Kind")).trim();
            if (!SpawnPointKind.fromSerializedName(kind).serializedName().equalsIgnoreCase(kind))
                throw new IllegalArgumentException("Unknown spawn kind: " + kind);
        }
        return new Point(dimension(json.get("Dimension")), position(json.get("Position")),
                angle(json.get("Yaw")), present(json.get("Pitch")) ? angle(json.get("Pitch")) : 0);
    }

    private static Position position(JsonElement value) {
        if (!present(value)) return ORIGIN;
        JsonArray array = value.getAsJsonArray();
        if (array.size() != 3) throw new IllegalArgumentException("Invalid block position");
        return new Position(integer(array.get(0)), integer(array.get(1)), integer(array.get(2)));
    }

    private static int integer(JsonElement value) {
        if (!value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Expected an integer");
        return value.getAsBigDecimal().intValueExact();
    }

    private static float angle(JsonElement value) {
        if (!value.getAsJsonPrimitive().isNumber() || !Float.isFinite(value.getAsFloat()))
            throw new IllegalArgumentException("Invalid spawn angle");
        return value.getAsFloat();
    }

    private static ResourceLocation dimension(JsonElement value) {
        var id = ResourceLocation.tryParse(string(value));
        if (id == null) throw new IllegalArgumentException("Invalid map dimension");
        return id;
    }

    private static String string(JsonElement value) {
        if (!value.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Expected a string");
        return value.getAsString();
    }

    private static boolean present(JsonElement value) { return value != null && !value.isJsonNull(); }
}
