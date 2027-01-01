package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDelta.Edit;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentWriter.*;
import net.minecraft.core.BlockPos;
import java.util.*;
import static com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action.*;

/** Per-scope linked order keeps insert-before and reorder independent of array sizes. */
public final class DeploymentBatch {
    private DeploymentBatch() {}
    @FunctionalInterface public interface Placement {
        void check(Layer layer, Element previous, Edit edit);
    }
    public static final class Rejected extends IllegalArgumentException {
        public final String id, field;
        Rejected(String code, String id, String field) {
            super(code);
            this.id = id;
            this.field = field;
        }
        public DeploymentProblem problem() {
            return new DeploymentProblem(getMessage(), "screen.codpattern.deploy." + getMessage(),
                    List.of(), DeploymentProblem.Severity.ERROR, id, field);
        }
    }
    private static final class Node {
        Node previous = this, next = this;
        Element value;
        Node(Element value) { this.value = value; }
        void detach() { previous.next = next; next.previous = previous; }
        void insertBefore(Node anchor) {
            next = anchor;
            previous = anchor.previous;
            next.previous = previous.next = this;
        }
    }
    private static final class Group {
        final Node end = new Node(null);
        int count;
    }
    private static ScopeKey group(Element e) { return new ScopeKey(e.layer(),e.scope()); }

    /** A box may describe the floor supporting the lowest playable layer. */
    public static boolean supportingFloor(DeploymentDescriptor descriptor, Layer layer, String anchor,
                                          int y, double minimum) {
        if (y + 1d != minimum || layer.shape() != Shape.BOX || layer.anchors().get(anchor) != Pick.BLOCK)
            return false;
        if (!layer.heightRepairGroup().isEmpty()) return true;
        try {
            var provider = com.cdp.codpattern.app.match.ModeModules.catalog().deploymentProvider(descriptor.mode());
            return provider.filter(p -> p.descriptor().equals(descriptor))
                    .map(p -> p.picking().floorBelow(layer)).orElse(false);
        } catch (IllegalStateException unavailable) {
            return false;
        }
    }

    /** The range preview counts the same exclusions as the server, including the derived top of a box. */
    public static String outsideAnchor(DeploymentDescriptor descriptor, Layer layer, Element element,
                                       BlockPos first, BlockPos second) {
        return outsideAnchor(descriptor, layer, element, first, second, false);
    }

    private static String outsideAnchor(DeploymentDescriptor descriptor, Layer layer, Element element,
                                        BlockPos first, BlockPos second, boolean keepHistoricalHeight) {
        int floor = Math.min(first.getY(), second.getY());
        int ceiling = Math.max(first.getY(), second.getY());
        BlockPos prior = null;
        for (var anchor : element.anchors().entrySet()) {
            var p = anchor.getValue();
            if (!between(p.getX(), first.getX(), second.getX()) || !between(p.getZ(), first.getZ(), second.getZ())
                    || !keepHistoricalHeight && (p.getY() < floor || p.getY() > ceiling)
                    && !supportingFloor(descriptor, layer, anchor.getKey(), p.getY(), floor))
                return anchor.getKey();
            if (prior != null && p.getY() == ceiling && layer.boxHeight().extra(prior.getY(), p.getY()) != 0)
                return anchor.getKey();
            prior = p;
        }
        return null;
    }

    public static Candidate apply(DeploymentDescriptor descriptor, DeploymentView base, DeploymentDelta delta,
                                  Placement placement) {
        if (!base.room().equals(delta.room()) || !base.revision().equals(delta.revision())
                || !base.fingerprint().equals(delta.fingerprint()) || !base.blocked().isEmpty())
            throw new Rejected("stale","","");
        var groups = new LinkedHashMap<ScopeKey,Group>();
        var index = new HashMap<String,Node>();
        var seen = new HashSet<String>();
        var touched = new HashSet<ScopeKey>();
        var layers = new HashSet<String>();
        var repairs = new HashSet<String>();
        var donors = new HashMap<String,String>();
        for (var e : base.elements()) {
            var g = groups.computeIfAbsent(group(e), k -> new Group());
            var node = new Node(e);
            node.insertBefore(g.end);
            g.count++;
            index.put(e.id(),node);
            seen.add(e.id());
        }
        for (var edit : delta.edits()) {
            var key = edit.key();
            String id = key.id();
            var layer = descriptor.layer(key.layer());
            var op = edit.action();
            var scope = new ScopeKey(key.layer(),key.scope());
            var group = groups.computeIfAbsent(scope,k -> new Group());
            if (!layer.section().equals(key.section()) || !layer.actions().contains(op)
                    || !layer.keys().contains(key.scope())) throw new Rejected("unsupported",id,"");
            if (edit.expected() >= 0 && group.count != edit.expected()) throw new Rejected("stale",id,"");
            layers.add(key.layer());
            touched.add(scope);
            var node = index.get(id);
            var value = edit.value();
            if (op == CLEAR) {
                while (group.end.next != group.end) {
                    var first = group.end.next;
                    index.remove(first.value.id());
                    first.detach();
                }
                group.count = 0;
                continue;
            }
            if (op == ADD || op == MERGE) {
                if (!seen.add(id) || id.isBlank() || id.codePoints().anyMatch(Character::isISOControl))
                    throw new Rejected("invalid_target",id,"");
                if (op == MERGE) {
                    var donor = index.get(edit.relative());
                    if (donor == null || !donor.value.layer().equals(layer.id())
                            || donor.value.scope().equals(key.scope()) || !same(donor.value,value,null))
                        throw new Rejected("invalid_target",id,"");
                    donors.put(id,donors.getOrDefault(edit.relative(),edit.relative()));
                } else {
                    anchors(layer,value);
                    writable(layer,null,value);
                    placement.check(layer,null,edit);
                }
                node = new Node(value);
                index.put(id,node);
                group.count++;
            } else {
                if (node == null || !scope.equals(group(node.value))) throw new Rejected("invalid_target",id,"");
                if (op == DELETE) {
                    node.detach();
                    index.remove(id);
                    group.count--;
                    continue;
                }
                if (op == REPAIR) { repairs.add(id); continue; }
                if (op != REORDER) {
                    if (!same(node.value,value,op)) throw new Rejected("denied",id,"");
                    if (op == EDIT) writable(layer,node.value,value);
                    if (op == MOVE) {
                        anchors(layer,value);
                        placement.check(layer,node.value,edit);
                    }
                    node.value = value;
                    continue;
                }
                node.detach();
            }
            var before = group.end;
            if (op != MERGE && !edit.relative().isEmpty()) {
                before = index.get(edit.relative());
                if (layer.cardinality() != Cardinality.ORDERED || before == null || before == node
                        || !scope.equals(group(before.value))) throw new Rejected("invalid_target",id,"");
            }
            node.insertBefore(before);
        }
        if (index.size() > 8192) throw new Rejected("too_large","","");
        for (var id : repairs) if (!index.containsKey(id)) throw new Rejected("invalid_target",id,"");
        var range = delta.range();
        var first = range == null ? base.first() : range.first();
        var second = range == null ? base.second() : range.second();
        var exemptions = range == null ? repairedPairs(descriptor, base, groups, touched) : Set.<String>of();
        var result = new ArrayList<Element>();
        for (var entry : groups.entrySet()) {
            var layer = descriptor.layer(entry.getKey().layer());
            var g = entry.getValue();
            if (g.count > layer.max()) throw new Rejected("too_large",g.end.previous.value.id(),"");
            for (var node = g.end.next; node != g.end; node = node.next) {
                var e = node.value;
                anchors(layer,e);
                String outside = outsideAnchor(descriptor, layer, e, first, second, exemptions.contains(e.id()));
                if (outside != null) throw new Rejected("outside_range",e.id(),outside);
                if (Math.abs(e.pitch()) > 90 || Math.abs(e.yaw()) > 360)
                    throw new Rejected("invalid_target",e.id(),"yaw");
                fields(e,layer,index);
                result.add(e);
            }
        }
        donors.keySet().retainAll(index.keySet());
        return new Candidate(first,second,result,layers,repairs,touched,donors);
    }

    /** A historical box must be entirely above or below the playable volume.
     * A partially intersecting box, a horizontal error, or a changed corner receives no exception. */
    static boolean badHeight(Layer layer, Element e, net.minecraft.core.BlockPos a, net.minecraft.core.BlockPos b) {
        if (layer.heightRepairGroup().isEmpty() || !layer.anchors().keySet().equals(e.anchors().keySet())) return false;
        boolean below = true, above = true;
        for (var pos : e.anchors().values()) {
            if (!between(pos.getX(), a.getX(), b.getX()) || !between(pos.getZ(), a.getZ(), b.getZ())) return false;
            below &= (long) pos.getY() + 1 < Math.min(a.getY(), b.getY());
            above &= pos.getY() > Math.max(a.getY(), b.getY());
        }
        return below || above;
    }

    private static Set<String> repairedPairs(DeploymentDescriptor d, DeploymentView base,
                                              Map<ScopeKey, Group> groups, Set<ScopeKey> touched) {
        if (d.layers().stream().noneMatch(l -> !l.heightRepairGroup().isEmpty())) return Set.of();
        var repaired = new HashSet<String>();
        var unchanged = new HashMap<String, String>();
        for (var old : base.elements()) {
            var layer = d.layer(old.layer());
            if (!badHeight(layer, old, base.first(), base.second())) continue;
            var key = group(old);
            var values = groups.get(key);
            if (values == null || values.count != 1) continue;
            var next = values.end.next.value;
            if (!touched.contains(key) && old.equals(next)) unchanged.put(layer.heightRepairGroup(), old.id());
            else if (!badHeight(layer, next, base.first(), base.second())) {
                // The normal final pass still validates every anchor on the repaired side.
                repaired.add(layer.heightRepairGroup());
            }
        }
        unchanged.keySet().retainAll(repaired);
        return Set.copyOf(unchanged.values());
    }

    private static boolean between(int v, int a, int b) { return v >= Math.min(a,b) && v <= Math.max(a,b); }
    private static boolean same(Element a, Element b, Action action) {
        return (action == EDIT || a.fields().equals(b.fields())) && (action == MOVE || a.anchors().equals(b.anchors()))
                && (action == ROTATE || a.yaw() == b.yaw() && a.pitch() == b.pitch());
    }
    private static void anchors(Layer l, Element e) {
        if (!l.anchors().keySet().equals(e.anchors().keySet())) throw new Rejected("invalid_target",e.id(),"");
    }

    private static void writable(Layer layer, Element old, Element next) {
        for (var f : layer.fields()) {
            var before = old == null ? f.initial().isEmpty() ? null : List.of(f.initial()) : old.fields().get(f.id());
            if (Objects.equals(before,next.fields().get(f.id()))) continue;
            if (!f.writable(next.fields()) || old != null && !f.writable(old.fields()))
                throw new Rejected("readonly",next.id(),f.id());
        }
    }

    private static void fields(Element e, Layer layer, Map<String,Node> index) {
        int known = 0;
        for (var f : layer.fields()) {
            var values = e.fields().get(f.id());
            if (values != null) known++;
            if (values == null || values.isEmpty()) {
                if (f.required() && f.visible(e.fields())) throw new Rejected("incomplete",e.id(),f.id());
                continue;
            }
            String first = values.get(0);
            if (f.kind() != Kind.TABLE && f.kind() != Kind.REFERENCES && values.size() != 1)
                throw new Rejected("invalid_target",e.id(),f.id());
            boolean valid;
            try {
                valid = switch (f.kind()) {
                    case BOOLEAN -> first.equals("true") || first.equals("false");
                    case INTEGER -> {
                        long value = Long.parseLong(first);
                        yield value >= f.min() && value <= f.max();
                    }
                    case DECIMAL -> {
                        double value = new java.math.BigDecimal(first).doubleValue();
                        yield Double.isFinite(value) && value >= f.min() && value <= f.max();
                    }
                    case TEXT -> (!f.required() || !first.isBlank()) && first.codePoints().noneMatch(Character::isISOControl)
                            && (f.max() <= 0 || first.codePointCount(0,first.length()) <= f.max());
                    case RESOURCE, ENUM -> f.options().contains(first);
                    case TABLE -> values.size() % f.options().size() == 0 && values.size()/f.options().size() <= f.collectionLimit();
                    case REFERENCE, REFERENCES -> values.size() <= f.collectionLimit() && new HashSet<>(values).size() == values.size()
                            && values.stream().allMatch(id -> index.containsKey(id) && index.get(id).value.layer().equals(f.target()));
                };
            } catch (NumberFormatException invalid) { valid = false; }
            if (!valid) throw new Rejected(f.target().isEmpty() ? "invalid_target" : "reference", e.id(),f.id());
        }
        if (known != e.fields().size()) throw new Rejected("invalid_target",e.id(),"");
    }
}
