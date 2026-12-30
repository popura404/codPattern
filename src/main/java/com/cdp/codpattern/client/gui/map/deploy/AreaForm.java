package com.cdp.codpattern.client.gui.map.deploy;

import net.minecraft.core.BlockPos;

import java.util.List;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;

/** Shared corner and height editor for creating a map and amending an existing one. */
final class AreaForm {
    private final DeploymentWorkspace workspace;
    private final EditModel name, low, high;
    private final List<EditModel> fields;
    private CreationDraft draft;
    private RangeSelection range;
    private boolean writing;
    private long version;
    private String notice = "";

    AreaForm(DeploymentWorkspace workspace) {
        this.workspace = workspace;
        name = new EditModel(FieldId.NAME, 64, value -> {
            if (draft != null && !workspace.writing()) draft.name(value);
        });
        low = new EditModel(FieldId.LOW, 11, value -> updateHeights());
        high = new EditModel(FieldId.HIGH, 11, value -> updateHeights());
        fields = List.of(name, low, high);
    }

    private void updateHeights() {
        if (workspace.writing()) return;
        if (draft != null) draft.heights(low.value(), high.value());
        else if (range != null) range.heights(low.value(), high.value());
    }

    boolean typing() { return name.focused() || low.focused() || high.focused(); }
    void blur() {
        for (var field : fields) field.focus(false);
    }

    boolean changed() {
        return draft != workspace.creation() || range != workspace.selection() || writing != workspace.writing()
                || !notice.equals(workspace.notice()) || draft != null && version != draft.version()
                || range != null && version != range.version();
    }

    void sync() {
        if (draft != workspace.creation() || range != workspace.selection() || workspace.writing()) blur();
        draft = workspace.creation();
        range = workspace.selection();
        writing = workspace.writing();
        notice = workspace.notice();
        if (draft == null && range == null) return;
        version = range == null ? draft.version() : range.version();
        if (draft != null) name.sync(draft.name());
        low.sync(range == null ? draft.minY() : range.minY());
        high.sync(range == null ? draft.maxY() : range.maxY());
    }

    boolean click(double x, double y, int button) {
        boolean wasTyping = typing();
        blur();
        if (draft == null && range == null || writing) return false;
        for (var field : fields) {
            if (field == name && draft == null) continue;
            if (field.contains(x, y)) {
                field.focus(true);
                return true;
            }
        }
        return wasTyping && button == 1; // consume a right-click used only to leave a text field
    }

    void build(DeploymentHud hud, int x, int width, String mode, Runnable chooseMode, Runnable leave, Runnable discard) {
        var data = draft.data();
        var a = data.a();
        var b = data.b();
        hud.text(x, 41, width, t("create"), GOLD);
        hud.button(x, 59, width, mode, false, chooseMode);
        hud.text(x, 82, width, workspace.dimension(), MUTED);
        hud.text(x, 102, width, t("step_area"), a == null || b == null ? GOLD : WHITE);
        corners(hud, x, width, a, b, a == null ? null : data.first().block(), b == null ? null : data.second().block());
        hud.text(x, 303, width, t("step_register"), a != null && b != null ? GOLD : WHITE);
        hud.editor(name, x, 321, width, 19, admin("name"), WHITE, !writing);
        String issue = workspace.issue();
        hud.text(x, 347, width, issue.isEmpty() ? t("register_note") : t(issue), issue.isEmpty() ? MUTED : WARNING);
        if (writing || !issue.isEmpty() || workspace.loading())
            hud.add(x, 368, width, 20, TILE, MUTED, "  " + t(writing ? "registering" : "register"), null);
        else hud.button(x, 368, width, t("register"), true, workspace::register);
        hud.button(x, 394, width, t("stash"), false, workspace::saveDraft);
        hud.button(x, 421, width, t("leave_create"), false, leave);
        hud.add(x, 449, width, 20, 0xFF48262B, WARNING, t("discard_create"), discard);
    }

    void buildRange(DeploymentHud hud, int x, int width, Runnable inspect) {
        var elements = workspace.elements();
        var first = elements == null ? workspace.draft().baseline().first() : elements.base().first();
        var second = elements == null ? workspace.draft().baseline().second() : elements.base().second();
        var data = range.data();
        hud.text(x, 41, width, t("range_resize"), GOLD);
        hud.text(x, 61, width, t("range_base"), MUTED);
        hud.text(x, 78, width, "A    " + pos(first), BLUE);
        hud.text(x, 94, width, "B    " + pos(second), BLUE);
        corners(hud, x, width, data.first(), data.second(), data.first(), data.second());
        String issue = range.validate();
        int excluded = range.outsideCount();
        hud.text(x, 302, width, issue.isEmpty() ? t("excluded", excluded) : t(issue),
                issue.isEmpty() && excluded == 0 ? BLUE : WARNING);
        if (issue.isEmpty()) hud.button(x, 322, width, t("checks"), false, inspect);
        hud.text(x, 353, width, t("range_note"), MUTED);
        if (issue.isEmpty()) hud.button(x, 376, width, t("apply_range"), true, workspace::applyRange);
        else hud.add(x, 376, width, 20, TILE, MUTED, "  " + t("apply_range"), null);
        hud.button(x, 402, width, t("cancel_range"), false, workspace::cancelRange);
        hud.button(x, 428, width, t("stash"), false, workspace::saveDraft);
    }

    private void next(int index) {
        if (range != null) range.next(index);
        else draft.next(index);
    }

    private void corners(DeploymentHud hud, int x, int width, BlockPos a, BlockPos b, BlockPos from, BlockPos to) {
        int half = (width - 4) / 2;
        int next = range == null ? draft.next() : range.next();
        hud.button(x, 119, width, "A    " + pos(from), next == 1, () -> next(1));
        hud.button(x, 143, width, "B    " + pos(to), next == 2, () -> next(2));
        hud.button(x, 167, half, t("reset_area"), false, range == null ? draft::reset : range::reset);
        hud.button(x + half + 4, 167, half, t("corner_y"), false, range == null ? draft::useCorners : range::useCorners);
        hud.text(x, 193, half, t("min_y"), MUTED);
        hud.text(x + half + 4, 193, half, t("max_y"), MUTED);
        hud.editor(low, x, 209, half, 19, a != null && b != null ? Integer.toString(Math.min(a.getY(), b.getY())) : "", WHITE, !writing);
        hud.editor(high, x + half + 4, 209, half, 19, a != null && b != null ? Integer.toString(Math.max(a.getY(), b.getY())) : "", WHITE, !writing);
        if (a != null && b != null) {
            hud.text(x, 234, width, t("min_pos", Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ())), MUTED);
            hud.text(x, 248, width, t("max_pos", Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ())), MUTED);
            long height = Math.abs((long) a.getY() - b.getY());
            hud.text(x, 262, width, admin("size", Math.abs(a.getX() - b.getX()) + 1,
                    height + 1, Math.abs(a.getZ() - b.getZ()) + 1), WHITE);
            if (workspace.elements() == null) hud.text(x, 276, width, t("usable", height), BLUE);
        } else hud.text(x, 239, width, t("incomplete"), MUTED);
    }

    static String pos(BlockPos p) { return p == null ? t("pick") : p.getX() + "   " + p.getY() + "   " + p.getZ(); }
}
