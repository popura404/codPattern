package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.client.gui.modern.UiCanvas;
import static com.cdp.codpattern.app.match.deployment.DeploymentBatch.supportingFloor;

import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Kind;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Pick;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Shape;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProblem;
import com.cdp.codpattern.client.gui.map.deploy.DeploymentOverlay.Pen;
import com.cdp.codpattern.client.gui.map.deploy.ElementProjection.Node;
import com.cdp.codpattern.client.render.deploy.DeploymentCamera;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.*;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;

/** Per-screen scene. Draw and pick the same budgeted subset of projected anchors. */
final class ElementOverlay {
    private static final int VALID = 0xFF66E8C9, ERROR = 0xFFFF5266;
    private static final int MAX_CAPTIONS = 128;
    private final DeploymentCamera camera;
    private final ElementProjection model = new ElementProjection();
    private final List<Node> drawn = model.drawn();
    private final Set<String> errors = new HashSet<>();
    private List<DeploymentProblem> issues;
    private ElementDraft draft;
    private long version = -1;
    private Language language;
    private int top;
    private boolean refresh;
    private BlockPos preview;
    private String handle;
    private boolean valid, move;
    private float yaw;
    private AABB bounds;
    private String dimensions;

    ElementOverlay(DeploymentCamera camera) { this.camera = camera; }

    void resize(int x, int y, int w, int h) {
        top = y;
        model.resize(x,y,w,h);
    }

    void clear() {
        draft = null;
        version = -1;
        preview = null;
        issues = null;
        language = null;
        errors.clear();
        model.clear();
    }

    void update(ElementDraft data, List<DeploymentProblem> problems) {
        if (draft != data) {
            clear();
            draft = data;
        }
        if (data == null) return;
        if (problems != issues) {
            errors.clear();
            issues = problems;
            for (var problem : problems) errors.add(problem.element());
            refresh = true;
        }
        if (version != data.version()) {
            version = data.version();
            model.update(data.descriptor(), data.elements(), data.selected());
            var r = data.bounds();
            bounds = new AABB(r.first()).minmax(new AABB(r.second()));
            dimensions = (int)bounds.getXsize() + " × " + (int)bounds.getYsize() + " × " + (int)bounds.getZsize();
            refresh = true;
        }
    }

    ElementProjection.Target at(double x, double y, boolean cycle) {
        // Do not project a camera change ahead of the actual world draw.
        return current() ? model.at(x,y,cycle) : null;
    }

    private boolean current() { return draft != null && version == draft.version(); }
    boolean canEdit(String id) { return current() && model.canEdit(id,draft.layer(),draft.scope()); }
    boolean canStart(ElementProjection.Target target) {
        return current() && model.canStart(target,draft.layer(),draft.scope());
    }

    void preview(String handle, BlockPos target, boolean valid, boolean move, float yaw) {
        this.handle = handle;
        this.preview = target;
        this.valid = valid;
        this.move = move;
        this.yaw = yaw;
    }

    private boolean active(Node n) {
        return ElementProjection.active(n,draft.layer(),draft.scope());
    }

    private int color(Node n) {
        if (errors.contains(n.value.id())) return ERROR;
        if (n == model.selected()) return GOLD;
        if (model.links().contains(n.value.id())) return VALID;
        return active(n) ? n.color : MUTED;
    }

    void render(Pen pen, boolean showBounds, AABB range) {
        if (draft == null) return;
        if (model.project(camera) || refresh) {
            model.collect(draft.layer(),draft.scope(),errors);
            refresh = false;
        }
        if (showBounds) {
            pen.box(bounds,GOLD);
            pen.box(new AABB(draft.bounds().first()).inflate(.008),WARNING);
            pen.box(new AABB(draft.bounds().second()).inflate(.008),BLUE);
        }
        var selected = model.selected();
        if (selected != null) {
            int budget = 96;
            for (String id : model.links()) {
                Node related = model.get(id);
                if (related == null || related.pixel == null && selected.pixel == null) continue;
                pen.link(selected.center, related.center, VALID);
                if (--budget == 0) break;
            }
        }
        var clipping = range == null ? bounds : range.expandTowards(1,1,1);
        for (int i = 0; i < drawn.size(); i++) {
            Node n = drawn.get(i);
            boolean focus = n == selected;
            int color = color(n);
            for (var anchor : n.anchors) {
                var pos = anchor.pos;
                if (!clipping.contains(pos.getX()+.5, pos.getY()+.5, pos.getZ()+.5)
                        && !(clipping.contains(pos.getX()+.5, pos.getY()+1.5, pos.getZ()+.5)
                        && supportingFloor(draft.descriptor(), n.layer, anchor.key, pos.getY(), clipping.minY))) {
                    color = ERROR;
                    break;
                }
            }
            if (n.bounds != null && n.bounds.maxY > clipping.maxY + .01) color = ERROR;
            if (n.layer.shape() == Shape.POINT) {
                double d = n.foot.distanceToSqr(pen.eye());
                pen.marker(n.foot, n.facing, color, focus, !focus && (i >= 128 || !active(n)) ? Double.MAX_VALUE : d);
            } else {
                if (n.bounds != null) pen.box(n.bounds, color);
                if (focus || i < 128 || n.anchors.length == 1) {
                    for (int j = 0; j < n.anchors.length; j++) {
                        var a = n.anchors[j];
                        if (a.pixel != null) pen.box(a.box, focus && j == 1 ? BLUE : color);
                        if (j != 0 && n.bounds == null) pen.link(n.anchors[0].handle, a.handle, color);
                    }
                }
            }
        }
        if (range == null) drawPreview(pen);
    }

    /** Show original points and a prospective replacement simultaneously until pointer release. */
    private void drawPreview(Pen pen) {
        var layer = draft.layer();
        var pending = draft.pending();
        if (preview == null && pending.isEmpty()) return;
        var selected = draft.selected();
        BlockPos first = null;
        for (String key : layer.anchors().keySet()) {
            boolean prospective = preview != null && key.equals(handle);
            var pos = prospective ? preview : move && selected != null ? selected.anchors().get(key) : pending.get(key);
            if (pos == null) continue;
            int color = prospective ? valid ? VALID : ERROR : GOLD;
            if (layer.shape() == Shape.POINT && layer.anchors().get(key) != Pick.BLOCK)
                pen.marker(Vec3.atBottomCenterOf(pos).add(0,.055,0),Vec3.directionFromRotation(0,yaw),color,true,0);
            pen.box(new AABB(pos).inflate(.016),color);
            if (first == null) first = pos;
            else if (layer.shape() == Shape.BOX) pen.box(ElementProjection.box(layer, first, pos).inflate(.01),color);
            else pen.link(Vec3.atCenterOf(first),Vec3.atCenterOf(pos),color);
        }
    }

    /** Finish every custom renderer and handle before drawing any text, including range labels. */
    void icons(GuiGraphics g) {
        if (draft == null) return;
        for (int i = drawn.size() - 1; i >= 0; i--) {
            var n = drawn.get(i);
            if (n.pixel == null) continue;
            boolean chosen = n == model.selected();
            n.custom = !n.layer.component().isEmpty()
                    && DeploymentComponents.render(n.layer,n.value,g,n.rectangles(),chosen);
            if (n.custom) continue;
            int color = color(n);
            int r = chosen ? 3 : 1;
            for (var a : n.anchors) {
                if (a.pixel == null) continue;
                int x = (int)a.pixel.x(), y = (int)a.pixel.y();
                UiCanvas.of(g).fill(x-r,y-r,x+r+1,y+r+1,color);
            }
        }
    }

    void labels(DeploymentOverlay overlay, GuiGraphics g, boolean show, boolean showBounds) {
        if (draft == null) return;
        if (language != Language.getInstance()) {
            language = Language.getInstance();
            for (var e : draft.elements()) {
                var n = model.get(e.id());
                if (n != null) n.caption = null;
            }
        }
        int captionBudget = MAX_CAPTIONS;
        for (int i = 0; i < drawn.size(); i++) {
            var n = drawn.get(i);
            if (n.pixel == null || n.custom) continue;
            boolean chosen = n == model.selected();
            int color = color(n);
            if (chosen || show && captionBudget-- > 0) {
                if (n.caption == null) n.caption = caption(n);
                var p = n.pixel;
                if (chosen && !n.layer.component().isEmpty() && p.y() >= top + 30)
                    p = new DeploymentCamera.Pixel(p.x(),p.y()-14,p.depth());
                overlay.caption(g,p,n.caption,color,chosen);
            }
            if (chosen && n.anchors.length > 1)
                for (var a : n.anchors)
                    overlay.caption(g,a.pixel,ElementOptions.label(draft.descriptor(),a.key),color,false);
            if (captionBudget <= 0 || !show) break;
        }
        if (showBounds) {
            overlay.caption(g,camera.project(Vec3.atCenterOf(draft.bounds().first())),"A",WARNING,false);
            overlay.caption(g,camera.project(Vec3.atCenterOf(draft.bounds().second())),"B",BLUE,false);
            overlay.caption(g,camera.project(bounds.getCenter()),dimensions,GOLD,false);
        }
        for (var a : draft.pending().entrySet())
            overlay.caption(g,camera.project(Vec3.atCenterOf(a.getValue())),ElementOptions.label(draft.descriptor(),a.getKey()),GOLD,false);
    }

    private String caption(Node node) {
        String name = ElementOptions.label(draft.descriptor(),node.layer.id());
        for (var spec : node.layer.fields()) {
            if (spec.kind() != Kind.TEXT || !spec.visible(node.value.fields())) continue;
            var field = node.value.fields().get(spec.id());
            if (field != null && !field.isEmpty() && !field.get(0).isBlank()) { name = field.get(0); break; }
        }
        if (node.layer.keys().size() > 1)
            name = name + " · " + ElementOptions.label(draft.descriptor(),node.value.scope());
        return ElementOptions.ordinal(draft.descriptor(), node.layer, node.number) + "  " + name;
    }
}
