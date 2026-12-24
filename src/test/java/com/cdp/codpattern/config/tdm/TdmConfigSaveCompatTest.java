package com.cdp.codpattern.config.tdm;

import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class TdmConfigSaveCompatTest {
    private TdmConfigSaveCompatTest() {}

    public static void verify(Path dir) throws Exception {
        Path file = dir.resolve("config.json");
        try {
            CodTdmConfig.loadFile(file);
            if (!Files.isRegularFile(file)) throw new AssertionError("missing initial rules");
            Files.writeString(file, "{\"markerFocusRequiredTicks\":20,\"test\":null}");
            CodTdmConfig.loadFile(file);
            if (CodTdmConfig.getConfig().getMarkerFocusRequiredTicks() != 8) throw new AssertionError("migration");
            CodTdmConfig.getConfig().setMarkerFocusRequiredTicks(20);
            CodTdmConfig.saveFile(file);
            CodTdmConfig.loadFile(file);
            String valid = Files.readString(file);
            if (CodTdmConfig.getConfig().getMarkerFocusRequiredTicks() != 20
                    || !JsonParser.parseString(valid).getAsJsonObject().has("test")) {
                throw new AssertionError("rule override after version stamp");
            }
            CodTdmConfig.getConfig().setMarkerBarMaxDistance(Double.NaN);
            try {
                CodTdmConfig.saveFile(file);
                throw new AssertionError("invalid value accepted");
            } catch (IllegalArgumentException expected) {
                if (!CodTdmConfig.pendingWrite() || !valid.equals(Files.readString(file))) {
                    throw new AssertionError("encoding failure discarded edits or damaged file");
                }
            }
            CodTdmConfig.getConfig().setMarkerBarMaxDistance(67);
            CodTdmConfig.saveFile(file);
            if (CodTdmConfig.pendingWrite()) throw new AssertionError("retry not marked saved");
            for (String broken : new String[]{"null", "{", ""}) {
                Files.writeString(file, broken);
                try {
                    CodTdmConfig.loadFile(file);
                    throw new AssertionError("broken rules were loaded");
                } catch (IOException | com.google.gson.JsonParseException expected) {
                    try {
                        CodTdmConfig.saveFile(file);
                        throw new AssertionError("broken rules overwritten");
                    } catch (IllegalStateException blocked) {
                        if (!broken.equals(Files.readString(file))) throw new AssertionError("original lost");
                    }
                }
            }
            Path other = dir.resolve("other.json");
            CodTdmConfig.loadFile(other);
            try {
                CodTdmConfig.saveFile(file);
                throw new AssertionError("stale save path accepted");
            } catch (IllegalStateException expected) {
                if (!Files.readString(file).isEmpty()) throw new AssertionError("stale rules overwritten");
            }
            System.out.println("PASS TDM defaults, one-time migration, failed encoding, repair and path isolation");
        } finally {
            CodTdmConfig.clear();
        }
    }
}
