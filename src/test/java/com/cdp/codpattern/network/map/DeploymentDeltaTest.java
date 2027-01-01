package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.DeploymentBatch;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDelta.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import java.util.*;
import static com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action.*;

public final class DeploymentDeltaTest {
    private static final Layer LAYER = new Layer("path","gate",Scope.ROLE,List.of("left","right"),
            Shape.POINT,Cardinality.ORDERED,8192,Map.of("point",Pick.BLOCK),List.of(
                new Field("next",Kind.REFERENCE,false,"",0,1,List.of(),"gate"),
                new Field("chain",Kind.REFERENCES,false,"",0,1,List.of(),"gate"),
                new Field("table",Kind.TABLE,false,"",0,1,List.of("x","y"),""),
                new Field("t",Kind.DECIMAL,true,"0",0,1,List.of(),"")),
            EnumSet.allOf(Action.class),"path","");
    private static final DeploymentDescriptor D = new DeploymentDescriptor("race",ResourceLocation.parse("qa:gate"),
            1,false,false,List.of(LAYER),Set.of());
    private static Element point(String id, String next, String t) {
        var fields = new LinkedHashMap<String,List<String>>();
        fields.put("t",List.of(t));
        if (!next.isEmpty()) fields.put("next",List.of(next));
        return new Element(id,"gate","left",Map.of("point",BlockPos.ZERO),0,0,fields);
    }
    private static final Element A=point("a","b","1"), B=point("b","","0.5");
    private static final DeploymentView BASE = new DeploymentView(RoomId.of("race","circuit"),"base",D.fingerprint(),
            "minecraft:overworld",BlockPos.ZERO,new BlockPos(4,4,4),"",List.of(A,B));
    private static DeploymentDelta delta(Edit... edits) {
        return new DeploymentDelta(BASE.room(),BASE.revision(),BASE.fingerprint(),null,List.of(edits));
    }
    private static List<Element> apply(Edit... edits) {
        return DeploymentBatch.apply(D,BASE,delta(edits),(l,o,e)->{}).elements();
    }
    private static void reject(Runnable test) {
        try { test.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Accepted invalid input");
    }
    public static void main(String[] args) {
        limits();
        pairedHeights();
        flatBoxHeights();
        var del = new Edit(DELETE,Key.of(LAYER,B),null,"",-1,Map.of(),Map.of());
        var unlink = Edit.put(EDIT,LAYER,point("a","","1"),Map.of());
        var move = new Edit(REORDER,Key.of(LAYER,B),null,"a",-1,Map.of(),Map.of());
        if (!apply(move).equals(List.of(B,A)) || !apply(del,unlink).equals(List.of(unlink.value()))) throw new AssertionError();
        reject(()->apply(del));
        for (var key : List.of("chain","table")) {
            var fields = new HashMap<>(A.fields());
            fields.put(key,key.equals("chain") ? List.of("a","b") : List.of("1","2","3","4"));
            var over = new Element("a","gate","left",A.anchors(),0,0,fields);
            reject(()->apply(Edit.put(EDIT,LAYER,over,Map.of())));
            fields.put(key,key.equals("chain") ? List.of("b") : List.of("1","2"));
            apply(Edit.put(EDIT,LAYER,new Element("a","gate","left",A.anchors(),0,0,fields),Map.of()));
        }
        reject(()->apply(Edit.put(ADD,LAYER,A,Map.of())));
        reject(()->apply(Edit.put(ROTATE,LAYER,unlink.value(),Map.of())));
        for (var s : List.of("NaN","Infinity","1e9999","2","-1",""))
            reject(()->apply(Edit.put(EDIT,LAYER,point("a","b",s),Map.of())));
        var clear = new Key("path","gate","left","");
        reject(()->apply(new Edit(CLEAR,clear,null,"",1,Map.of(),Map.of())));
        if (!apply(new Edit(CLEAR,clear,null,"",2,Map.of(),Map.of())).isEmpty()) throw new AssertionError();
        var d = delta(move,del,unlink);
        var bytes = DeploymentDeltaWire.encode(d);
        if (!DeploymentDeltaWire.decode(bytes).equals(d)) throw new AssertionError();
        for (int n=0;n<bytes.length;n++) {
            var incomplete = Arrays.copyOf(bytes,n);
            reject(()->DeploymentDeltaWire.decode(incomplete));
        }
        reject(()->DeploymentDeltaWire.decode(Arrays.copyOf(bytes,bytes.length+1)));
        var actions = new ArrayList<Edit>();
        for (int i=2;i<8192;i++) actions.add(Edit.put(ADD,LAYER,point("q"+i,"","1"),Map.of()));
        long start = System.nanoTime();
        var bulk = delta(actions.toArray(Edit[]::new));
        var encoded = DeploymentDeltaWire.encode(bulk);
        var result = DeploymentBatch.apply(D,BASE,DeploymentDeltaWire.decode(encoded),(l,o,e)->{});
        if (result.elements().size()!=8192) throw new AssertionError();
        System.out.printf("T04/T08 PASS truncations %d, 8190 edits %d bytes encode+decode+apply %.3f ms%n",
                bytes.length,encoded.length,(System.nanoTime()-start)/1e6);
        actions.add(Edit.put(ADD,LAYER,point("extra","","1"),Map.of()));
        reject(()->apply(actions.toArray(Edit[]::new)));
    }

    private static void limits() {
        var empty = new Edit(CLEAR, new Key("path", "gate", "right", ""), null, "", 0, Map.of(), Map.of());
        var batch = delta(Collections.nCopies(32768, empty).toArray(Edit[]::new));
        if (!DeploymentDeltaWire.decode(DeploymentDeltaWire.encode(batch)).equals(batch)) throw new AssertionError();
        if (!DeploymentBatch.apply(D, BASE, batch, (l, o, e) -> {}).elements().equals(BASE.elements()))
            throw new AssertionError();
        reject(() -> delta(Collections.nCopies(32769, empty).toArray(Edit[]::new)));
        var layers = new ArrayList<Layer>();
        for (int i = 0; i < 65; i++) layers.add(new Layer("path", "gate" + i, Scope.GLOBAL, List.of("all"),
                Shape.POINT, Cardinality.SINGLE, 1, Map.of("pos", Pick.FEET), List.of(), Set.of(), "", ""));
        new DeploymentDescriptor("race", D.id(), 1, false, false, layers.subList(0, 64), Set.of(Access.READ));
        reject(() -> new DeploymentDescriptor("race", D.id(), 1, false, false, layers, Set.of(Access.READ)));
        System.out.println("PASS 64/65 layers and 32768/32769 edits");
    }

    private static Layer box(String id, String pair) {
        return new Layer("bounds", id, Scope.GLOBAL, List.of("all"), Shape.BOX, Cardinality.SINGLE, 1,
                Map.of("first", Pick.BLOCK, "second", Pick.BLOCK), List.of(), Set.of(ADD, MOVE, DELETE, CLEAR),
                "boxes." + id, "", pair);
    }

    private static Element box(String id, int x, int y1, int y2) {
        return new Element(id, id, "all", Map.of("first", new BlockPos(x, y1, x),
                "second", new BlockPos(x - 1, y2, x - 1)), 0, 0, Map.of());
    }

    private static void flatBoxHeights() {
        Layer plain = box("zone", "");
        Layer tall = new Layer(plain.section(), plain.id(), plain.scope(), plain.keys(), plain.shape(),
                plain.cardinality(), plain.max(), plain.anchors(), plain.fields(), plain.actions(), plain.owner(),
                "", "", BoxHeight.EXTEND_FLAT_UP);
        var spec = new DeploymentDescriptor("race", D.id(), 1, false, true, List.of(tall),
                Set.of(Access.READ, Access.SAVE, Access.RESIZE));
        if (spec.fingerprint().equals(new DeploymentDescriptor("race", D.id(), 1, false, true,
                List.of(plain), spec.unifiedAccess()).fingerprint())) throw new AssertionError("height not negotiated");
        reject(() -> new Layer("bounds", "p", Scope.GLOBAL, List.of("all"), Shape.POINT, Cardinality.SINGLE, 1,
                Map.of("pos", Pick.BLOCK), List.of(), Set.of(), "point", "", "", BoxHeight.EXTEND_FLAT_UP));
        reject(() -> new Layer("bounds", "box", Scope.GLOBAL, List.of("all"), Shape.BOX, Cardinality.SINGLE, 1,
                plain.anchors(), List.of(), Set.of(MOVE), "box", "", "pair", BoxHeight.EXTEND_FLAT_UP));
        var flat = box("zone", 2, 3, 3);
        var view = new DeploymentView(BASE.room(), BASE.revision(), spec.fingerprint(), BASE.dimension(),
                BASE.second(), BASE.first(), "", List.of(flat));
        var tooHigh = box("zone", 2, 4, 4);
        if (DeploymentBatch.outsideAnchor(spec, tall, flat, view.first(), view.second()) != null
                || DeploymentBatch.outsideAnchor(spec, tall, tooHigh, view.first(), view.second()) == null)
            throw new AssertionError("derived volume preview");
        java.util.function.Function<Element, List<Element>> move = zone -> DeploymentBatch.apply(spec, view,
                new DeploymentDelta(view.room(), view.revision(), spec.fingerprint(), null,
                        List.of(Edit.put(MOVE, tall, zone, Map.of()))), (l, old, edit) -> {}).elements();
        reject(() -> move.apply(tooHigh));
        for (var legal : List.of(box("zone", 3, 3, 3), box("zone", 2, 4, 1), box("zone", 2, 3, 4))) {
            if (!move.apply(legal).equals(List.of(legal))) throw new AssertionError("marked corners changed");
        }
        var cropped = new com.cdp.codpattern.app.match.deployment.DeploymentRange(
                new BlockPos(4, 3, 4), BlockPos.ZERO, null, null);
        reject(() -> DeploymentBatch.apply(spec, view, new DeploymentDelta(view.room(), view.revision(),
                spec.fingerprint(), cropped, List.of()), (l, old, edit) -> {}));
        System.out.println("PASS flat box policy, ceiling, original anchors, resize and fingerprint");
    }

    private static void pairedHeights() {
        var a = box("a", "zones");
        var b = box("b", "zones");
        var other = box("other", "");
        var d = new DeploymentDescriptor("race", D.id(), 1, false, true, List.of(a, b, other),
                Set.of(Access.READ, Access.SAVE, Access.RESIZE));
        reject(() -> new DeploymentDescriptor("race", D.id(), 1, false, true, List.of(a, other), d.unifiedAccess()));
        var low = box("a", 2, 62, 61);
        var high = box("b", 8, 77, 76);
        var fixedA = box("a", 2, 63, 63);
        var fixedB = box("b", 8, 75, 75);
        var first = new BlockPos(1, 64, 1);
        var second = new BlockPos(20, 75, 20);
        java.util.function.Function<List<Element>, DeploymentView> view = values -> new DeploymentView(
                BASE.room(), "baseline", d.fingerprint(), BASE.dimension(), first, second, "", values);
        var before = view.apply(List.of(low, high));
        var fix = Edit.put(MOVE, a, fixedA, Map.of());
        java.util.function.BiFunction<DeploymentView, List<Edit>, List<Element>> repair = (v, changes) ->
                DeploymentBatch.apply(d, v, new DeploymentDelta(v.room(), v.revision(), v.fingerprint(), null, changes),
                        (l, old, edit) -> {}).elements();
        var step = repair.apply(before, List.of(fix));
        if (!step.equals(List.of(fixedA, high))) throw new AssertionError("untouched second box changed");
        var reread = new DeploymentView(BASE.room(), "new", d.fingerprint(), BASE.dimension(), first, second, "", step);
        if (!repair.apply(reread, List.of(Edit.put(MOVE, b, fixedB, Map.of()))).equals(List.of(fixedA, fixedB)))
            throw new AssertionError("second repair");
        reject(() -> repair.apply(before, List.of()));
        reject(() -> repair.apply(before, List.of(Edit.put(MOVE, a, box("a", 2, 63, 62), Map.of()))));
        reject(() -> repair.apply(before, List.of(fix, Edit.put(MOVE, b, high, Map.of()))));
        reject(() -> repair.apply(before, List.of(fix, Edit.put(MOVE, b, box("b", 8, 78, 79), Map.of()))));
        reject(() -> repair.apply(before, List.of(new Edit(DELETE, Key.of(a, low), null, "", -1, Map.of(), Map.of()))));
        reject(() -> repair.apply(view.apply(List.of(low, box("b", 1, 77, 76))), List.of(fix)));
        reject(() -> repair.apply(view.apply(List.of(low, box("other", 8, 77, 76))), List.of(fix)));
        reject(() -> repair.apply(view.apply(List.of(low)), List.of(fix, Edit.put(ADD, b, high, Map.of()))));
        reject(() -> DeploymentBatch.apply(d, before, new DeploymentDelta(before.room(), before.revision(),
                before.fingerprint(), new com.cdp.codpattern.app.match.deployment.DeploymentRange(first, second, null, null),
                List.of(fix)), (l, old, edit) -> {}));
        System.out.println("PASS paired height repair, two revisions and 10 rejected cases");
    }
}
