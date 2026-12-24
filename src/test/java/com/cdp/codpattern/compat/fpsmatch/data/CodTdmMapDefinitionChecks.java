package com.cdp.codpattern.compat.fpsmatch.data;

import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.config.storage.MapStorageRegistration;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.data.save.SaveHolder;

import java.io.IOException;

/** Executed after vanilla registry bootstrap by Phase0MainDataFixtureCompatTest. */
public final class CodTdmMapDefinitionChecks {
    private static final String SAMPLE = """
            {"mapName":"old","gameType":"cdptdm","schemaVersion":1,"levelName":"minecraft:overworld",
             "areaData":{"Position1":[0,0,0],"z":null},"extra":[null,true,[],{},9007199254740993],
             "teams":{"legacy-red":{"name":"red","playerLimit":4,"initialSpawnPoints":[
                  {"Dimension":"minecraft:overworld","Yaw":0,"Pitch":1,"id":"first"},
                  {"Dimension":"minecraft:overworld","Yaw":0,"Pitch":2,"id":"second"}],
                  "spawnPoints":[{"Dimension":"minecraft:overworld","Yaw":90}],
                  "dynamicSpawnCandidates":[],"legacy":null}}}
            """;
    private static int checks;

    public static void run() throws Exception {
        var port = new SaveHolder.Builder<>(CodTdmMapData.MapData.CODEC).build();
        var registration = CodTdmMapDefinition.registration("frontline", "cdptdm", port);
        JsonObject previous = registration.readDefinition(SAMPLE);
        JsonObject encoded = port.encodeToJson(port.decodeFromJson(previous)).getAsJsonObject();
        JsonObject first = registration.prepareDefinition("old", previous, encoded);
        check(MapDefinitionComparison.compare(previous, first).matches(), "unchanged disk shape, alias, null and number");
        var red = encoded.getAsJsonObject("teams").getAsJsonObject("legacy-red");
        red.addProperty("playerLimit", 8);
        red.getAsJsonArray("initialSpawnPoints").remove(0);
        JsonObject edited = registration.prepareDefinition("old", previous, encoded);
        var saved = edited.getAsJsonObject("teams").getAsJsonObject("legacy-red");
        check(saved.get("playerLimit").getAsInt() == 8 && !saved.has("spawnPoints")
                        && saved.getAsJsonArray("initialSpawnPoints").get(0).getAsJsonObject().get("id").getAsString().equals("second"),
                "legacy pitch disambiguates points after deletion");
        var reloaded = registration.readDefinition(edited.toString());
        var again = registration.prepareDefinition("old", reloaded, port.encodeToJson(port.decodeFromJson(reloaded)).getAsJsonObject());
        check(MapDefinitionComparison.compare(edited, again).matches(), "second disk pass is idempotent");
        red.remove("initialSpawnPoints");
        var cleared = registration.prepareDefinition("old", previous, encoded);
        check(port.decodeFromJson(cleared).teams().get("legacy-red").initialSpawnPoints().isEmpty(), "legacy never resurrects cleared points");

        invalid(registration, SAMPLE.replace("cdptdm", "teamdeathmatch"));
        invalid(registration, SAMPLE.replace("\"schemaVersion\":1", "\"schemaVersion\":2"));
        invalid(registration, SAMPLE.replace("[0,0,0]", "[0,0]"));
        invalid(registration, SAMPLE.replace("\"Yaw\":90", "\"Yaw\":\"broken\""));
        invalid(registration, SAMPLE.replace("\"legacy\":null", "\"legacy\":null,\"legacy\":3"));
        invalid(registration, SAMPLE.replace("\"legacy\"", "legacy"));
        invalid(registration, SAMPLE + "{}");
        rejected(() -> registration.prepareDefinition("other", previous, encoded), "refuse wrong identity");
        var duplicate = registration.readDefinition(SAMPLE.replace("\"Pitch\":1", "\"Pitch\":2"));
        var reduced = port.encodeToJson(port.decodeFromJson(duplicate)).getAsJsonObject();
        reduced.getAsJsonObject("teams").getAsJsonObject("legacy-red").getAsJsonArray("initialSpawnPoints").remove(0);
        rejected(() -> registration.prepareDefinition("old", duplicate, reduced), "no index-based duplicate reassignment");
        check(MapDefinitionComparison.compare(previous, registration.readDefinition(SAMPLE)).matches(), "source remains detached");
        System.out.println("PASS disk map definition (" + checks + " assertions)");
    }

    private static void invalid(MapStorageRegistration registration, String text) {
        rejected(() -> registration.readDefinition(text), "damaged definition accepted");
    }

    private static void rejected(Checked action, String message) {
        try { action.run(); }
        catch (IOException | IllegalArgumentException | IllegalStateException expected) { checks++; return; }
        throw new AssertionError(message);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }

    private interface Checked { void run() throws IOException; }
}
