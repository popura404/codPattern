package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentValidator;
import com.cdp.codpattern.app.match.deployment.api.DeploymentWriter;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;

import java.util.*;
import java.util.stream.Collectors;

/** Pure adapter. Neither storage nor a live map is modified while resolving a candidate. */
enum PracticeEdit implements DeploymentWriter, DeploymentValidator {
    INSTANCE;

    @Override public List<Issue> validateInput(Base base, Candidate candidate) {
        var issues = new ArrayList<Issue>();
        for (var element : candidate.elements()) {
            for (var field : PracticeDeployment.INSTANCE.descriptor().layer(element.layer()).fields()) {
                if (field.kind() != Kind.TABLE) continue;
                var cells = element.fields().get(field.id());
                if (cells != null && !valid(field, cells, Map.of()))
                    issues.add(issue("price_table", element.id(), field.id()));
            }
        }
        return List.copyOf(issues);
    }

    @Override public Prepared prepare(Base base, Candidate result) {
        var before = group(base.elements());
        var after = group(result.elements());
        var references = new HashSet<String>();
        for (Element element : result.elements()) {
            for (Field field : PracticeDeployment.INSTANCE.descriptor().layer(element.layer()).fields()) {
                if (!field.target().isEmpty()) references.addAll(element.fields().getOrDefault(field.id(), List.of()));
            }
        }
        var persisted = base.persisted().deepCopy();
        var runtime = base.runtime().deepCopy();
        for (JsonObject document : List.of(persisted, runtime)) {
            JsonObject bounds = document.getAsJsonObject("areaData");
            setPosition(bounds, "Position1", result.first());
            setPosition(bounds, "Position2", result.second());
            var layout = PracticeDeployment.layout(document);
            for (Layer layer : PracticeDeployment.INSTANCE.descriptor().layers()) {
                for (String scope : layer.keys()) {
                    var key = new ScopeKey(layer.id(), scope);
                    var old = before.getOrDefault(key, List.of());
                    var next = after.getOrDefault(key, List.of());
                    boolean edited = result.touchedScopes().contains(key)
                            || result.touchedScopes().isEmpty() && result.touchedLayers().contains(layer.id())
                            && (layer.keys().size() == 1 || !old.equals(next));
                    if (!edited && !old.equals(next)) throw new IllegalArgumentException("Unmarked edit " + key);
                    var source = PracticeDeployment.items(layout, layer.id(), scope);
                    if (source.size() != old.size()) throw new IllegalArgumentException("Stale practice data " + key);
                    Map<String, JsonObject> nativeIndex = new HashMap<>();
                    Map<String, Element> originals = new HashMap<>();
                    for (int i = 0; i < old.size(); i++) {
                        var record = source.get(i).getAsJsonObject();
                        var id = PracticeDeployment.identity(record, base.revision(), layer.id(), scope, i);
                        if (!old.get(i).id().equals(id)) throw new IllegalArgumentException("Stale identity " + key);
                        // A newly referenced legacy item needs its first persistent ID even on an unedited layer.
                        if (!record.has("id") && references.contains(id)) record.addProperty("id", id);
                        if (edited) {
                            nativeIndex.put(id, record);
                            originals.put(id, old.get(i));
                        }
                    }
                    if (!edited) continue;
                    var records = new JsonArray();
                    for (var element : next) {
                        var original = originals.get(element.id());
                        var record = nativeIndex.getOrDefault(element.id(), new JsonObject());
                        if (!record.has("id")) record.addProperty("id", element.id());
                        var anchors = object(record, "anchors");
                        element.anchors().forEach((name, position) -> {
                            if (original == null || !position.equals(original.anchors().get(name)))
                                setPosition(anchors, name, position);
                        });
                        if ((original == null ? 0 : original.yaw()) != element.yaw())
                            record.addProperty("yaw", element.yaw());
                        if ((original == null ? 0 : original.pitch()) != element.pitch())
                            record.addProperty("pitch", element.pitch());
                        if (!layer.fields().isEmpty() && (record.has("fields") || !element.fields().isEmpty())) {
                            JsonObject fields = object(record, "fields");
                            for (Field spec : layer.fields()) {
                                var values = element.fields().get(spec.id());
                                if (original != null && Objects.equals(values, original.fields().get(spec.id()))) continue;
                                if (values == null) fields.remove(spec.id());
                                else {
                                    var cells = new JsonArray();
                                    values.forEach(cells::add);
                                    fields.add(spec.id(), cells);
                                }
                            }
                        }
                        records.add(record);
                    }
                    // An explicit clear must also materialize a previously absent empty list.
                    object(layout, layer.id()).add(scope, records);
                }
            }
        }
        return new Prepared(persisted, runtime);
    }

    private static Map<ScopeKey, List<Element>> group(List<Element> elements) {
        return elements.stream().collect(Collectors.groupingBy(e -> new ScopeKey(e.layer(), e.scope())));
    }

    private static JsonObject object(JsonObject parent, String key) {
        if (!parent.has(key)) parent.add(key, new JsonObject());
        return parent.getAsJsonObject(key);
    }

    private static void setPosition(JsonObject object, String key, BlockPos position) {
        if (!object.has(key) || !position.equals(PracticeData.position(object, key)))
            object.add(key, BlockPos.CODEC.encodeStart(JsonOps.INSTANCE, position).result().orElseThrow());
    }

    @Override public List<Issue> validate(Prepared prepared, Candidate candidate, Purpose purpose) {
        var area = new AreaData(candidate.first(), candidate.second());
        var issues = inspect(prepared.persisted(), area, candidate.elements());
        var locations = new HashSet<BlockPos>();
        var repairs = new HashSet<>(candidate.repairs());
        for (var element : candidate.elements()) {
            if (!PracticeResources.manages(element.layer())) continue;
            repairs.remove(element.id());
            if (!locations.add(element.anchors().get("pos"))) issues.add(issue("occupied", element.id(), "pos"));
        }
        for (var id : repairs) issues.add(issue("repair", id, "pos"));
        if (locations.size() > 256) issues.add(issue("too_many", "", "pos"));
        if (purpose == Purpose.START && !PracticeDeployment.counts(PracticeDeployment.layout(prepared.persisted()))
                .status().equals("ready")) issues.add(issue("not_ready", "", "entry"));
        return List.copyOf(issues);
    }

    // Also run on native loads. The generic server delta validator only sees the editable projection.
    static List<Issue> inspect(JsonObject document, AreaData area, List<Element> elements) {
        var issues = new ArrayList<Issue>();
        var ids = new HashMap<String, String>();
        var boxes = new HashMap<String, List<AreaData>>();
        var slots = new HashSet<String>();
        var bounds = area.getBlockInclusiveAABB();
        for (var element : elements) {
            if (ids.putIfAbsent(element.id(), element.layer()) != null)
                issues.add(issue("duplicate", element.id(), "id"));
        }
        for (var element : elements) {
            var layer = PracticeDeployment.INSTANCE.descriptor().layer(element.layer());
            for (var anchor : layer.anchors().keySet()) {
                var pos = element.anchors().get(anchor);
                if (pos == null || !bounds.contains(pos.getCenter()))
                    issues.add(issue("outside", element.id(), anchor));
            }
            for (var field : layer.fields()) {
                var cells = element.fields().get(field.id());
                if (cells == null || cells.isEmpty() ? field.required() : !valid(field, cells, ids))
                    issues.add(issue(!field.target().isEmpty() ? "reference" : field.kind() == Kind.TABLE
                            ? "price_table" : "value", element.id(), field.id()));
            }
            if (layer.shape() != Shape.BOX) continue;
            var first = element.anchors().get("first");
            var second = element.anchors().get("second");
            if (first == null || second == null) continue;
            if (layer.id().equals("volume")) {
                var slot = element.fields().get("slot");
                if (slot != null && slot.size() == 1 && !slots.add(slot.get(0)))
                    issues.add(issue("duplicate", element.id(), "slot"));
                if (first.getY() == second.getY()) issues.add(issue("height", element.id(), "second"));
            }
            // A same-height sector is exactly one feet layer. Keep the user's original corner order.
            var shape = new AreaData(first, second);
            var others = boxes.computeIfAbsent(layer.id(), unused -> new ArrayList<>());
            if (others.stream().anyMatch(other -> overlaps(shape, other)))
                issues.add(issue("overlap", element.id(), "second"));
            others.add(shape);
        }
        inspectWindows(document, area, ids, issues);
        if (document.has("layout")) inspectWindows(PracticeDeployment.layout(document), area, ids, issues);
        return issues;
    }

    private static void inspectWindows(JsonObject parent, AreaData area, Map<String, String> ids, List<Issue> issues) {
        if (!parent.has("windows")) return;
        var bounds = area.getBlockInclusiveAABB();
        int index = 0;
        for (var value : parent.getAsJsonArray("windows")) {
            var window = value.getAsJsonObject();
            String key = "windows." + index++;
            for (String anchor : List.of("pos", "first", "second", "use")) {
                if (window.has(anchor) && !bounds.contains(PracticeData.position(window, anchor).getCenter()))
                    issues.add(issue("hidden_bounds", "", key));
            }
            if (window.has("target") && !ids.containsKey(window.get("target").getAsString()))
                issues.add(issue("hidden_reference", "", key));
        }
    }

    private static boolean overlaps(AreaData a, AreaData b) {
        var left = a.getBlockInclusiveAABB();
        var right = b.getBlockInclusiveAABB();
        return left.minX < right.maxX && right.minX < left.maxX && left.minZ < right.maxZ && right.minZ < left.maxZ;
    }

    private static boolean valid(Field field, List<String> cells, Map<String, String> ids) {
        if (!field.target().isEmpty()) {
            if (field.kind() == Kind.REFERENCE && cells.size() != 1) return false;
            return cells.size() <= field.max() && cells.stream().distinct().count() == cells.size()
                    && cells.stream().allMatch(key -> field.target().equals(ids.get(key)));
        }
        try {
            if (field.kind() == Kind.TABLE) {
                if (cells.size() % 2 != 0 || cells.size() / 2 > field.max()) return false;
                int previous = 0;
                for (int i = 0; i < cells.size(); i += 2) {
                    int tier = Integer.parseInt(cells.get(i));
                    int cost = Integer.parseInt(cells.get(i + 1));
                    if (tier <= previous || tier > 64 || cost < 0 || cost > 100000) return false;
                    previous = tier;
                }
                return true;
            }
            if (cells.size() != 1) return false;
            String value = cells.get(0);
            return switch (field.kind()) {
                case BOOLEAN -> value.equals("true") || value.equals("false");
                case TEXT -> !value.isBlank() && value.codePointCount(0, value.length()) <= field.max();
                case INTEGER, DECIMAL -> {
                    double number = field.kind() == Kind.INTEGER ? Integer.parseInt(value) : Double.parseDouble(value);
                    yield Double.isFinite(number) && number >= field.min() && number <= field.max();
                }
                case ENUM, RESOURCE -> field.options().contains(value);
                default -> false;
            };
        } catch (NumberFormatException ignored) { return false; }
    }

    private static Issue issue(String code, String id, String field) {
        return new Issue(code, "deployment.deployment_fixture.practice.error." + code, List.of(), id, field);
    }
}
