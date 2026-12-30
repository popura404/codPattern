package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.deployment.DeploymentSchema.Action;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.client.gui.modern.CanvasEditBox;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;
import static com.cdp.codpattern.client.gui.map.deploy.DeploymentReview.Page.*;

/** The placement angle and selected-point angle have independent targets. */
final class PointOptions {
    private final DeploymentWorkspace workspace;
    private final DeploymentViewport viewport;
    private final DeploymentReview review;
    private final DeploymentHud hud;
    private final EditBox angle;
    private boolean visible, placing, invalid;
    private DeploymentSnapshot.Point edited;

    PointOptions(Font font, DeploymentWorkspace workspace, DeploymentViewport viewport,
                 DeploymentReview review, DeploymentHud hud) {
        this.workspace = workspace;
        this.viewport = viewport;
        this.review = review;
        this.hud = hud;
        angle = new CanvasEditBox(font, 0, 0, 75, 19, Component.literal(t("yaw")));
        angle.setMaxLength(12);
    }

    boolean typing() { return visible && angle.isFocused(); }
    void blur() { angle.setFocused(false); invalid = false; }
    void hide() { blur(); visible = false; }
    boolean click(double x, double y, int button) {
        if (visible && angle.isMouseOver(x, y)) {
            angle.setFocused(true);
            angle.mouseClicked(x, y, button);
            return true;
        }
        boolean focused = typing();
        if (focused && !commit()) return true;
        return focused && button == 1;
    }
    void tick() { if (typing()) angle.tick(); }
    void key(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) apply();
        else angle.keyPressed(key, scan, modifiers);
    }
    boolean character(char c, int modifiers) { return typing() && angle.charTyped(c, modifiers); }
    void render(GuiGraphics g, int mx, int my, float partial) {
        if (visible) angle.render(g, mx, my, partial);
    }

    boolean commit() {
        if (!typing()) return true;
        apply();
        return !invalid;
    }

    private void apply() {
        try {
            float value = Float.parseFloat(angle.getValue());
            if (Float.isFinite(value)) {
                if (placing ? workspace.yaw() == value : edited != null && edited.yaw() == value) blur();
                else set(value);
                return;
            }
        } catch (NumberFormatException ignored) { }
        invalid = true;
        angle.setFocused(true);
    }

    private void set(float value) {
        blur();
        if (placing) workspace.yaw(value);
        else if (edited != null && edited.equals(workspace.selected())) workspace.rotate(value);
    }

    void build(DeploymentSnapshot data, int x, int w, Runnable toggleObjects, boolean objects) {
        var point = workspace.selected();
        boolean placement = point == null || viewport.tool().equals("place");
        if (placement != placing || point != edited) blur();
        placing = placement;
        edited = point;
        int third = (w + 4) / 3;
        int half = (w - 4) / 2;
        hud.button(x, 137, w, t("team", DeploymentReview.teamName(workspace.team())) + "   ›", false, () -> review.open(TEAMS));
        var layers = DeploymentSchema.find(data.room().gameType()).orElseThrow().layers();
        for (int i = 0; i < layers.size(); i++) {
            var layer = layers.get(i);
            int column = (w + 4) / layers.size();
            String compact = layer.displayNameKey() + ".short";
            String label = I18n.get(I18n.exists(compact) ? compact : layer.displayNameKey());
            hud.button(x + i * column, 161, column - 4, label, workspace.kind() == layer.kind(),
                    () -> workspace.layer(workspace.team(), layer.kind()));
        }
        boolean merge = workspace.editable() && workspace.supports(Action.MERGE) && data.teams().size() >= 2;
        boolean clear = workspace.editable() && workspace.supports(Action.CLEAR) && !workspace.layer().isEmpty();
        int col = (w + 4) / (1 + (merge ? 1 : 0) + (clear ? 1 : 0));
        hud.button(x, 185, col - 4, t("list_count", workspace.layer().size()), objects, toggleObjects);
        if (clear) hud.button(x + col, 185, col - 4, t("clear"), false, () -> review.open(CLEAR));
        if (merge) hud.button(x + w - col + 4, 185, col - 4, t("merge"), false, () -> review.open(MERGE));
        if (point != null) {
            var pos = point.pos();
            hud.text(x, 211, w, "#" + (workspace.layer().indexOf(point) + 1) + "    " + pos.getX() + "   "
                    + pos.getY() + "   " + pos.getZ() + "    ·    " + point.dimension(), WHITE);
            hud.text(x, 226, w, t("orientation", degrees(point.yaw()), degrees(point.pitch())), BLUE);
            hud.button(x, 295, half, t("preview"), false, () -> viewport.mode(3));
            if (workspace.editable() && workspace.supports(Action.DELETE)) {
                hud.button(x + half + 4, 295, half, t("delete"), false, () -> workspace.delete(point));
            }
        } else {
            hud.text(x, 211, w, t(viewport.tool().equals("place") ? "pick_surface"
                    : workspace.layer().isEmpty() ? "empty" : "no_point"), MUTED);
        }
        visible = workspace.editable() && workspace.supports(placing ? Action.ADD : Action.ROTATE);
        if (visible) {
            float value = placing ? workspace.yaw() : point.yaw();
            if (!typing()) angle.setValue(Float.toString(value));
            angle.setX(x + third);
            angle.setY(247);
            angle.setWidth(third - 4);
            hud.text(x, 249, third - 4, t(placing ? "new_yaw" : "yaw"), GOLD);
            hud.button(x + third * 2, 246, third - 4, admin("confirm"), false, this::apply);
            hud.button(x, 270, third - 4, "−15°", false, () -> set(value - 15));
            hud.button(x + third, 270, third - 4, "+15°", false, () -> set(value + 15));
            hud.button(x + third * 2, 270, third - 4, t("use_camera"), false, () -> set(viewport.yaw()));
            if (invalid) hud.text(x, 317, w, t("invalid_yaw"), WARNING);
        } else {
            blur();
            String reason = data.blocked().isEmpty() ? workspace.notice() : data.blocked();
            hud.text(x, 247, w, reason.isEmpty() ? t("readonly") : DeploymentReview.reason(reason), WARNING);
        }
        var a = data.first();
        var b = data.second();
        if (!invalid && workspace.canBind()) hud.button(x, 317, w, t("legacy_bind"), false, workspace::bind);
        hud.panel(x, 338, w, 1, TILE);
        hud.text(x, 341, w, data.dimension(), MUTED);
        hud.text(x, 358, w, "A    " + a.getX() + "    " + a.getY() + "    " + a.getZ(), WHITE);
        hud.text(x, 374, w, "B    " + b.getX() + "    " + b.getY() + "    " + b.getZ(), WHITE);
        hud.text(x, 391, w, admin("size", Math.abs(a.getX() - b.getX()) + 1,
                Math.abs(a.getY() - b.getY()) + 1, Math.abs(a.getZ() - b.getZ()) + 1), MUTED);
        hud.text(x, 407, w, t(data.endConfigured() ? "configured" : "end_missing"), data.endConfigured() ? BLUE : WARNING);
        if (workspace.excluded() > 0) {
            hud.add(x, 425, w, 20, 0xFF48262B, WARNING, t("excluded", workspace.excluded()), () -> review.open(CHECKS));
        } else if (workspace.draft() != null && workspace.draft().changes().range() != null) {
            hud.text(x, 428, w, t("range_staged"), GOLD);
        }
        if (workspace.dirty()) {
            boolean conflict = workspace.draft().conflict();
            hud.button(x, 452, w, t(conflict ? "conflict" : "discard"), conflict, () -> review.open(conflict ? CONFLICT : DISCARD));
        }
    }

    private static String degrees(float value) { return String.format(Locale.ROOT, "%.1f", value); }
}
