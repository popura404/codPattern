package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Layer;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Pick;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Shape;
import com.cdp.codpattern.client.render.deploy.DeploymentCamera;
import com.cdp.codpattern.client.render.deploy.DeploymentCamera.Pixel;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/** Cached world geometry and hit targets. Selection and camera motion do not reconstruct the model. */
final class ElementProjection {
    record Target(String id, String anchor, int index, int count) {}
    static final class Anchor {
        final String key;
        final BlockPos pos;
        final Vec3 handle;
        final AABB box;
        Pixel pixel;

        Anchor(String key, BlockPos pos, Pick pick) {
            this.key = key;
            this.pos = pos;
            handle = Vec3.atBottomCenterOf(pos).add(0, pick == Pick.BLOCK ? 1.04 : .60, 0);
            box = new AABB(pos).inflate(.008);
        }
    }

    static AABB box(Layer layer, BlockPos first, BlockPos second) {
        return new AABB(first).minmax(new AABB(second))
                .expandTowards(0, layer.boxHeight().extra(first.getY(), second.getY()), 0);
    }

    static final class Node {
        final Element value;
        final Layer layer;
        final Anchor[] anchors;
        final Vec3 foot, facing, center;
        final AABB bounds;
        final int color;
        Pixel pixel;
        int number, order;
        String caption;
        boolean custom;
        Map<String, Rect2i> projected;

        Node(Element value, Layer layer) {
            this.value = value;
            this.layer = layer;
            color = DeploymentOverlay.color(31 * layer.id().hashCode() + value.scope().hashCode());
            anchors = new Anchor[layer.anchors().size()];
            int i = 0;
            for (var a : layer.anchors().entrySet()) {
                var pos = value.anchors().get(a.getKey());
                if (pos == null) throw new IllegalArgumentException("Missing projected anchor " + a.getKey());
                anchors[i++] = new Anchor(a.getKey(), pos, a.getValue());
            }
            foot = Vec3.atBottomCenterOf(anchors[0].pos).add(0,
                    layer.anchors().get(anchors[0].key) == Pick.BLOCK ? 1.055 : .055, 0);
            facing = Vec3.directionFromRotation(value.pitch(), value.yaw());
            // A two-corner box includes both originals even for reversed or coplanar picks.
            // Extra object anchors are independent handles, never silently added to its extent.
            bounds = layer.shape() == Shape.BOX ? box(layer, anchors[0].pos, anchors[1].pos).inflate(.008) : null;
            center = bounds == null ? anchors[0].handle : bounds.getCenter();
        }

        void project(DeploymentCamera camera, boolean focused) {
            projected = null;
            pixel = null;
            for (var a : anchors) {
                a.pixel = !focused && camera.position().distanceToSqr(a.handle) > 224 * 224 ? null : camera.project(a.handle);
                if (pixel == null) pixel = a.pixel;
            }
            if (bounds != null) {
                Pixel middle = camera.project(center);
                if (middle != null) pixel = middle;
            }
        }

        Map<String, Rect2i> rectangles() {
            if (projected == null) {
                var rects = new LinkedHashMap<String,Rect2i>();
                for (var a : anchors) if (a.pixel != null)
                    rects.put(a.key, new Rect2i((int)a.pixel.x() - 5, (int)a.pixel.y() - 5, 11, 11));
                projected = Map.copyOf(rects);
            }
            return projected;
        }
    }

    private record Candidate(Node node, int anchor, double distance, double depth) {}
    private record Scope(String layer, String scope) {}
    private static final Comparator<Candidate> ORDER = Comparator.comparingDouble(Candidate::distance)
            .thenComparingDouble(Candidate::depth).thenComparingInt(hit -> hit.node.order);
    private static final int CELL = 7, MAX_DRAWN = 1024;
    private static final double HIT_RADIUS_SQUARED = 12 * 12;
    private final ArrayList<Candidate> hits = new ArrayList<>();
    private final ArrayList<Node> visible = new ArrayList<>();
    private final ArrayList<Node> drawn = new ArrayList<>();
    private int left, top, cols;
    private boolean[] occupied = new boolean[0];
    private final Map<String,Node> index = new LinkedHashMap<>();
    private final Map<String,Set<String>> related = new HashMap<>();
    private DeploymentDescriptor descriptor;
    private List<Element> elements;
    private Vec3 from;
    private double span;
    private float yaw, pitch;
    private DeploymentCamera.Mode mode;
    private Node focus;
    private double previousX, previousY;
    private Target previous;

    void clear() {
        hits.clear();
        visible.clear();
        related.clear();
        index.clear();
        elements = null;
        descriptor = null;
        focus = null;
        invalidate();
    }

    void invalidate() { from = null; previous = null; drawn.clear(); }
    void resize(int x, int y, int w, int h) {
        left = x;
        top = y;
        cols = Math.max(1, (w + CELL - 1) / CELL);
        occupied = new boolean[cols * Math.max(1, (h + CELL - 1) / CELL)];
        invalidate();
    }
    Node selected() { return focus; }
    ArrayList<Node> visible() { return visible; }
    List<Node> drawn() { return drawn; }
    Node get(String id) { return index.get(id); }
    Set<String> links() { return focus == null ? Set.of() : related.getOrDefault(focus.value.id(), Set.of()); }

    void update(DeploymentDescriptor spec, List<Element> values, Element selected) {
        if (spec != descriptor || elements != values) {
            var old = spec == descriptor ? new HashMap<>(index) : Map.<String,Node>of();
            var layers = new HashMap<String,Layer>();
            var numbers = new HashMap<Scope,Integer>();
            for (var layer : spec.layers()) layers.put(layer.id(), layer);
            clear();
            descriptor = spec;
            elements = values;
            for (var element : values) {
                var layer = layers.get(element.layer());
                if (layer == null || !element.anchors().keySet().containsAll(layer.anchors().keySet())) continue;
                Node node = old.get(element.id());
                if (node == null || node.value != element) node = new Node(element, layer);
                int number = numbers.merge(new Scope(element.layer(),element.scope()),1,Integer::sum);
                if (node.number != number) node.caption = null;
                node.number = number;
                node.order = index.size();
                index.put(element.id(),node);
                for (var field : layer.fields()) {
                    if (field.target().isEmpty() || !field.visible(element.fields())) continue;
                    for (String ref : element.fields().getOrDefault(field.id(), List.of())) {
                        related.computeIfAbsent(element.id(), k -> new LinkedHashSet<>()).add(ref);
                        related.computeIfAbsent(ref, k -> new LinkedHashSet<>()).add(element.id());
                    }
                }
            }
        }
        var next = selected == null ? null : index.get(selected.id());
        if (next != focus) {
            // Only distant anchors depend on the selected object's distance exemption.
            if (from != null && (distant(focus) || distant(next))) from = null;
            focus = next;
        }
    }

    private boolean distant(Node node) {
        if (node == null) return false;
        for (var a : node.anchors) if (from.distanceToSqr(a.handle) > 224 * 224) return true;
        return false;
    }

    boolean project(DeploymentCamera camera) {
        if (camera.position().equals(from) && mode == camera.mode() && span == camera.span()
                && camera.yaw() == yaw && camera.pitch() == pitch) return false;
        if (from != null) previous = null;
        from = camera.position();
        span = camera.span();
        yaw = camera.yaw();
        pitch = camera.pitch();
        mode = camera.mode();
        visible.clear();
        drawn.clear();
        for (var node : index.values()) {
            node.project(camera, node == focus);
            if (node.pixel != null || node.bounds != null && node.bounds.contains(from)) visible.add(node);
        }
        return true;
    }

    /** One shared frame list for rendering, overlap cycling and picking. Never pick a culled handle. */
    void collect(Layer layer, String scope, Set<String> errors) {
        drawn.clear();
        Arrays.fill(occupied,false);
        var linked = links();
        for (int pass = 0; pass < 4; pass++) {
            for (int i = 0; i < visible.size() && drawn.size() < MAX_DRAWN; i++) {
                var node = visible.get(i);
                int group = focus == node ? 0 : errors.contains(node.value.id()) || linked.contains(node.value.id())
                        ? 1 : active(node,layer,scope) ? 2 : 3;
                if (pass != group) continue;
                // Retain coincident handles for cycling when the entire scene fits the draw budget.
                if (visible.size() > MAX_DRAWN && node.pixel != null) {
                    int key = ((int)node.pixel.y() - top) / CELL * cols + ((int)node.pixel.x() - left) / CELL;
                    if (key >= 0 && key < occupied.length) {
                        if (occupied[key] && group > 1 && node.bounds == null) continue;
                        occupied[key] = true;
                    }
                }
                drawn.add(node);
            }
        }
    }

    static boolean active(Node node, Layer layer, String scope) {
        return node.layer == layer && node.value.scope().equals(scope);
    }

    boolean canEdit(String id, Layer layer, String scope) {
        var node = index.get(id);
        return node != null && node.pixel != null && active(node,layer,scope) && drawn.contains(node);
    }

    boolean canStart(Target target, Layer layer, String scope) {
        return canEdit(target.id(),layer,scope)
                && (target.count() == 1 || focus != null && target.id().equals(focus.value.id()));
    }

    /** One entry per object even when multiple handles project onto exactly the same pixel. */
    Target at(double x, double y, boolean cycle) {
        hits.clear();
        for (var n : drawn) {
            int anchor = -1;
            double best = HIT_RADIUS_SQUARED, depth = Double.MAX_VALUE;
            for (int i = 0; i < n.anchors.length; i++) {
                var p = n.anchors[i].pixel;
                if (p == null) continue;
                double dx = x - p.x(), dy = y - p.y(), distance = dx * dx + dy * dy;
                if (distance < best || distance == best && p.depth() < depth) {
                    anchor = i;
                    best = distance;
                    depth = p.depth();
                }
            }
            if (anchor < 0 && n.bounds != null && n.pixel != null) {
                var p = n.pixel;
                double dx = x - p.x(), dy = y - p.y();
                if (dx * dx + dy * dy <= HIT_RADIUS_SQUARED) {
                    anchor = 0;
                    best = dx * dx + dy * dy;
                    depth = p.depth();
                }
            }
            if (anchor >= 0) hits.add(new Candidate(n,anchor,best,depth));
        }
        if (hits.isEmpty()) { previous = null; return null; }
        hits.sort(ORDER);
        int pick = 0;
        if (focus != null) {
            for (int i = 0; i < hits.size(); i++) {
                if (hits.get(i).node != focus) continue;
                if (!cycle) pick = i;
                else if (previous != null && previous.id.equals(focus.value.id())
                        && Math.hypot(previousX - x, previousY - y) < 3) pick = (i + 1) % hits.size();
                break;
            }
        }
        var hit = hits.get(pick);
        Target result = new Target(hit.node.value.id(),hit.node.anchors[hit.anchor].key,pick + 1,hits.size());
        if (cycle) {
            previous = result;
            previousX = x;
            previousY = y;
        }
        hits.clear();
        return result;
    }
}
