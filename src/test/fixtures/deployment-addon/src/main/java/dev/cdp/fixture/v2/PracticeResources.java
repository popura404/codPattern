package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentResources;
import com.cdp.codpattern.app.match.deployment.api.DeploymentWriter.Base;
import com.cdp.codpattern.app.match.deployment.api.DeploymentWriter.Candidate;
import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import java.io.IOException;
import java.io.StringReader;
import java.util.*;

/** This provider only plans changes. A fee record never proves ownership of a block. */
enum PracticeResources implements DeploymentResources {
    INSTANCE;

    private static final String FEES = "fees";
    private static final Map<String, String> FILES = registerFiles();
    private static Map<String, String> registerFiles() {
        var result = new LinkedHashMap<String,String>();
        result.put(FEES, "deployment/fees.json");
        // Opt-in GameTest profile. Use a separate world for the entire lifetime of this registry.
        if (Boolean.getBoolean("deployment.fixture.measure")) {
            for (int i = 0; i < 13; i++) result.put("index_" + i, "deployment/index_" + i + ".txt");
        }
        return Map.copyOf(result);
    }
    private static final Map<String, ResourceLocation> BLOCKS = Map.of(
            "device", ResourceLocation.parse("minecraft:gold_block"),
            "barrel", ResourceLocation.parse("minecraft:barrel"),
            "power", ResourceLocation.parse("minecraft:iron_block"));
    private static final TypeAdapter<JsonElement> VALUE = new Gson().getAdapter(JsonElement.class);

    @Override public Map<String, String> files() { return FILES; }
    @Override public Map<String, ResourceLocation> blocks() { return BLOCKS; }

    static boolean manages(String layer) { return layer.equals("device") || layer.equals("power"); }

    @Override public Plan prepare(Base base, Candidate candidate, Map<String, Optional<String>> previous) {
        var before = placements(base.elements());
        var after = placements(candidate.elements());
        for (var id : candidate.repairs()) {
            if (!before.containsKey(id) || !before.get(id).equals(after.get(id)))
                throw new IllegalArgumentException("Repair requires an existing unchanged placement " + id);
        }
        var fees = fees(base.elements());
        var updated = fees(candidate.elements());
        var changes = new LinkedHashMap<String, Optional<String>>();
        boolean repair = candidate.repairs().stream().anyMatch(updated::containsKey);
        if (repair || !fees.equals(updated) || candidate.touchedLayers().contains("device")
                && previous.getOrDefault(FEES, Optional.empty()).isPresent()) {
            var original = Objects.requireNonNull(previous.get(FEES), "Missing host file snapshot");
            if (original.isPresent() || !updated.isEmpty()) {
                var next = merge(original, fees, updated);
                if (!original.equals(next)) changes.put(FEES, next);
            }
        }
        // Always report both complete native layouts, even for a no-op or a missing legacy fee file.
        // Only the host can verify ownership and decide whether an explicitly repaired cell is vacant.
        if (FILES.size() > 1 && changes.containsKey(FEES)
                && (fees.containsKey("benchmark") || updated.containsKey("benchmark"))) {
            for (int i = 0; i < 13; i++) {
                String key = "index_" + i;
                var value = changes.get(FEES).map(s -> key + " " + s.length());
                if (!value.equals(previous.get(key))) changes.put(key, value);
            }
        }
        return new Plan(changes, List.copyOf(before.values()), List.copyOf(after.values()));
    }

    private static Map<String, Placement> placements(List<Element> elements) {
        var result = new LinkedHashMap<String, Placement>();
        var occupied = new HashSet<BlockPos>();
        for (Element element : elements) {
            if (!manages(element.layer())) continue;
            String kind = element.layer();
            if (kind.equals("device")) {
                var material = element.fields().getOrDefault("material", List.of());
                kind = switch (material.isEmpty() ? "gold" : material.get(0)) {
                    case "gold" -> "device";
                    case "barrel" -> "barrel";
                    default -> throw new IllegalArgumentException("Unsupported device material");
                };
            }
            var placement = new Placement(element.id(), kind, element.anchors().get("pos"));
            if (!occupied.add(placement.position()) || result.putIfAbsent(placement.owner(), placement) != null)
                throw new IllegalArgumentException("Duplicate native placement " + element.id());
        }
        return result;
    }

    private record Fee(int price, List<Integer> prices) {
        void write(JsonObject row) {
            row.addProperty("price", price);
            var cells = new JsonArray();
            prices.forEach(cells::add);
            row.add("prices", cells);
        }

        void verify(JsonObject row) {
            var cells = row.getAsJsonArray("prices");
            if (!integerEquals(row.get("price"), price) || cells == null || cells.size() != prices.size())
                throw new IllegalArgumentException("Mismatched device fee");
            for (int i = 0; i < cells.size(); ++i)
                if (!integerEquals(cells.get(i), prices.get(i))) throw new IllegalArgumentException("Mismatched fee tier");
        }
    }

    private static boolean integerEquals(JsonElement value, int expected) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                && value.getAsBigDecimal().intValueExact() == expected;
    }

    private static Map<String, Fee> fees(List<Element> elements) {
        var result = new LinkedHashMap<String, Fee>();
        for (Element element : elements) {
            if (element.layer().equals("device")) {
                var fields = element.fields();
                var prices = fields.getOrDefault("prices", List.of()).stream().map(Integer::parseInt).toList();
                result.put(element.id(), new Fee(Integer.parseInt(fields.get("price").get(0)), prices));
            }
        }
        return result;
    }

    private static Optional<String> merge(Optional<String> original, Map<String, Fee> before, Map<String, Fee> after) {
        JsonObject document;
        JsonObject rows;
        if (original.isPresent()) {
            document = parse(original.get());
            rows = document.getAsJsonObject("devices");
            if (!integerEquals(document.get("schemaVersion"), 1) || rows == null || !rows.keySet().equals(before.keySet()))
                throw new IllegalArgumentException("Unknown or stale device fee definition");
            before.forEach((id, fee) -> fee.verify(rows.getAsJsonObject(id)));
            if (before.equals(after)) return original;
            rows.keySet().removeIf(id -> !after.containsKey(id));
        } else {
            document = new JsonObject();
            document.addProperty("schemaVersion", 1);
            rows = new JsonObject();
            document.add("devices", rows);
        }
        for (var entry : after.entrySet()) {
            var id = entry.getKey();
            if (!rows.has(id)) rows.add(id, new JsonObject());
            if (original.isEmpty() || !entry.getValue().equals(before.get(id)))
                entry.getValue().write(rows.getAsJsonObject(id));
        }
        // Do not delete a document with extensions owned by another component.
        if (rows.size() == 0 && document.size() == 2) return Optional.empty();
        return Optional.of(document.toString());
    }

    private static JsonObject parse(String text) {
        try (var reader = new JsonReader(new StringReader(text))) {
            var document = unique(reader, 0).getAsJsonObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("Trailing fee data");
            return document;
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Invalid fee file", invalid);
        }
    }

    // Reject duplicate names even inside opaque fields instead of silently discarding their values.
    private static JsonElement unique(JsonReader reader, int depth) throws IOException {
        if (depth > 64) throw new IOException("Excessive fee nesting");
        if (reader.peek() == JsonToken.BEGIN_OBJECT) {
            var result = new JsonObject();
            reader.beginObject();
            while (reader.hasNext()) {
                var key = reader.nextName();
                if (result.has(key)) throw new IOException("Duplicate key at " + reader.getPath());
                result.add(key, unique(reader, depth + 1));
            }
            reader.endObject();
            return result;
        }
        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
            var result = new JsonArray();
            reader.beginArray();
            while (reader.hasNext()) result.add(unique(reader, depth + 1));
            reader.endArray();
            return result;
        }
        return VALUE.read(reader);
    }
}
