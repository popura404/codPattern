package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentBatch;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import java.util.*;
import java.util.function.Consumer;

public final class DeploymentComponentTest {
    public static void main(String[] args) {
        dockInput();
        var id = ResourceLocation.parse("test:step");
        var condition = new Condition("switch",List.of("true"),false);
        var field = new Field("cost",Kind.INTEGER,true,"2",0,500,List.of(),"","units",condition,condition);
        var layer = new Layer("task","steps",Scope.GLOBAL,List.of("all"),Shape.POINT,Cardinality.MANY,400,
                Map.of("place",Pick.BLOCK),List.of(new Field("switch",Kind.BOOLEAN,true,"false",0,1,List.of(),""),field),
                Set.of(Action.EDIT),"steps",id.toString());
        if (DeploymentComponents.supports(layer)) throw new AssertionError("Unregistered component");
        var descriptor = new DeploymentDescriptor("lab",id,1,false,false,List.of(layer),Set.of(Access.READ),List.of());
        var source = new Element("x","steps","all",Map.of("place",BlockPos.ZERO),0,0,
                Map.of("switch",List.of("false"),"cost",List.of("2")));
        var view = new DeploymentView(RoomId.of("lab","steps"),"revision",descriptor.fingerprint(),"minecraft:overworld",
                BlockPos.ZERO,new BlockPos(2,2,2),"",List.of(source));
        var changed = new Element("x","steps","all",source.anchors(),0,0,Map.of("switch",List.of("true"),"cost",List.of("5")));
        if (field.visible(source.fields()) || !field.writable(changed.fields())) throw new AssertionError("Condition ignored");
        var change = DeploymentDelta.Edit.put(Action.EDIT,layer,changed,Map.of());
        var batch = new DeploymentDelta(view.room(),view.revision(),view.fingerprint(),null,List.of(change));
        try {
            DeploymentBatch.apply(descriptor,view,batch,(l,e,a) -> {});
            throw new AssertionError("Changed a protected field");
        } catch (DeploymentBatch.Rejected expected) {
            if (!"readonly".equals(expected.getMessage()) || !"cost".equals(expected.field)) throw expected;
        }
        int[] calls = {0,0};
        var custom = new DeploymentComponents.Component() {
            @Override public boolean edit(Layer l, Element e, Consumer<Map<String,List<String>>> accept) {
                accept.accept(e.fields());
                return true;
            }
            @Override public void release() { calls[1]++; }
        };
        DeploymentComponents.register(id,custom);
        if (!DeploymentComponents.supports(layer) || !DeploymentComponents.edit(layer,source,map -> calls[0]++))
            throw new AssertionError("Component missing");
        try {
            DeploymentComponents.register(id,custom);
            throw new AssertionError("Duplicate accepted");
        } catch (IllegalStateException expected) {}
        DeploymentComponents.release();
        if (!Arrays.equals(calls,new int[]{1,1})) throw new AssertionError("Callback leak");
        System.out.println("PASS conditional fields, missing/duplicate component, callback and release");
    }

    /** Native UI events are asynchronous. An old form or a covered control cannot act on the next draft. */
    private static void dockInput() {
        var hud = new DeploymentHud();
        var calls = new ArrayList<String>();
        hud.button(10, 20, 55, "Apply", false, () -> calls.add("apply"));
        var cell = new DeploymentHud.Cell(10, 20, 55, 20, DeploymentHud.TILE, DeploymentHud.WHITE, "Apply", true);
        var click = new DeploymentHud.Click(0, 0, cell);
        if (!hud.covers(12, 21) || !calls.isEmpty() || !hud.accept(click) || !calls.equals(List.of("apply")))
            throw new AssertionError("Only the native control should run the command");
        hud.invalidate();
        if (hud.accept(click)) throw new AssertionError("Stale command reached the next snapshot");

        var name = new DeploymentHud.EditModel(DeploymentHud.FieldId.NAME, 6, calls::add);
        hud.editor(name, 1, 2, 30, 20, "name", DeploymentHud.WHITE, true);
        var saved = name.snapshot();
        var edit = new DeploymentHud.Edit(saved.id(), saved.revision(), "Port");
        if (hud.accept(edit) || !hud.accept(new DeploymentHud.Focus(saved.id(), saved.revision()))
                || !hud.accept(edit) || hud.accept(edit) || !name.value().equals("Port")
                || !calls.equals(List.of("apply", "Port")))
            throw new AssertionError("Focus and edit dispatch");
        if (hud.accept(new DeploymentHud.Edit(saved.id(), saved.revision(), "Too long")))
            throw new AssertionError("Input exceeds the native length filter");
        name.reset("South");
        if (hud.accept(edit) || !name.value().equals("South")) throw new AssertionError("Stale input reached another field");
        hud.beginOverlay();
        if (hud.covers(12, 21) || hud.accept(new DeploymentHud.Click(1, 0, cell))
                || hud.accept(new DeploymentHud.Edit(saved.id(), name.snapshot().revision(), "North")))
            throw new AssertionError("Click or keystroke escaped the modal");
        System.out.println("PASS deployment native controls, field revisions and modal input");
    }
}
