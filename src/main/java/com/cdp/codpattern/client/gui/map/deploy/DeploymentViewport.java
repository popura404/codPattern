package com.cdp.codpattern.client.gui.map.deploy;

import static com.cdp.codpattern.app.match.deployment.DeploymentBatch.supportingFloor;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Pick;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Shape;
import com.cdp.codpattern.client.render.deploy.DeploymentCamera;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.t;

/** Main-thread coordinator for the live viewport. Inputs here use logical canvas coordinates. */
public final class DeploymentViewport {
    private final DeploymentWorkspace workspace;
    private final DeploymentCamera camera = new DeploymentCamera();
    private final DeploymentOverlay overlay = new DeploymentOverlay(camera);
    private Hit hover;
    private int corner;
    private DeploymentSnapshot.Point moving;
    private AreaData area;
    private String surface = "";
    private BlockPos checked;
    private boolean checking;
    private double pressX, pressY;
    private ElementDraft elements;
    private Element selected;
    private long version = -1;
    private String handle = "";
    private ElementProjection.Target grabbed;
    private boolean leftClick, draggingElement;
    private long pressVersion;
    private BlockPos prospect;
    private String previewAnchor;
    private Direction checkedFace;
    private boolean previewMove;

    private boolean editingCorners() {
        return (workspace.creation() != null || workspace.resizing()) && mode() != 3 && !workspace.writing() && !"measure".equals(tool);
    }
    private DeploymentSnapshot last;
    private BlockPos measureA, measureB;
    private String tool = "select", feedback = "";
    private boolean opened;
    public boolean grid, labels = true, bounds = true;

    public DeploymentViewport(DeploymentWorkspace workspace) { this.workspace = workspace; }

    public void open() {
        if (opened) return;
        camera.open();
        opened = true;
    }

    void suspend() {
        opened = false;
        cancel();
        overlay.clear();
        camera.suspend();
    }

    public void close() {
        opened = false;
        cancel();
        overlay.clear();
        elements = null;
        selected = null;
        last = null;
        camera.close();
    }

    public void resize(int x, int y, int w, int h, int width, int height) {
        camera.viewport(width, height, x, y, x + w, y + h);
        overlay.resize(x, y, w, h);
    }

    private void synchronize() {
        if (last != workspace.snapshot() || elements != workspace.elements()) {
            camera.leavePreview();
            resetMeasure();
            last = workspace.snapshot();
            elements = workspace.elements();
            version = -1;
            selected = null;
            handle = "";
            area = last == null ? null : new AreaData(last.first(), last.second());
            cancel();
        }
        if (elements != null && elements.version() != version) {
            version = elements.version();
            var next = elements.selected();
            if (next != selected) {
                camera.leavePreview();
                if (next == null || selected == null || !next.id().equals(selected.id())) handle = "";
                selected = next;
            }
            checked = null;
            prospect = null;
        }
        overlay.elements.update(inDimension() ? elements : null, workspace.problems());
    }

    public void tick(boolean typing) {
        synchronize();
        checked = null;
        if (typing || !Minecraft.getInstance().isWindowActive()) cancel();
        camera.tick();
    }

    public String hint() {
        if (!feedback.isEmpty()) return feedback;
        if (mode() == 3) return t("preview");
        if (checking && !surface.isEmpty()) return DeploymentReview.reason(surface);
        if (checking && elements != null && previewAnchor != null && elements.layer().anchors().size() > 1)
            return t("anchor_hint", ElementOptions.label(elements.descriptor(), previewAnchor));
        if (hover != null && !hover.valid() && !checking) return t(hover.error());
        return t(tool);
    }

    public int mode() { return camera.mode().ordinal() + 1; }
    public void mode(int next) {
        synchronize();
        cancel();
        feedback = "";
        if (next == 1) camera.free();
        if (next == 2) camera.top();
        if (next != 3 || mode() == 3) return;
        if (elements != null) {
            if (!inDimension() || selected == null) { feedback = t("no_point"); return; }
            var feet = selected.anchors().get(anchor());
            if (feet == null) { feedback = t("no_point"); return; }
            var reason = DeploymentPicking.standing(Minecraft.getInstance().level,feet,null);
            if (!reason.isEmpty()) { feedback = t(reason); return; }
            if (!camera.preview(Vec3.atBottomCenterOf(feet), selected.yaw())) feedback = t("unloaded");
            return;
        }
        var point = workspace.selected();
        if (point == null || !inDimension() || !point.dimension().equals(last.dimension())) {
            feedback = t("no_point");
            return;
        }
        var level = Minecraft.getInstance().level;
        var reason = DeploymentPicking.standing(level, point.pos(), area);
        if (!reason.isEmpty()) { feedback = t(reason); return; }
        if (!camera.preview(Vec3.atBottomCenterOf(point.pos()), point.yaw())) feedback = t("unloaded");
    }

    private boolean inDimension() {
        var level = Minecraft.getInstance().level;
        String dimension = elements != null ? elements.base().dimension() : last != null ? last.dimension() : null;
        return dimension != null && level != null && dimension.equals(level.dimension().location().toString());
    }

    public void focus() {
        synchronize();
        if (!inDimension()) return;
        var point = workspace.selected();
        Vec3 target;
        if (elements != null) {
            var range = elements.bounds();
            var pos = selected == null ? null : selected.anchors().get(anchor());
            target = pos == null ? new AreaData(range.first(),range.second()).getBlockInclusiveAABB().getCenter()
                    : Vec3.atCenterOf(pos);
        } else target = point == null ? area.getBlockInclusiveAABB().getCenter() : Vec3.atCenterOf(point.pos());
        if (!Minecraft.getInstance().level.hasChunkAt(BlockPos.containing(target))) {
            feedback = t("unloaded");
            return;
        }
        feedback = "";
        if (!camera.focus(target)) feedback = t("unloaded");
    }

    public void reset() { camera.home(); feedback = ""; }
    public void locate(double x, double z) { feedback = camera.locate(x, z) ? "" : t("unloaded"); }
    public Vec3 position() { return camera.position(); }
    public float yaw() { return camera.yaw(); }
    public double speed() { return camera.speed(); }
    public String tool() { return tool; }
    public String anchor() {
        var draft = workspace.elements();
        if (draft == null) return "";
        if (!draft.layer().anchors().containsKey(handle)) handle = draft.layer().anchors().keySet().iterator().next();
        return handle;
    }
    public void anchor(String key) {
        synchronize();
        if (elements != null && elements.layer().anchors().containsKey(key)) {
            handle = key;
            checked = null;
        }
    }
    public void tool(String name) {
        cancel();
        camera.leavePreview();
        resetMeasure();
        tool = name;
    }

    public BlockPos hovered() { return hover != null && hover.valid() ? hover.block() : null; }
    private Hit pick(double x, double y) {
        if (mode() == 3 || !camera.contains(x, y)) return null;
        var ray = camera.ray(x, y);
        return ray == null ? null : DeploymentPicking.trace(Minecraft.getInstance().level, ray.origin(), ray.direction());
    }

    public boolean press(double x, double y, int button) {
        synchronize();
        if (!camera.contains(x, y)) return false;
        if (grabbed != null || leftClick) {
            cancel();
            return true;
        }
        hover = pick(x, y);
        corner = 0;
        if (editingCorners() && button == 0 && noModifier()) {
            var range = workspace.range();
            if (range != null) corner = overlay.cornerAt(x, y, range.first(), range.second());
            else {
                var data = workspace.creation().data();
                corner = overlay.cornerAt(x, y, data.a(), data.b());
            }
            if (corner != 0) {
                pressX = x;
                pressY = y;
                return true;
            }
        }
        moving = null;
        if (elements != null && !workspace.resizing() && !workspace.writing() && mode() != 3
                && button == 0 && noModifier() && !"measure".equals(tool)) {
            pressVersion = version;
            pressX = x;
            pressY = y;
            if ("select".equals(tool) || "move".equals(tool)) {
                grabbed = overlay.elements.at(x, y, false);
                if (grabbed != null) return true;
            }
            leftClick = camera.press(x,y,button,hovered() == null ? null : Vec3.atCenterOf(hovered()));
            return leftClick;
        }
        if (button == 0 && noModifier() && workspace.editable() && mode() != 3
                && ("move".equals(tool) || "select".equals(tool))) {
            var point = overlay.pointAt(x, y);
            if (point != null && ("move".equals(tool) || point == workspace.selected())) {
                select(point);
                moving = point;
                pressX = x;
                pressY = y;
                return true;
            }
        }
        return camera.press(x, y, button, hovered() == null ? null : Vec3.atCenterOf(hovered()));
    }

    private static boolean noModifier() {
        return !net.minecraft.client.gui.screens.Screen.hasControlDown()
                && !net.minecraft.client.gui.screens.Screen.hasShiftDown()
                && !net.minecraft.client.gui.screens.Screen.hasAltDown();
    }

    public void drag(double x, double y, int button) {
        if (grabbed != null) {
            if (button != 0 || !noModifier() || !camera.contains(x,y) || elements != workspace.elements()
                    || elements.version() != pressVersion || workspace.writing()) { cancel(); return; }
            if (!draggingElement && Math.hypot(x - pressX,y - pressY) >= 3) {
                // A drag must never implicitly switch to a different layer or scope and edit it.
                if (!overlay.elements.canStart(grabbed) || !workspace.editable() || !elements.allowed(Action.MOVE)) {
                    cancel();
                    return;
                }
                choose(grabbed);
                pressVersion = elements.version();
                draggingElement = true;
            }
            hover = pick(x,y);
            return;
        }
        if (leftClick && (button != 0 || !noModifier() || !camera.contains(x,y)
                || Math.hypot(x - pressX,y - pressY) >= 3)) leftClick = false;
        if (corner != 0 || moving != null) {
            if (button != 0 || !noModifier() || !camera.contains(x, y)) cancel();
            else hover = pick(x, y);
            return;
        }
        camera.drag(x, y, button);
    }

    public void release(double x, double y, int button) {
        if (grabbed != null) {
            boolean dragged = draggingElement;
            var target = grabbed;
            grabbed = null;
            draggingElement = false;
            if (elements != workspace.elements() || elements.version() != pressVersion || workspace.writing()
                    || button != 0 || !noModifier() || !camera.contains(x,y)) return;
            if (dragged) {
                hover = pick(x,y);
                if (Math.hypot(x-pressX,y-pressY) >= 3 && overlay.elements.canEdit(target.id()))
                    report(workspace.moveElement(target.id(),target.anchor(),hover));
            } else if (Math.hypot(x - pressX,y - pressY) < 3) choose(overlay.elements.at(x,y,true));
            return;
        }
        if (moving != null) {
            var point = moving;
            moving = null;
            if (button == 0 && noModifier() && camera.contains(x, y) && Math.hypot(x - pressX, y - pressY) >= 3) {
                hover = pick(x, y);
                place(point);
            }
            return;
        }
        if (corner != 0) {
            int index = corner;
            corner = 0;
            if (!editingCorners() || !noModifier() || button != 0 || Math.hypot(x - pressX, y - pressY) < 3) return;
            hover = pick(x, y);
            if (hovered() != null) {
                if (workspace.resizing()) workspace.corner(index, hover);
                else workspace.creation().move(index, hover);
            }
            feedback = "";
            return;
        }
        boolean left = leftClick && button == 0 && noModifier() && Math.hypot(x-pressX,y-pressY) < 3
                && elements != null && elements == workspace.elements() && elements.version() == pressVersion;
        leftClick = false;
        if (!(camera.release(x, y, button) || left) || mode() == 3 || !camera.contains(x, y)) return;
        if (elements != workspace.elements() || workspace.writing()) return;
        feedback = "";
        hover = pick(x, y);
        if (button == 1 && elements != null && !workspace.resizing() && cancelPending()) {
            workspace.message("");
            return;
        }
        if ("measure".equals(tool)) {
            if (hovered() == null) return;
            if (measureA == null || measureB != null) {
                measureA = hovered();
                measureB = null;
            } else {
                measureB = hovered();
                feedback = t("measured", String.format(Locale.ROOT, "%.2f", Math.sqrt(measureA.distSqr(measureB))));
            }
            return;
        }
        if (workspace.resizing()) {
            if (editingCorners() && hovered() != null) {
                if (workspace.corner() == 0) feedback = t("locked_corners");
                else workspace.corner(workspace.corner(), hover);
            }
            return;
        }
        if (workspace.creation() != null) {
            if (editingCorners() && hovered() != null && !workspace.creation().pick(hover)) feedback = t("locked_corners");
            return;
        }
        if (elements != null) {
            if (!inDimension()) { report("wrong_dimension"); return; }
            if ("place".equals(tool)) { report(workspace.place(hover)); return; }
            var target = overlay.elements.at(x,y,!"delete".equals(tool));
            if ("move".equals(tool) && target == null && selected != null) {
                if (overlay.elements.canEdit(selected.id())) report(workspace.moveElement(selected.id(),anchor(),hover));
                else feedback = t("no_point");
                return;
            }
            if ("delete".equals(tool) && target != null) {
                // Check before choose(), which also switches the active layer and scope.
                boolean permitted = overlay.elements.canStart(target);
                choose(target);
                if (permitted && selected != null && selected.id().equals(target.id())) report(workspace.delete(null));
            } else choose(target);
            return;
        }
        if ("place".equals(tool)) {
            place(null);
            return;
        }
        var point = overlay.pointAt(x, y);
        if ("move".equals(tool) && point == null && workspace.selected() != null) {
            place(workspace.selected());
            return;
        }
        select(point);
        if ("delete".equals(tool) && point != null) report(workspace.delete(point));
    }

    private void place(DeploymentSnapshot.Point selected) {
        var target = workspace.snapshot();
        if (target == null) return;
        String error = DeploymentPicking.spawnError(Minecraft.getInstance().level, hover,
                new AreaData(target.first(), target.second()));
        if (error.isEmpty()) error = selected == null ? workspace.place(hover) : workspace.move(selected, hover);
        report(error);
    }

    private void report(String code) { feedback = code.isEmpty() ? "" : DeploymentReview.reason(code); }

    private void choose(ElementProjection.Target target) {
        elements.select(target == null ? "" : target.id());
        synchronize();
        if (target != null) handle = target.anchor();
        workspace.message("");
        feedback = target != null && target.count() > 1 ? t("overlap",target.index(),target.count()) : "";
    }

    private void select(DeploymentSnapshot.Point point) {
        if (point != null) workspace.layer(point.team(), point.kind());
        workspace.selectPoint(point);
    }

    public void scroll(double x, double y, double delta) {
        if (grabbed != null || moving != null || corner != 0 || leftClick) cancel();
        camera.scroll(x, y, delta);
    }
    public boolean key(int key) {
        switch (key) {
            case GLFW.GLFW_KEY_1, GLFW.GLFW_KEY_2, GLFW.GLFW_KEY_3 -> mode(key - GLFW.GLFW_KEY_0);
            case GLFW.GLFW_KEY_F -> focus();
            case GLFW.GLFW_KEY_H -> reset();
            default -> { return camera.key(key, true); }
        }
        return true;
    }

    public void keyUp(int key) { camera.key(key, false); }
    private boolean cancelPending() {
        boolean cancelled = workspace.cancelPending();
        return elements.cancel() || cancelled;
    }

    public boolean back() {
        if (camera.leavePreview()) return true;
        if (corner != 0 || moving != null || grabbed != null || leftClick || camera.dragging()) { cancel(); return true; }
        if (measureA != null) { resetMeasure(); return true; }
        if (elements != null && !workspace.writing() && !workspace.resizing() && cancelPending()) {
            feedback = "";
            workspace.message("");
            return true;
        }
        return false;
    }

    public void cancel() {
        moving = null;
        grabbed = null;
        leftClick = draggingElement = checking = false;
        checked = prospect = null;
        corner = 0;
        camera.cancel();
        hover = null;
    }
    private void resetMeasure() { measureA = measureB = null; feedback = ""; }

    public void render(GuiGraphics g, double x, double y, float partial) {
        if (!opened || mode() == 3) return;
        synchronize();
        hover = camera.dragging() ? null : pick(x, y);
        if (elements != null) previewElement();
        else checking = hover != null && hover.valid() && workspace.editable()
                && ("place".equals(tool) || moving != null || "move".equals(tool) && workspace.selected() != null);
        var block = hovered();
        if (elements == null && checking && !block.equals(checked)) {
            checked = block;
            surface = DeploymentPicking.spawnError(Minecraft.getInstance().level, hover, area);
        }
        if (!checking) checked = null;
        overlay.drawLabels(g, labels, bounds);
    }

    private void previewElement() {
        previewMove = (draggingElement || "move".equals(tool)) && selected != null && overlay.elements.canEdit(selected.id());
        checking = hover != null && inDimension() && workspace.editable()
                && (previewMove || "place".equals(tool));
        if (!checking) { prospect = null; return; }
        String key = previewMove ? anchor() : elements.anchor();
        var kind = elements.layer().anchors().get(key);
        var player = Minecraft.getInstance().player;
        if (kind == null || player == null || kind != Pick.FEET && !hover.valid()) {
            checking = false;
            prospect = null;
            return;
        }
        var face = kind == Pick.FEET ? null : hover.face();
        var source = kind == Pick.FEET ? player.blockPosition() : hover.block();
        if (source.equals(checked) && face == checkedFace && key.equals(previewAnchor)) return;
        checked = source;
        checkedFace = face;
        previewAnchor = key;
        prospect = DeploymentPicking.target(kind,hover,player.blockPosition());
        surface = previewIssue(kind,key,prospect);
    }

    /** Advisory only. Commit uses a fresh ray and server-issued evidence for feet picks. */
    private String previewIssue(Pick kind, String key, BlockPos pos) {
        var level = Minecraft.getInstance().level;
        if (level == null || level.getChunkSource().getChunkNow(pos.getX() >> 4,pos.getZ() >> 4) == null)
            return "unloaded";
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) return "border";
        if (!level.getFluidState(pos).isEmpty()) return "fluid";
        if (kind == Pick.ADJACENT || kind == Pick.ABOVE) {
            var state = level.getBlockState(pos);
            if (!state.canBeReplaced() || state.hasBlockEntity()) return "changed";
        }
        if (kind == Pick.STANDING) {
            String error = DeploymentPicking.spawnError(level,hover,null);
            if (!error.isEmpty()) return error;
        }
        try {
            var provider = ModeModules.catalog().deploymentProvider(elements.base().room().gameType()).orElseThrow();
            var issue = provider.picking().check(level,elements.layer(),key,pos,kind == Pick.FEET ? null : hover);
            if (!issue.isEmpty()) return issue;
        } catch (RuntimeException | LinkageError invalid) { return "component_failed"; }
        var range = elements.bounds();
        var bounds = new AreaData(range.first(),range.second()).getBlockInclusiveAABB();
        if (pos.getY() + 1 == bounds.maxY && elements.layer().shape() == Shape.BOX) {
            var others = previewMove && elements.selected() != null ? elements.selected().anchors() : elements.pending();
            for (var other : others.entrySet()) {
                if (!key.equals(other.getKey()) && elements.layer().boxHeight().extra(pos.getY(), other.getValue().getY()) > 0)
                    return "out_of_bounds";
            }
        }
        return bounds.contains(pos.getCenter()) || bounds.contains(pos.above().getCenter())
                && supportingFloor(elements.descriptor(), elements.layer(), key, pos.getY(), bounds.minY)
                ? "" : "out_of_bounds";
    }

    private BlockPos preview(BlockPos prior, Integer y) {
        var block = hovered();
        if (block == null) return prior;
        return y == null ? block : new BlockPos(block.getX(), y, block.getZ());
    }

    void renderWorld(RenderLevelStageEvent event) {
        if (!opened || mode() == 3) return;
        synchronize();
        var draft = workspace.creation();
        var range = workspace.range();
        if (range != null) {
            var a = range.first();
            var b = range.second();
            var selection = workspace.selection();
            if (corner == 1 || a == null && workspace.corner() == 1)
                a = preview(a, a != null && !selection.minY().isBlank() ? a.getY() : null);
            if (corner == 2 || b == null && workspace.corner() == 2)
                b = preview(b, b != null && !selection.maxY().isBlank() ? b.getY() : null);
            overlay.selection(a, b);
        } else if (draft == null) overlay.selection(null, null);
        else {
            var data = draft.data();
            var a = data.a();
            var b = data.b();
            if (corner == 1 || a == null && draft.next() == 1) a = preview(a, data.minY());
            if (corner == 2 || b == null && draft.next() == 2) b = preview(b, data.maxY());
            overlay.selection(a, b);
        }
        var preview = moving != null ? moving : "move".equals(tool) ? workspace.selected() : null;
        overlay.elements.preview(previewAnchor,checking ? prospect : null,surface.isEmpty(),previewMove,
                previewMove && selected != null ? selected.yaw() : workspace.yaw());
        overlay.ghost(elements == null && checking && surface.isEmpty() ? hovered() : null,
                preview == null ? workspace.yaw() : preview.yaw());
        overlay.renderWorld(event, inDimension() ? last : null, workspace.selected(), hovered(),
                bounds, grid, measureA, measureB);
    }
}
