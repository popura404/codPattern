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
            1,false,false,List.of(LAYER),Set.of(),List.of());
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
}
