package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.client.render.deploy.DeploymentCamera;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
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

    public void close() {
        opened = false;
        hover = null;
        camera.close();
    }

    public void resize(int x, int y, int w, int h, int width, int height) {
        camera.viewport(width, height, x, y, x + w, y + h);
        overlay.resize(x, y, w, h);
    }

    public void tick(boolean typing) {
        if (last != workspace.snapshot()) {
            camera.leavePreview();
            resetMeasure();
            last = workspace.snapshot();
            area = last == null ? null : new AreaData(last.first(), last.second());
            moving = null;
            hover = null;
        }
        checked = null;
        if (typing || !Minecraft.getInstance().isWindowActive()) cancel();
        camera.tick();
    }

    public String hint() {
        if (!feedback.isEmpty()) return feedback;
        if (mode() == 3) return t("preview");
        if (hover != null && !hover.valid()) return t(hover.error());
        if (checking && !surface.isEmpty()) return t(surface);
        return t(tool);
    }

    public int mode() { return camera.mode().ordinal() + 1; }
    public void mode(int next) {
        cancel();
        feedback = "";
        if (next == 1) camera.free();
        if (next == 2) camera.top();
        if (next != 3 || mode() == 3) return;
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
        return last != null && level != null && last.dimension().equals(level.dimension().location().toString());
    }

    public void focus() {
        if (!inDimension()) return;
        var point = workspace.selected();
        Vec3 target = point == null ? new AreaData(last.first(), last.second()).getBlockInclusiveAABB().getCenter()
                : Vec3.atCenterOf(point.pos());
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
        if (!camera.contains(x, y)) return false;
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
        if (corner != 0 || moving != null) {
            if (button != 0 || !noModifier() || !camera.contains(x, y)) cancel();
            else hover = pick(x, y);
            return;
        }
        camera.drag(x, y, button);
    }

    public void release(double x, double y, int button) {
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
        if (!camera.release(x, y, button) || mode() == 3 || !camera.contains(x, y)) return;
        feedback = "";
        hover = pick(x, y);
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

    private void select(DeploymentSnapshot.Point point) {
        if (point != null) workspace.layer(point.team(), point.kind());
        workspace.selectPoint(point);
    }

    public void scroll(double x, double y, double delta) { camera.scroll(x, y, delta); }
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
    public boolean back() {
        if (camera.leavePreview()) return true;
        if (corner != 0 || moving != null || camera.dragging()) { cancel(); return true; }
        if (measureA != null) { resetMeasure(); return true; }
        return false;
    }

    public void cancel() { moving = null; corner = 0; camera.cancel(); hover = null; }
    private void resetMeasure() { measureA = measureB = null; feedback = ""; }

    public void render(GuiGraphics g, double x, double y, float partial) {
        if (!opened || mode() == 3) return;
        hover = camera.dragging() ? null : pick(x, y);
        checking = hover != null && hover.valid() && workspace.editable()
                && ("place".equals(tool) || moving != null || "move".equals(tool) && workspace.selected() != null);
        var block = hovered();
        if (checking && !block.equals(checked)) {
            checked = block;
            surface = DeploymentPicking.spawnError(Minecraft.getInstance().level, hover, area);
        }
        if (!checking) checked = null;
        overlay.drawLabels(g, labels, bounds);
    }

    private BlockPos preview(BlockPos prior, Integer y) {
        var block = hovered();
        if (block == null) return prior;
        return y == null ? block : new BlockPos(block.getX(), y, block.getZ());
    }

    void renderWorld(RenderLevelStageEvent event) {
        if (!opened || mode() == 3) return;
        var draft = workspace.creation();
        var range = workspace.range();
        if (range != null) {
            var a = range.first();
            var b = range.second();
            var selection = workspace.draft().selection();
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
        overlay.ghost(checking && surface.isEmpty() ? hovered() : null,
                preview == null ? workspace.yaw() : preview.yaw());
        overlay.renderWorld(event, inDimension() ? last : null, workspace.selected(), hovered(),
                bounds, grid, measureA, measureB);
    }
}
