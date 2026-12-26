package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary;
import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.app.match.management.MapNameValidation;
import com.cdp.codpattern.config.storage.MapStorageRegistration;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Optional;

/** The native definition retains fields that the public editing view deliberately does not expose. */
final class PracticeData {
    static final Codec<PracticeData> CODEC = Codec.PASSTHROUGH.xmap(
            dynamic -> new PracticeData(dynamic.convert(JsonOps.INSTANCE).getValue().getAsJsonObject()),
            data -> new Dynamic<>(JsonOps.INSTANCE, data.copy()));
    static final MapStorageRegistration.DefinitionPolicy POLICY = new MapStorageRegistration.DefinitionPolicy() {
        @Override public void accept(JsonObject document) { new PracticeData(document); }

        @Override public void preserveExtensions(JsonObject previous, JsonObject encoded) {
            // Autosaves and renames never own layout or hidden rules. Reject out-of-band changes.
            for (String key : previous.keySet()) {
                if (!key.equals("mapName") && !key.equals("matchEndTeleportPoint")
                        && (!encoded.has(key) || !MapDefinitionComparison.compare(previous.get(key), encoded.get(key)).matches()))
                    throw new IllegalStateException("Practice definition changed on disk: " + key);
            }
        }
    };

    private final JsonObject definition;
    private final String name;
    private final ResourceLocation level;
    private final AreaData area;
    private final Optional<SpawnPointData> end;
    private final List<Element> elements;
    private final DeploymentSummary summary;

    PracticeData(JsonObject document) {
        definition = document.deepCopy();
        name = Codec.STRING.parse(JsonOps.INSTANCE, definition.get("mapName")).result().orElseThrow();
        var check = MapNameValidation.validate(name);
        if (!check.valid() || !check.normalized().equals(name)
                || !PracticeModule.MODE.equals(definition.get("gameType").getAsString())
                || definition.get("schemaVersion").getAsBigDecimal().intValueExact() != 1)
            throw new IllegalArgumentException("Invalid practice map identity");
        level = ResourceLocation.CODEC.parse(JsonOps.INSTANCE, definition.get("levelName")).result().orElseThrow();
        JsonObject box = definition.getAsJsonObject("areaData");
        area = new AreaData(position(box, "Position1"), position(box, "Position2"));
        if (area.pos1().getX() == area.pos2().getX() || area.pos1().getY() == area.pos2().getY()
                || area.pos1().getZ() == area.pos2().getZ()) throw new IllegalArgumentException("Empty practice bounds");
        end = Optional.ofNullable(definition.get("matchEndTeleportPoint")).map(value -> {
            JsonObject point = value.getAsJsonObject();
            if (point.has("Position")) position(point, "Position");
            ResourceLocation.CODEC.parse(JsonOps.INSTANCE, point.get("Dimension")).result().orElseThrow();
            if (point.has("Pitch")) Codec.FLOAT.parse(JsonOps.INSTANCE, point.get("Pitch")).result().orElseThrow();
            var decoded = SpawnPointData.CODEC.parse(JsonOps.INSTANCE, value).result().orElseThrow();
            if (!Float.isFinite(decoded.getYaw()) || !Float.isFinite(decoded.getPitch())
                    || point.has("Kind") && !point.get("Kind").getAsString().equals(decoded.getKind().serializedName()))
                throw new IllegalArgumentException("Invalid practice end point");
            return decoded;
        });
        var layout = PracticeDeployment.layout(definition);
        summary = PracticeDeployment.counts(layout);
        elements = PracticeDeployment.decode(layout, area, "");
        var errors = PracticeEdit.inspect(definition, area, elements);
        if (!errors.isEmpty()) throw new IllegalArgumentException("Invalid practice data: " + errors.get(0));
    }

    static PracticeData empty(String name, ResourceLocation level, AreaData area) {
        var document = new JsonObject();
        document.addProperty("schemaVersion", 1);
        document.addProperty("gameType", PracticeModule.MODE);
        document.addProperty("mapName", name);
        document.addProperty("levelName", level.toString());
        document.add("areaData", bounds(area));
        document.add("layout", new JsonObject());
        return new PracticeData(document);
    }

    static JsonObject bounds(AreaData area) {
        var box = new JsonObject();
        box.add("Position1", BlockPos.CODEC.encodeStart(JsonOps.INSTANCE, area.pos1()).result().orElseThrow());
        box.add("Position2", BlockPos.CODEC.encodeStart(JsonOps.INSTANCE, area.pos2()).result().orElseThrow());
        return box;
    }

    static BlockPos position(JsonObject object, String field) {
        var xyz = object.getAsJsonArray(field);
        if (xyz.size() != 3) throw new IllegalArgumentException("Invalid position " + field);
        for (var number : xyz) {
            if (!number.isJsonPrimitive() || !number.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException("Non-numeric position " + field);
            number.getAsBigDecimal().intValueExact();
        }
        return BlockPos.CODEC.parse(JsonOps.INSTANCE, xyz).result().orElseThrow();
    }

    PracticeData withEnd(SpawnPointData point) {
        var next = copy();
        if (point == null) {
            next.remove("matchEndTeleportPoint");
        } else {
            var value = next.has("matchEndTeleportPoint") ? next.getAsJsonObject("matchEndTeleportPoint") : new JsonObject();
            List.of("Dimension", "Position", "Yaw", "Pitch", "Kind").forEach(value::remove);
            SpawnPointData.CODEC.encodeStart(JsonOps.INSTANCE, point).result().orElseThrow().getAsJsonObject()
                    .entrySet().forEach(entry -> value.add(entry.getKey(), entry.getValue()));
            next.add("matchEndTeleportPoint", value);
        }
        return new PracticeData(next);
    }

    String name() { return name; }
    ResourceLocation level() { return level; }
    AreaData area() { return area; }
    Optional<SpawnPointData> end() { return end; }
    JsonObject copy() { return definition.deepCopy(); }
    List<Element> elements(String revision) {
        // Id-less legacy arrays have session identities. Do not bake them into unrelated autosaves.
        if (elements.stream().noneMatch(e -> e.id().startsWith("legacy-"))) return elements;
        return PracticeDeployment.decode(PracticeDeployment.layout(definition), area, revision);
    }
    DeploymentSummary summary() { return summary; }
}
