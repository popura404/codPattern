package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentValidator.Purpose;
import com.cdp.codpattern.app.match.deployment.api.DeploymentWriter.*;
import com.cdp.codpattern.app.match.model.RoomId;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.BlockPos;

import java.util.*;
import java.util.stream.Collectors;

/** Runs against mapped development classes. No client, disk save or world required. */
public final class PracticeEditTest {
    private static final PracticeEdit EDIT = PracticeEdit.INSTANCE;
    private static final BlockPos FIRST = new BlockPos(0, 0, 0);
    private static final BlockPos LAST = new BlockPos(12, 12, 12);
    private static final BlockPos POS = new BlockPos(1, 1, 1);

    public static void main(String[] args) {
        run(false);
        run(true);
        System.out.println("PracticeEditTest OK: legacy and nested definitions");
    }

    private static void run(boolean nested) {
        var json = JsonParser.parseString("""
                {"mapName":"Drill","gameType":"practice","levelName":"minecraft:overworld","schemaVersion":1,
                 "areaData":{"Position1":[0,0,0],"Position2":[12,12,12],"opaque":123},
                 "windows":[{"pos":[11,1,1],"target":"B"}],"rules":{"secret":true}}
                """).getAsJsonObject();
        if (nested) json.add("layout", new JsonObject());
        var layout = PracticeDeployment.layout(json);
        layout.add("sector", JsonParser.parseString("""
                {"global":[{"anchors":{"first":[1,1,1],"second":[3,1,3]},"fields":{"name":["A"]}},
                {"id":"B","opaque":7,"anchors":{"first":[7,1,7],"second":[4,1,4],"extra":true},
                "fields":{"name":["B"],"private":[2]}}]}
                """));
        layout.add("entry", JsonParser.parseString("""
                {"attack":[{"id":"p","anchors":{"pos":[1,1,1]},"tag":1},
                {"id":"q","anchors":{"pos":[1,1,1]},"tag":2}]}
                """));
        var base = base(json);
        String untouched = json.toString();
        var oldA = base.elements().get(2);
        var oldB = base.elements().get(3);
        var renamed = new Element("B", "sector", "global", oldB.anchors(), 0, 0, Map.of("name", List.of("North")));
        var device = new Element("box", "device", "global", Map.of("pos", POS), 0, 0,
                Map.of("price", List.of("25"), "prices", List.of("1", "50", "2", "110"),
                        "sector", List.of(oldA.id())));
        var next = new ArrayList<>(List.of(base.elements().get(1), renamed, oldA, device));
        var edit = candidate(next, LAST, "entry.attack", "sector.global", "device.global");
        check(EDIT.validateInput(base, edit).isEmpty(), "valid input table");
        var prepared = EDIT.prepare(base, edit);
        check(json.toString().equals(untouched), "input mutation");
        check(EDIT.validate(prepared, edit, Purpose.SAVE).isEmpty(), "legal incomplete save");
        check(!EDIT.validate(prepared, edit, Purpose.START).isEmpty(), "incomplete start");
        var updated = prepared.persisted();
        check(updated.has("layout") == nested && updated.get("rules").equals(json.get("rules")), "shape");
        check(updated.get("areaData").equals(json.get("areaData")), "opaque bounds");
        var result = PracticeDeployment.layout(updated);
        var b = PracticeDeployment.items(result, "sector", "global").get(0).getAsJsonObject();
        check(b.has("opaque") && b.getAsJsonObject("fields").has("private")
                && b.getAsJsonObject("anchors").has("extra"), "opaque sector");
        check(PracticeDeployment.items(result,"entry","attack").get(0).getAsJsonObject()
                .get("tag").getAsInt() == 2, "same-position identity");
        check(!result.getAsJsonObject("entry").has("defend") && !result.has("reserve"), "absent scopes");

        var decoded = PracticeData.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(updated.toString()))
                .result().orElseThrow();
        var autosave = PracticeData.CODEC.encodeStart(JsonOps.INSTANCE, decoded).result().orElseThrow().getAsJsonObject();
        PracticeData.POLICY.preserveExtensions(updated, autosave);
        check(decoded.elements("r2").equals(next), "reloaded order and stable references");
        var reloaded = base(autosave);
        var clear = candidate(next, LAST, "reserve.shared");
        var cleared = PracticeDeployment.layout(EDIT.prepare(reloaded, clear).persisted());
        check(cleared.getAsJsonObject("reserve").getAsJsonArray("shared").isEmpty(), "explicit empty");
        var shrink = candidate(next, new BlockPos(9,9,9));
        rejected(reloaded, shrink, "hidden_bounds");
        rejected(reloaded, candidate(List.of(next.get(0), oldA, device), LAST, "sector.global"), "hidden_reference");
        rejected(reloaded, candidate(List.of(next.get(0), renamed, device), LAST, "sector.global"), "reference");
        next.add(new Element("guard", "entry", "defend", Map.of("pos", POS), 45, 0, Map.of()));
        var ready = candidate(next, LAST, "entry.defend");
        check(EDIT.validate(EDIT.prepare(reloaded, ready), ready, Purpose.START).isEmpty(), "ready");
        checkAllShapes(reloaded, next);
        next.add(new Element("flat", "volume", "global", oldB.anchors(), 0, 0, Map.of("slot", List.of("a"))));
        rejected(reloaded, candidate(next, LAST, "entry.defend", "volume.global"), "height");
        next.remove(next.size() - 1);
        next.add(new Element("same", "sector", "global", oldA.anchors(), 0, 0, oldA.fields()));
        rejected(reloaded, candidate(next, LAST, "entry.defend", "sector.global"), "overlap");
        next.remove(next.size() - 1);
        next.add(device);
        rejected(reloaded, candidate(next, LAST, "entry.defend", "device.global"), "duplicate");
        next.remove(next.size() - 1);
        var bad = new HashMap<>(device.fields());
        bad.put("prices", List.of("2","3","1","3"));
        next.set(3, new Element("box", "device", "global", device.anchors(), 0, 0, bad));
        var invalid = candidate(next, LAST, "entry.defend", "device.global");
        var errors = EDIT.validateInput(reloaded, invalid);
        check(errors.size() == 1 && errors.get(0).code().equals("price_table")
                && errors.get(0).field().equals("prices") && errors.get(0).element().equals("box"),
                "table input reports element and field before conversion");
        rejected(reloaded, invalid, "price_table");
    }

    private static void checkAllShapes(Base base, List<Element> entries) {
        var all = new ArrayList<>(entries);
        var point = Map.of("pos", POS);
        var posts = Map.of("left", POS, "right", POS.east());
        all.add(new Element("s", "reserve", "shared", point, 0, 0, Map.of()));
        all.add(new Element("r", "roster", "red", point, 0, 0, Map.of()));
        all.add(new Element("b", "roster", "blue", point, 0, 0, Map.of()));
        all.add(new Element("w", "wave", "global", point, 0, 0,
                Map.of("weight", List.of("1.5"), "marker", List.of("minecraft:torch"))));
        all.add(new Element("t", "target", "global", point, 0, 0, Map.of()));
        all.add(new Element("v", "volume", "global", Map.of("first", POS.above(), "second", POS), 0, 0,
                Map.of("slot", List.of("b"))));
        all.add(new Element("g", "barrier", "global", Map.of("first", POS, "second", POS.above(), "use", POS.east()),
                0, 0, Map.of("groups", List.of("B", entries.get(2).id()))));
        all.add(new Element("supply", "power", "global", Map.of("pos", POS.north()), 0, 0, Map.of()));
        all.add(new Element("f", "patrol", "global", point, 0, 0, Map.of()));
        all.add(new Element("c1", "checkpoint", "global", posts, 0, 0,
                Map.of("label", List.of("Start"), "next", List.of("c2"))));
        all.add(new Element("c2", "checkpoint", "global", posts, 0, 0,
                Map.of("label", List.of("End"), "optional", List.of("true"))));
        var batch = candidate(all, LAST, all.stream().map(e -> e.layer() + "." + e.scope()).toArray(String[]::new));
        var prepared = EDIT.prepare(base, batch);
        check(EDIT.validate(prepared, batch, Purpose.START).isEmpty(), "all shapes validation");
        var loaded = new PracticeData(JsonParser.parseString(prepared.persisted().toString()).getAsJsonObject());
        check(Set.copyOf(loaded.elements("r3")).equals(Set.copyOf(all)), "all shapes round-trip");
        check(loaded.summary().counts().stream().filter(c -> c.layer().equals("reserve"))
                .mapToInt(c -> c.count()).sum() == 1, "shared count");
    }

    private static void rejected(Base base, Candidate edit, String code) {
        check(EDIT.validate(EDIT.prepare(base, edit), edit, Purpose.SAVE)
                .stream().anyMatch(issue -> issue.code().equals(code)), code);
    }

    private static Base base(JsonObject json) {
        return new Base(RoomId.of("practice","Drill"), "r1", "minecraft:overworld",
                json, json.deepCopy(), new PracticeData(json).elements("r1"));
    }

    private static Candidate candidate(List<Element> elements, BlockPos end, String... touched) {
        var scopes = new HashSet<ScopeKey>();
        for (String path : touched) {
            int split = path.indexOf('.');
            scopes.add(new ScopeKey(path.substring(0, split), path.substring(split + 1)));
        }
        var layers = scopes.stream().map(ScopeKey::layer).collect(Collectors.toSet());
        return new Candidate(FIRST, end, elements, layers, Set.of(), scopes, Map.of());
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }
}
