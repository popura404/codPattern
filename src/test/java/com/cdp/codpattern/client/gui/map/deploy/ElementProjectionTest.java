package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.client.render.deploy.DeploymentCamera;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.lang.management.ManagementFactory;
import java.util.*;

/** CPU-side projection, picking and identity tests. This does not exercise the GPU. */
public final class ElementProjectionTest {
    private static final String GLOBAL = "global";
    private static final DeploymentDescriptor SPEC = new DeploymentDescriptor("example", ResourceLocation.parse("test:scene"),
            1,true,true,List.of(layer("point",Shape.POINT,List.of("feet")),layer("box",Shape.BOX,List.of("a","b")),
            layer("node",Shape.OBJECT,List.of("start","end","use"))),Set.of(Access.READ));
    private static int checks;

    private static Layer layer(String id, Shape shape, List<String> keys) {
        var anchors = new LinkedHashMap<String,Pick>();
        for (String key : keys) anchors.put(key,shape == Shape.POINT ? Pick.STANDING : Pick.BLOCK);
        var fields = shape == Shape.OBJECT
                ? List.of(new Field("refs", Kind.REFERENCES, false, "", 0, 8,List.of(),"box"))
                : List.<Field>of();
        return new Layer("main",id,Scope.GLOBAL,List.of(GLOBAL),shape,Cardinality.ORDERED,8192,
                anchors, fields, Set.of(),id,"");
    }

    private static Element point(String id, int x, int z) {
        return new Element(id,"point",GLOBAL,Map.of("feet",new BlockPos(x,-3,z)),75,0,Map.of());
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
        checks++;
    }

    public static void main(String[] args) {
        for (var size : List.of(new int[]{640,360},new int[]{960,540},new int[]{1280,720},new int[]{2560,1440}))
            checkScene(size[0],size[1]);
        var layer = SPEC.layer("box");
        var extended = new Layer(layer.section(), layer.id(), layer.scope(), layer.keys(), layer.shape(),
                layer.cardinality(), layer.max(), layer.anchors(), layer.fields(), layer.actions(),
                layer.owner(), "", "", BoxHeight.EXTEND_FLAT_UP);
        check(ElementProjection.box(extended, BlockPos.ZERO, BlockPos.ZERO).getYsize() == 2,
                "coincident corners include the block above");
        check(ElementProjection.box(extended, new BlockPos(1, 2, 3), new BlockPos(4, 2, 1)).maxY == 4,
                "flat preview height");
        check(ElementProjection.box(extended, new BlockPos(1, 3, 3), new BlockPos(4, 2, 1)).maxY == 4,
                "multiple heights are exact");
        checkBudget();
        for (int count : new int[]{50,500,2000,8192}) measure(count);
        System.out.println("ElementProjection checks=" + checks);
    }

    private static void checkScene(int w, int h) {
        var scene = new ElementProjection();
        var camera = new DeploymentCamera();
        camera.viewport(w,h,118,30,w-110,h-22);
        camera.top();
        var box = new Element("bounds","box",GLOBAL,Map.of("a",new BlockPos(4,-3,6),"b",new BlockPos(1,-3,3)),0,0,Map.of());
        var object = new Element("object","node",GLOBAL,Map.of("end",new BlockPos(-3,-3,-4),
                "start",new BlockPos(-7,-3,-4),"use",new BlockPos(-5,-3,-2)),0,0,Map.of("refs",List.of("bounds")));
        var one = point("same1",0,0);
        var two = point("same2",0,0);
        var values = List.of(one,two,box,object,point("far",400,200));
        scene.update(SPEC,values,null);
        check(scene.project(camera) && !scene.project(camera),"static camera projection");
        check(scene.visible().size()==4 && scene.get("far").pixel==null,"distant anchor culled");
        check(scene.get("bounds").bounds.contains(4.5,-2.5,6.5)
                && scene.get("bounds").bounds.contains(1.5,-2.5,3.5)
                && !scene.get("bounds").bounds.contains(4.5,-1.5,6.5),"reversed, single-height box");
        var p = scene.get("same1").pixel;
        check(scene.at(p.x(),p.y(),true)==null,"projected but not drawn frame");
        scene.collect(SPEC.layer("point"),GLOBAL,Set.of());
        var first = scene.at(p.x(),p.y(),true);
        check(first.id().equals("same1") && first.count()==2,"same pixel candidates");
        check(!scene.canStart(first,SPEC.layer("point"),GLOBAL),"overlap requires a prior selection");
        scene.update(SPEC,values,one);
        scene.project(camera);
        scene.collect(SPEC.layer("point"),GLOBAL,Set.of());
        check(scene.canStart(first,SPEC.layer("point"),GLOBAL),"selected overlap can move or delete");
        check(scene.at(p.x(),p.y(),false).id().equals("same1"),"drag keeps chosen ID");
        check(scene.at(p.x(),p.y(),true).id().equals("same2"),"select next ID");
        scene.update(SPEC,values,two);
        scene.project(camera);
        scene.collect(SPEC.layer("point"),GLOBAL,Set.of());
        check(scene.at(p.x(),p.y(),true).id().equals("same1"),"wrap overlap selection");
        scene.update(SPEC,values,box);
        scene.project(camera);
        scene.collect(SPEC.layer("box"),GLOBAL,Set.of());
        check(scene.links().equals(Set.of("object")),"incoming relationship");
        var handle = scene.get("object").anchors[0].pixel;
        var cross = scene.at(handle.x(),handle.y(),false);
        check(cross.count()==1 && !scene.canStart(cross,SPEC.layer("box"),GLOBAL),"single other-layer target cannot mutate");
        check(!scene.canStart(cross,SPEC.layer("node"),"other"),"single other-scope target cannot mutate");
        scene.update(SPEC,values,object);
        scene.project(camera);
        scene.collect(SPEC.layer("node"),GLOBAL,Set.of());
        check(scene.canStart(cross,SPEC.layer("node"),GLOBAL),"explicit layer selection enables subsequent edit");
        check(scene.links().equals(Set.of("bounds")),"outgoing relationship");
        var n = scene.get("object");
        check(n.rectangles().size()==3 && n.rectangles()==n.rectangles(),"cached component anchors");
        for (var a : n.anchors) {
            var t = scene.at(a.pixel.x(),a.pixel.y(),true);
            check(t.id().equals("object") && t.anchor().equals(a.key),"nearest handle "+a.key);
        }
        scene.update(SPEC,List.of(two,one,box,object),two);
        scene.project(camera);
        check(scene.get("same2").number==1 && scene.get("same1").number==2,"stable IDs and displayed order");
        scene.invalidate();
        check(scene.drawn().isEmpty() && scene.at(p.x(),p.y(),true)==null,"discard stale frame at resize");
        check(scene.project(camera),"resizing invalidates projection");
        scene.clear();
        check(scene.visible().isEmpty() && scene.get("object")==null && scene.selected()==null
                && scene.at(p.x(),p.y(),true)==null,"release all model references");
    }

    private static void checkBudget() {
        var camera = new DeploymentCamera();
        camera.viewport(960,540,120,40,800,510);
        camera.top();
        var scene = new ElementProjection();
        scene.resize(120,40,680,470);
        var values = new ArrayList<Element>();
        for (int i=0;i<1024;i++) values.add(new Element("b"+i,"box",GLOBAL,
                Map.of("a",new BlockPos(0,-3,0),"b",new BlockPos(1,-3,1)),0,0,Map.of()));
        var extra = point("extra",8,8);
        var other = point("other",8,8);
        values.add(extra);
        values.add(other);
        scene.update(SPEC,values,null);
        scene.project(camera);
        scene.collect(SPEC.layer("box"),GLOBAL,Set.of());
        check(scene.visible().size()==1026 && scene.drawn().size()==1024,"frame draw budget");
        var p = scene.get("extra").pixel;
        check(scene.at(p.x(),p.y(),true)==null,"budget-culled targets not pickable");
        check(!scene.canEdit("extra",SPEC.layer("point"),GLOBAL),"budget-culled targets not editable");
        scene.collect(SPEC.layer("point"),GLOBAL,Set.of());
        var hit = scene.at(p.x(),p.y(),true);
        check(hit.count()==1 && hit.id().equals("extra"),"cell-culled candidate excluded from overlap count");
        check(!scene.canEdit("other",SPEC.layer("point"),GLOBAL),"cell-culled target not editable");
        scene.update(SPEC,values,other);
        scene.collect(SPEC.layer("point"),GLOBAL,Set.of());
        check(scene.at(p.x(),p.y(),false).id().equals("other"),"selection promotes culled target into next frame");
    }

    private static void measure(int count) {
        var values = new ArrayList<Element>();
        int side = (int)Math.ceil(Math.sqrt(count));
        for (int i=0;i<count;i++) {
            int x = i % side - side / 2;
            int z = i / side - side / 2;
            var pos = new BlockPos(x,-3,z);
            values.add(switch (i%10) {
                case 0 -> new Element("b"+i,"box",GLOBAL,Map.of("a",pos,"b",pos.offset(2,1,2)),0,0,Map.of());
                case 1 -> new Element("o"+i,"node",GLOBAL,Map.of("start",pos,"end",pos.east(),"use",pos.south()),
                        0,0,Map.of("refs",List.of("b"+(i-1))));
                default -> point("p"+i,x,z);
            });
        }
        var camera = new DeploymentCamera();
        camera.viewport(960,540,120,40,800,510);
        camera.top();
        var scene = new ElementProjection();
        var immutable = List.copyOf(values);
        scene.update(SPEC,immutable,null);
        scene.project(camera);
        var mx = ManagementFactory.getThreadMXBean();
        var bean = mx instanceof com.sun.management.ThreadMXBean t && t.isThreadAllocatedMemorySupported() ? t : null;
        long id = Thread.currentThread().getId();
        for (String scenario : List.of("static","pan","pick","select","rotate")) {
            if (scenario.equals("pick")) scene.collect(SPEC.layer("point"),GLOBAL,Set.of());
            long[] time = new long[250];
            long allocated = -1;
            int rebuilt = 0, picked = 0;
            for (int i=-100;i<time.length;i++) {
                if (i==0 && bean!=null) allocated=bean.getThreadAllocatedBytes(id);
                long start = System.nanoTime();
                if (scenario.equals("pan")) camera.locate(i%5-2,i%11-5);
                if (scenario.equals("select")) scene.update(SPEC,immutable,values.get(Math.floorMod(i*11,count)));
                if (scenario.equals("rotate")) camera.preview(new Vec3(0,-4,-side*.8),i%40-20);
                if (scene.project(camera) && i>=0) rebuilt++;
                if (scenario.equals("pick")) {
                    var p = scene.drawn().get(Math.floorMod(i*13,scene.drawn().size())).pixel;
                    if (scene.at(p.x(),p.y(),true)!=null && i>=0) picked++;
                }
                if (i>=0) time[i] = System.nanoTime()-start;
            }
            if (bean!=null) allocated=(bean.getThreadAllocatedBytes(id)-allocated)/time.length;
            Arrays.sort(time);
            boolean moving = scenario.equals("pan") || scenario.equals("rotate");
            check(rebuilt==(moving ? time.length : 0),"camera cache invalidation");
            if (scenario.equals("pick")) check(picked==time.length,"benchmark picks displayed targets");
            check(!scene.visible().isEmpty(),"benchmark must contain rendered objects");
            System.out.printf(Locale.ROOT,"projection %s n=%d visible=%d rebuilt=%d alloc=%d B/sample P50/95/99=%.1f/%.1f/%.1f us%n",
                    scenario,count,scene.visible().size(),rebuilt,allocated,time[125]/1e3,time[237]/1e3,time[247]/1e3);
        }
    }
}
