package com.cdp.codpattern.client.gui.map.deploy;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.List;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;

/** Keeps native text focus and the caret stable as the two world-space corners change. */
final class CreationForm {
    private final DeploymentWorkspace workspace;
    private final EditBox name, low, high;
    private final List<EditBox> fields;
    private CreationDraft draft;
    private EditBox focus;
    private boolean binding;
    private boolean writing;
    private long version;
    private String notice = "";

    CreationForm(Font font, DeploymentWorkspace workspace) {
        this.workspace = workspace;
        name = field(font, "name", 64);
        low = field(font, "min_y", 11);
        high = field(font, "max_y", 11);
        fields = List.of(name, low, high);
        name.setResponder(value -> {
            if (!binding && draft != null && !workspace.writing()) draft.name(value);
        });
        low.setResponder(value -> updateHeights());
        high.setResponder(value -> updateHeights());
    }

    private static EditBox field(Font font, String key, int length) {
        var box = new EditBox(font, 0, 0, 80, 19, Component.literal(t(key)));
        box.setMaxLength(length);
        return box;
    }

    private void updateHeights() {
        if (!binding && draft != null && !workspace.writing()) draft.heights(low.getValue(), high.getValue());
    }

    boolean typing() { return focus != null; }
    void blur() {
        if (focus != null) focus.setFocused(false);
        focus = null;
    }

    boolean changed() {
        return draft != workspace.creation() || writing != workspace.writing() || !notice.equals(workspace.notice())
                || draft != null && version != draft.version();
    }

    void sync() {
        if (draft != workspace.creation() || workspace.writing()) blur();
        draft = workspace.creation();
        writing = workspace.writing();
        notice = workspace.notice();
        if (draft == null) return;
        version = draft.version();
        binding = true;
        try {
            if (!name.getValue().equals(draft.name())) name.setValue(draft.name());
            if (!low.getValue().equals(draft.minY())) low.setValue(draft.minY());
            if (!high.getValue().equals(draft.maxY())) high.setValue(draft.maxY());
            for (var field : fields) field.setEditable(!writing);
        } finally {
            binding = false;
        }
    }

    boolean click(double x, double y, int button) {
        boolean wasTyping = typing();
        blur();
        if (draft == null || writing) return false;
        for (var field : fields) {
            if (field.isMouseOver(x, y)) {
                field.setFocused(true);
                field.mouseClicked(x, y, button);
                focus = field;
                return true;
            }
        }
        return wasTyping && button == 1; // consume a right-click used only to leave a text field
    }

    void tick() { if (focus != null) focus.tick(); }
    void key(int key, int scan, int modifiers) { if (focus != null) focus.keyPressed(key, scan, modifiers); }
    boolean character(char c, int modifiers) { return focus != null && focus.charTyped(c, modifiers); }
    void render(GuiGraphics g, int mx, int my, float partial) {
        for (var field : fields) field.render(g, mx, my, partial);
    }

    private void place(EditBox field, int x, int y, int width, String hint) {
        field.setX(x);
        field.setY(y);
        field.setWidth(width);
        field.setHint(Component.literal(hint));
    }

    void build(DeploymentHud hud, int x, int width, String mode, Runnable chooseMode, Runnable leave, Runnable discard) {
        int half = (width - 4) / 2;
        var data = draft.data();
        var a = data.a();
        var b = data.b();
        hud.text(x, 41, width, t("create"), GOLD);
        hud.button(x, 59, width, mode, false, chooseMode);
        hud.text(x, 82, width, workspace.dimension(), MUTED);
        hud.text(x, 102, width, t("step_area"), a == null || b == null ? GOLD : WHITE);
        hud.button(x, 119, width, "A    " + (a == null ? t("pick") : pos(data.first().block())), draft.next() == 1, () -> draft.next(1));
        hud.button(x, 143, width, "B    " + (b == null ? t("pick") : pos(data.second().block())), draft.next() == 2, () -> draft.next(2));
        hud.button(x, 167, half, t("reset_area"), false, draft::reset);
        hud.button(x + half + 4, 167, half, t("corner_y"), false, draft::useCorners);
        hud.text(x, 193, half, t("min_y"), MUTED);
        hud.text(x + half + 4, 193, half, t("max_y"), MUTED);
        place(low, x, 209, half, a != null && b != null ? Integer.toString(Math.min(a.getY(), b.getY())) : "");
        place(high, x + half + 4, 209, half, a != null && b != null ? Integer.toString(Math.max(a.getY(), b.getY())) : "");
        if (a != null && b != null) {
            hud.text(x, 234, width, t("min_pos", Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ())), MUTED);
            hud.text(x, 248, width, t("max_pos", Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ())), MUTED);
            long height = Math.abs((long) a.getY() - b.getY());
            hud.text(x, 262, width, admin("size", Math.abs(a.getX() - b.getX()) + 1,
                    height + 1, Math.abs(a.getZ() - b.getZ()) + 1), WHITE);
            hud.text(x, 276, width, t("usable", height), BLUE);
        } else hud.text(x, 239, width, t("incomplete"), MUTED);
        hud.text(x, 303, width, t("step_register"), a != null && b != null ? GOLD : WHITE);
        place(name, x, 321, width, admin("name"));
        String issue = workspace.issue();
        hud.text(x, 347, width, issue.isEmpty() ? t("register_note") : t(issue), issue.isEmpty() ? MUTED : WARNING);
        if (writing || !issue.isEmpty() || workspace.loading())
            hud.add(x, 368, width, 20, TILE, MUTED, "  " + t(writing ? "registering" : "register"), null);
        else hud.button(x, 368, width, t("register"), true, workspace::register);
        hud.button(x, 394, width, t("stash"), false, workspace::saveDraft);
        hud.button(x, 421, width, t("leave_create"), false, leave);
        hud.add(x, 449, width, 20, 0xFF48262B, WARNING, t("discard_create"), discard);
    }

    private static String pos(BlockPos p) { return p.getX() + "   " + p.getY() + "   " + p.getZ(); }
}
