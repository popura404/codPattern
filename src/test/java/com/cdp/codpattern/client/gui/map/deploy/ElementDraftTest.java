package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.network.map.DeploymentCommands;
import com.cdp.codpattern.app.match.deployment.*;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action.*;
import static com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Pick.*;

public final class ElementDraftTest {
    private static final UUID ACCOUNT = UUID.randomUUID(), WORLD = UUID.randomUUID();
    private static final AtomicLong NOW = new AtomicLong();
    private static final String DIMENSION = "minecraft:overworld";
    private static final RoomId ROOM = RoomId.of("test", "海港");

    private static Layer layer(String id, Cardinality n, Map<String,Pick> anchors, List<Field> fields) {
        var shape = anchors.size()==1 ? Shape.POINT : anchors.size()==2 ? Shape.BOX : Shape.OBJECT;
        return new Layer("geometry",id,Scope.ROLE,List.of("a","b"),shape,n,n==Cardinality.SINGLE ? 1 : 8192,
                anchors,fields,EnumSet.allOf(Action.class),"layout."+id, "");
    }

    private static DeploymentDescriptor descriptor(int version) {
        var corners = new LinkedHashMap<String,Pick>();
        corners.put("first",BLOCK);
        corners.put("second",BLOCK);
        var box = layer("box",Cardinality.ORDERED,corners,List.of());
        corners.put("use",ADJACENT);
        var link = new Field("owner",Kind.REFERENCE,true,"",0,1,List.of(),"box");
        var amount = new Field("cost",Kind.INTEGER,true,"5",0,30,List.of(),"");
        var table = new Field("fees",Kind.TABLE,false,"",0,64,List.of("level","price"),"");
        var hidden = new Layer("extra","hidden",Scope.SHARED,List.of("shared"),Shape.POINT,Cardinality.MANY,
                10,Map.of("pos",BLOCK),List.of(),EnumSet.of(ADD),"layout.hidden","test:missing");
        return new DeploymentDescriptor("test",ResourceLocation.parse("test:draft"),version,true,true,
                List.of(hidden,layer("ordered",Cardinality.ORDERED,Map.of("pos",BLOCK),List.of()),box,
                        layer("item",Cardinality.MANY,corners,List.of(link,amount,table)),
                        layer("single",Cardinality.SINGLE,Map.of("pos",ABOVE),List.of()),
                        layer("feet",Cardinality.MANY,Map.of("pos",FEET),List.of())),
                Set.of(Access.READ,Access.SAVE,Access.RESIZE));
    }

    private static ElementDraft open(Path root, String revision, int schema) {
        var d = descriptor(schema);
        var view = new DeploymentView(ROOM,revision,d.fingerprint(),DIMENSION,BlockPos.ZERO,
                new BlockPos(500,20,80),"",List.of());
        return new ElementDraft(d,view,new DraftStore(root,ACCOUNT,"test",WORLD,DIMENSION,NOW::get));
    }
    private static DeploymentPicking.Hit ray(int x) {
        var p = new BlockPos(x,4,1);
        return new DeploymentPicking.Hit(p.getCenter().add(0,5,0),new Vec3(0,-1,0),p,Direction.UP,"");
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    private static void place(ElementDraft draft, int x) {
        String error = draft.place(ray(x),null,15);
        check(error.isEmpty(),"place " + x + " " + error);
    }
    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("cdp-element-draft-");
        try {
            flatRegionInspection(root.resolve("flat-box"));
            history(root.resolve("history"));
            fields(root.resolve("fields"));
            persistence(root.resolve("persistence"));
            large(root.resolve("large"));
            chains(root.resolve("chain"));
            System.out.println("PASS V2 draft, stable IDs, 257-step rollover, multi-anchor, references, ranges and pending status");
        } finally {
            try (var files = Files.walk(root)) {
                for (var p : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void flatRegionInspection(Path root) {
        var plain = descriptor(1).layer("box");
        var zone = new Layer(plain.section(), plain.id(), plain.scope(), plain.keys(), plain.shape(),
                plain.cardinality(), plain.max(), plain.anchors(), plain.fields(), plain.actions(), plain.owner(),
                "", "", BoxHeight.EXTEND_FLAT_UP);
        var spec = new DeploymentDescriptor("test", ResourceLocation.parse("test:flat"), 1, true, true,
                List.of(zone), Set.of(Access.READ, Access.SAVE, Access.RESIZE));
        var p = new BlockPos(4, 64, 5);
        var row = new DeploymentData.Element("hill", "box", "a", Map.of("first", p, "second", p), 0, 0, Map.of());
        var view = new DeploymentView(ROOM, "r1", spec.fingerprint(), DIMENSION,
                new BlockPos(0, 60, 0), new BlockPos(9, 65, 9), "", List.of(row));
        var draft = new ElementDraft(spec, view, new DraftStore(root, ACCOUNT, "test", WORLD, DIMENSION, NOW::get));
        var targets = new ArrayList<String>();
        check(draft.beginRange(), "open flat zone resize");
        draft.selection().heights("60", "64");
        var problems = ElementInspection.problems(draft, List.of(), (id, field) -> targets.add(id + "." + field));
        check(draft.outside(draft.selection().data()) == 1 && problems.size() == 1,
                "range form and inspection must count the same derived top");
        problems.get(0).action().run();
        check(targets.size() == 1 && Set.of("hill.first", "hill.second").contains(targets.get(0)),
                "locate the excluded flat zone before applying resize");
        draft.selection().heights("60", "65");
        check(ElementInspection.problems(draft, List.of(), (id, field) -> {}).isEmpty(),
                "the implicit upper block fits");
        System.out.println("PASS flat box range inspection and focus");
    }

    private static void history(Path root) {
        var draft = open(root,"1",1);
        check(!draft.dirty() && draft.layer().id().equals("ordered"), "choose editable layer");
        draft.layer("hidden","shared");
        check(!draft.allowed(ADD) && !draft.place(ray(0),null,0).isEmpty(),"missing component must be read-only");
        draft.layer("ordered","a");
        for (int i=0;i<257;i++) place(draft,i);
        check(draft.history().size()==256 && draft.step()==256 && draft.elements().size()==257,"history capacity");
        draft.jump(0);
        check(!draft.canUndo() && draft.elements().size()==1 && draft.delta().edits().size()==1,"rolling baseline");
        draft.jump(255);
        draft.undo();
        draft.redo();
        place(draft,444);
        check(!draft.canRedo() && draft.elements().size()==257,"truncate future branch");
        var last = draft.selected();
        check(draft.reorder(-2).isEmpty() && draft.visible().get(254).equals(last),"stable next sibling");
        draft.layer("ordered","b");
        check(draft.merge(last.id()).isEmpty() && draft.visible().size()==1,"merge donor");
        var copy = draft.selected();
        check(!copy.id().equals(last.id()) && draft.clear().isEmpty() && draft.visible().isEmpty(),"explicit clear");
        draft.undo();
        check(draft.visible().equals(List.of(copy)) && draft.issue().isEmpty(),"cross-scope undo " + draft.issue());
        draft.select(last.id());
        check(draft.scope().equals("a") && draft.selected().equals(last),"selection navigates scope");
        draft.layer("single","a");
        place(draft,1);
        String identity = draft.selected().id();
        place(draft,8);
        check(identity.equals(draft.selected().id()) && draft.visible().size()==1
                && draft.selected().anchors().get("pos").equals(ray(8).block().above()),"single replacement");
        check(draft.issue().isEmpty(),"batch replay " + draft.issue());
    }

    private static void fields(Path root) {
        var draft = open(root,"r",1);
        draft.layer("box","a");
        place(draft,9);
        check(draft.anchor().equals("second") && !draft.pending().isEmpty(),"first corner");
        draft.flush();
        draft = open(root,"r",1);
        check(draft.pending().get("first").equals(ray(9).block()) && draft.anchor().equals("second"),"restore corner");
        place(draft,2);
        var owner = draft.selected();
        draft.layer("item","b");
        place(draft,1);
        place(draft,2);
        place(draft,3);
        check(draft.issue().equals("incomplete"),"reference required");
        check(draft.edit(Map.of("cost",List.of("27"))).isEmpty(),"incomplete partial field edit");
        check(!draft.edit(Map.of("cost",List.of("NaN"))).isEmpty(),"NaN");
        var fields = Map.of("owner", List.of(owner.id()),"cost",List.of("9"),"fees",List.of("1","5"));
        check(draft.edit(fields).isEmpty() && draft.issue().isEmpty(),"fill reference");
        var e = draft.selected();
        check(draft.move(e.id(),"use",ray(27),null).isEmpty() && draft.selected().anchors().get("use")
                .equals(ray(27).block().above()),"object anchor");
        draft.select(owner.id());
        check(draft.delete().isEmpty() && draft.issue().equals("reference"),"dangling reference");
        draft.undo();
        check(draft.beginRange(),"open resize");
        draft.selection().heights("1","8");
        check(draft.applyRange() && draft.bounds().first().getY()==1 && draft.issue().isEmpty(),"apply resize");
        draft.undo();
        check(draft.bounds().first().getY()==0,"undo resize");
        draft.redo();
        draft.beginRange();
        draft.selection().reset();
        draft.selection().pick(ray(4));
        draft.flush();
        var restored = open(root,"r",1);
        check(restored.selection()!=null && restored.selection().next()==2
                && restored.selection().data().first().getX()==4,"unfinished range");
        restored.cancelRange();
        check(restored.issue().isEmpty(),"restore scope and refs");
    }

    private static void persistence(Path root) {
        var draft = open(root,"r",1);
        place(draft,3);
        NOW.addAndGet(800);
        draft.tick();
        place(draft,5);
        draft.flush();
        check(open(root,"r",1).elements().equals(draft.elements()),"overlapping save");
        var stale = open(root,"s",1);
        check(stale.conflict() && !stale.allowed(ADD) && !stale.differences().isBlank(),"stale revision");
        check(open(root,"r",2).conflict(),"descriptor change");
        var op = UUID.randomUUID();
        String sum = DeploymentCommands.digest(draft.delta());
        check(draft.submitting(op,sum) && !draft.allowed(ADD),"freeze");
        var reconnect = open(root,"s",1);
        check(reconnect.uncertain() && op.equals(reconnect.operation()) && sum.equals(reconnect.digest()),
                "query after disconnect");
        reconnect.failed(true);
        check(!reconnect.allowed(ADD) && reconnect.confirmed() && !open(root,"s",1).dirty(),"confirm");
        var feet = open(root,"r",1);
        feet.layer("feet","a");
        var p = new BlockPos(2,2,2);
        check(feet.place(null,new DeploymentCommands.Feet(UUID.randomUUID(),p),0).isEmpty(),"feet");
        feet.flush();
        var again = open(root,"r",1);
        check(again.issue().equals("feet_again"),"expired proof");
        check(again.move(again.selected().id(),"pos",null,new DeploymentCommands.Feet(UUID.randomUUID(),p)).isEmpty()
                && again.issue().isEmpty(),"renew proof");
    }

    private static void chains(Path root) {
        var position = new BlockPos(2,3,4);
        for (boolean clear : List.of(false,true)) {
            var folder = root.resolve("delete-" + clear);
            var draft = open(folder,"r",1);
            draft.layer("feet","a");
            check(draft.place(null,new DeploymentCommands.Feet(UUID.randomUUID(),position),0).isEmpty(),"feet add");
            draft.flush();
            var offline = open(folder,"r",1);
            check((clear ? offline.clear() : offline.delete()).isEmpty() && offline.issue().isEmpty(),
                    "retired proof blocks deletion");
            var edits = offline.delta().edits();
            check(clear ? edits.size()==1 && edits.get(0).action()==CLEAR && edits.get(0).expected()==0
                    : edits.isEmpty(),"retire deleted creation");
            offline.undo();
            check(offline.issue().equals("feet_again"),"undo restores expired source");
        }
        var folder = root.resolve("chain");
        var draft = open(folder,"r",1);
        draft.layer("feet","a");
        draft.place(null,new DeploymentCommands.Feet(UUID.randomUUID(),position),0);
        var original = draft.selected().id();
        draft.layer("feet","b");
        check(draft.merge(original).isEmpty(),"first merge");
        var donor = draft.selected().id();
        draft.layer("feet","a");
        check(draft.merge(donor).isEmpty(),"second merge");
        var copy = draft.selected().id();
        draft.select(original);
        draft.delete();
        draft.select(donor);
        draft.clear();
        draft.flush();
        var offline = open(folder,"r",1);
        check(offline.issue().equals("feet_again") && offline.elements().size()==1,"surviving merged copy");
        var proof = UUID.randomUUID();
        offline.select(copy);
        check(offline.move(copy,"pos",null,new DeploymentCommands.Feet(proof,position)).isEmpty()
                && offline.issue().isEmpty(),"renew merged proof " + offline.issue());
        var batch = DeploymentBatch.apply(offline.descriptor(),offline.base(),offline.delta(),(l,old,e) -> {
            check(e.key().id().equals(copy) && proof.equals(e.feet().get("pos")),"only final owner needs a proof");
        });
        check(batch.elements().equals(offline.elements()),"merge chain differs");
        offline.expireFeet();
        check("feet_again".equals(offline.issue()),"server expiration");
        check(offline.move(copy,"pos",null,new DeploymentCommands.Feet(UUID.randomUUID(),position)).isEmpty()
                && offline.issue().isEmpty(),"refresh timed out proof at same position");

        var descriptor = descriptor(1);
        var nativeSource = new DeploymentData.Element("native","feet","a",Map.of("pos",position.above()),
                0,0,Map.of());
        var base = new DeploymentView(ROOM,"r",descriptor.fingerprint(),DIMENSION,BlockPos.ZERO,
                new BlockPos(500,20,80),"",List.of(nativeSource));
        var nativeStore = new DraftStore(root.resolve("native"),ACCOUNT,"test",WORLD,DIMENSION,NOW::get);
        var nativeDraft = new ElementDraft(descriptor,base,nativeStore);
        nativeDraft.select(nativeSource.id());
        nativeDraft.move(nativeSource.id(),"pos",null,new DeploymentCommands.Feet(UUID.randomUUID(),position));
        nativeDraft.layer("feet","b");
        nativeDraft.merge(nativeSource.id());
        var merged = nativeDraft.selected().id();
        nativeDraft.select(nativeSource.id());
        nativeDraft.delete();
        nativeDraft.flush();
        var restored = new ElementDraft(descriptor,base,nativeStore);
        restored.select(merged);
        check(restored.issue().equals("feet_again") && restored.move(merged,"pos",null,
                new DeploymentCommands.Feet(UUID.randomUUID(),position)).isEmpty() && restored.issue().isEmpty(),
                "renew native copy after deleting donor");
        var candidate = DeploymentBatch.apply(descriptor,base,restored.delta(),(l,old,e) -> {});
        check(candidate.elements().equals(restored.elements()) && candidate.donors().get(merged).equals("native"),
                "native identity must survive");
    }

    private static void large(Path root) throws java.io.IOException {
        var draft = open(root,"r",1);
        draft.layer("box","a");
        place(draft,1);
        place(draft,3);
        var box = draft.selected();
        draft.layer("item","a");
        place(draft,7);
        place(draft,8);
        place(draft,10);
        for (int i=0;i<135;i++) {
            var rows = Collections.nCopies(40, "x".repeat(430) + i);
            check(draft.edit(Map.of("owner",List.of(box.id()),"cost",List.of("1"),"fees",rows)).isEmpty(),
                    "bulk property edit");
        }
        draft.undo();
        check("too_large".equals(draft.issue()),"single atomic upload limit");
        NOW.addAndGet(800);
        draft.tick();
        draft.flush();
        var restored = open(root,"r",1);
        check(!draft.memoryOnly() && restored.elements().equals(draft.elements())
                && restored.canRedo() && restored.history().equals(draft.history()),"paged local recovery");
        restored.redo();
        check(!restored.canRedo() && restored.selected().fields().get("fees").get(0).endsWith("134"),
                "restored future branch");
        Path file;
        try (var files = Files.list(root)) { file = files.findFirst().orElseThrow(); }
        var disk = Files.readAllBytes(file);
        var snapshot = restored.elements();
        var enormous = Collections.nCopies(64, "x".repeat(500));
        check(restored.edit(Map.of("owner",List.of(box.id()),"cost",List.of("1"),"fees",enormous)).isEmpty()
                && !restored.stashForNavigation() && restored.memoryOnly(),"failed encoding blocks navigation");
        check(!restored.elements().equals(snapshot), "live draft still available");
        var first = open(root,"r",1);
        check(first.memoryOnly() && first.elements().equals(restored.elements()) && !first.canRedo(),
                "encoding failure must reopen the latest edit, not the old disk version");
        first.layer("feet","a");
        var proof = UUID.randomUUID();
        check(first.place(null, new DeploymentCommands.Feet(proof, new BlockPos(23,4,1)), 0).isEmpty(),
                "add a session-bound point");
        first.flush();
        var latest = open(root,"r",1);
        check(latest.memoryOnly() && latest.elements().equals(first.elements())
                && latest.history().equals(first.history()), "latest failed snapshot survives forced close");
        check("feet_again".equals(latest.issue()) && latest.delta().edits().stream().noneMatch(e -> e.feet().containsValue(proof)),
                "never revive a session-bound proof");
        check(open(root,"changed",1).conflict() && open(root,"r",2).conflict(),
                "unencoded drafts respect revision and schema conflicts");
        var foreign = new DraftStore(root, UUID.randomUUID(), "test", WORLD, DIMENSION, NOW::get);
        check(!new ElementDraft(descriptor(1), latest.base(), foreign).dirty(), "account isolation");
        check(Arrays.equals(disk, Files.readAllBytes(file)), "prior disk file remains byte-identical");
        latest.undo();
        latest.undo();
        check(latest.elements().equals(snapshot), "unsaved timeline still available");
        latest.layer("ordered", "a");
        place(latest, 42);
        latest.flush();
        var repaired = open(root,"r",1);
        check(!repaired.memoryOnly() && repaired.elements().equals(latest.elements()),
                "a smaller branch replaces the memory snapshot through normal disk checks");
    }
}
