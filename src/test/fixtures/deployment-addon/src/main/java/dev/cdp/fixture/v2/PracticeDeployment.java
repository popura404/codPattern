package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProvider;
import com.cdp.codpattern.app.match.deployment.api.DeploymentReader;
import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary;
import com.cdp.codpattern.app.match.deployment.api.DeploymentToolBinding;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import dev.cdp.fixture.DeploymentFixture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;

import java.util.*;

enum PracticeDeployment implements DeploymentProvider, DeploymentReader {
    INSTANCE;

    private static final List<String> GLOBAL = List.of("global");
    static final ResourceLocation TOOL = ResourceLocation.fromNamespaceAndPath(DeploymentFixture.MOD_ID, "practice_tool");
    private static final DeploymentDescriptor DESCRIPTOR = new DeploymentDescriptor(
            PracticeModule.MODE, new ResourceLocation(DeploymentFixture.MOD_ID, "practice"), 1, true, false,
            List.of(
                    layer("start", "entry", Scope.ROLE, List.of("attack", "defend"), Shape.POINT, Cardinality.MANY,
                            32, Map.of("pos", Pick.STANDING)),
                    layer("start", "reserve", Scope.SHARED, List.of("shared"), Shape.POINT, Cardinality.MANY,
                            128, Map.of("pos", Pick.STANDING)),
                    layer("course", "sector", Scope.GLOBAL, GLOBAL, Shape.BOX, Cardinality.ORDERED,
                            64, pair("first", "second", Pick.BLOCK),
                            new Field("name", Kind.TEXT, true, "", 1, 64, List.of(), "")),
                    layer("course", "target", Scope.GLOBAL, GLOBAL, Shape.POINT, Cardinality.SINGLE,
                            1, Map.of("pos", Pick.ABOVE)),
                    layer("course", "device", Scope.GLOBAL, GLOBAL, Shape.OBJECT, Cardinality.MANY,
                            256, Map.of("pos", Pick.ADJACENT),
                            new Field("price", Kind.INTEGER, true, "25", 0, 100000, List.of(), ""),
                            new Field("sector", Kind.REFERENCE, true, "", 0, 1, List.of(), "sector")),
                    layer("route", "checkpoint", Scope.GLOBAL, GLOBAL, Shape.OBJECT, Cardinality.ORDERED,
                            256, pair("left", "right", Pick.BLOCK),
                            new Field("label", Kind.TEXT, true, "", 1, 64, List.of(), ""),
                            new Field("optional", Kind.BOOLEAN, false, "false", 0, 1, List.of(), ""),
                            new Field("next", Kind.REFERENCES, false, "", 0, 8, List.of(), "checkpoint"))
            ), Set.of(Access.READ, Access.CREATE), List.of(new DeploymentToolBinding(TOOL,
                    ResourceLocation.parse("minecraft:blaze_rod"), EnumSet.allOf(InteractionHand.class),
                    Set.of(Access.READ, Access.CREATE))));

    private static Layer layer(String section, String id, Scope scope, List<String> keys, Shape shape,
                               Cardinality cardinality, int max, Map<String, Pick> anchors, Field... fields) {
        return new Layer(section, id, scope, keys, shape, cardinality, max, anchors, List.of(fields), Set.of(),
                "layout." + id, "");
    }

    private static Map<String, Pick> pair(String first, String second, Pick pick) {
        var anchors = new LinkedHashMap<String, Pick>();
        anchors.put(first, pick);
        anchors.put(second, pick);
        return anchors;
    }

    @Override public DeploymentDescriptor descriptor() { return DESCRIPTOR; }
    @Override public DeploymentReader reader() { return this; }
    @Override public List<Element> read(Context context) { return ((PracticeMap) context.map()).data().elements(); }
    @Override public DeploymentSummary summary(Context context) { return ((PracticeMap) context.map()).data().summary(); }

    static DeploymentSummary counts(JsonObject layout) {
        var result = new ArrayList<DeploymentSummary.Count>();
        for (Layer layer : DESCRIPTOR.layers()) {
            for (String scope : layer.keys()) {
                int count = items(layout, layer.id(), scope).size();
                if (count > layer.max()) throw new IllegalArgumentException("Too many elements " + layer.id());
                result.add(new DeploymentSummary.Count(layer.id(), scope, count));
            }
        }
        boolean ready = result.stream().filter(c -> c.layer().equals("entry")).allMatch(c -> c.count() > 0);
        return new DeploymentSummary(result, ready ? "ready" : "not_ready");
    }

    static JsonArray items(JsonObject layout, String layer, String scope) {
        if (!layout.has(layer)) return new JsonArray();
        JsonObject scopes = layout.getAsJsonObject(layer);
        return scopes.has(scope) ? scopes.getAsJsonArray(scope) : new JsonArray();
    }

    static List<Element> decode(JsonObject layout, AreaData area) {
        var elements = new ArrayList<Element>();
        var ids = new HashSet<String>();
        for (Layer layer : DESCRIPTOR.layers()) {
            for (String scope : layer.keys()) {
                for (var value : items(layout, layer.id(), scope)) {
                    JsonObject record = value.getAsJsonObject();
                    var anchors = new LinkedHashMap<String, BlockPos>();
                    for (String key : layer.anchors().keySet()) {
                        BlockPos pos = PracticeData.position(record.getAsJsonObject("anchors"), key);
                        if (!area.getBlockInclusiveAABB().contains(pos.getCenter()))
                            throw new IllegalArgumentException("Practice anchor out of bounds " + key);
                        anchors.put(key, pos);
                    }
                    var fields = new LinkedHashMap<String, List<String>>();
                    for (Field field : layer.fields()) {
                        JsonObject nativeFields = record.getAsJsonObject("fields");
                        if (nativeFields == null || !nativeFields.has(field.id())) {
                            if (field.required()) throw new IllegalArgumentException("Missing " + field.id());
                            continue;
                        }
                        var strings = new ArrayList<String>();
                        for (var cell : nativeFields.getAsJsonArray(field.id())) strings.add(cell.getAsString());
                        fields.put(field.id(), strings);
                    }
                    String id = record.get("id").getAsString();
                    if (!ids.add(id)) throw new IllegalArgumentException("Duplicate practice ID " + id);
                    elements.add(new Element(id, layer.id(), scope, anchors,
                            record.has("yaw") ? record.get("yaw").getAsFloat() : 0,
                            record.has("pitch") ? record.get("pitch").getAsFloat() : 0, fields));
                }
            }
        }
        return List.copyOf(elements);
    }
}
