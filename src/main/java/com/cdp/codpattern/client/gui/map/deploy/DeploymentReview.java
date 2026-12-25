package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.util.Mth;

import java.util.List;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;
import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.*;

/** All destructive and whole-map actions review the captured target. A changed snapshot cancels review. */
final class DeploymentReview {
    enum Page { CHECKS, HISTORY, CLEAR, DISCARD, SUBMIT, EXIT, MERGE, CONFLICT, TEAMS }
    private static final int ROW = 23, VISIBLE = 9, WIDTH = 458;
    private final DeploymentWorkspace workspace;
    private final DeploymentViewport viewport;
    private final DeploymentHud hud;
    private DeploymentSnapshot data;
    private DeploymentChecks checks;
    private Page page;
    private int x, y, offset, limit;
    private String team;
    private SpawnPointKind kind;

    DeploymentReview(DeploymentWorkspace workspace, DeploymentViewport viewport, DeploymentHud hud) {
        this.workspace = workspace;
        this.viewport = viewport;
        this.hud = hud;
    }

    boolean active() { return page != null; }
    void dismiss() {
        page = null;
        checks = null;
        data = null;
    }

    void open(Page next) {
        if (workspace.writing() || workspace.snapshot() == null) return;
        if (next == Page.CHECKS && workspace.resizing() && !workspace.selection().validate().isEmpty()) return;
        if (next != Page.CHECKS && next != Page.TEAMS && workspace.draft() == null) return;
        data = workspace.snapshot();
        team = workspace.team();
        kind = workspace.kind();
        page = next;
        offset = 0;
        checks = page == Page.CHECKS ? new DeploymentChecks(data, workspace.range()) : null;
        if (page == Page.HISTORY) offset = Math.max(0, workspace.draft().step() - VISIBLE + 2);
        viewport.cancel();
    }

    private boolean valid() {
        return active() && data == workspace.snapshot() && !workspace.writing()
                && team.equals(workspace.team()) && kind == workspace.kind();
    }

    boolean tick() {
        if (!active()) return false;
        if (!valid()) { dismiss(); return true; }
        return checks != null && checks.advance(Minecraft.getInstance().level);
    }

    void scroll(int direction) { offset = Mth.clamp(offset + direction, 0, limit); }

    void build(int width, int height) {
        if (!valid()) { dismiss(); return; }
        x = (width - WIDTH) / 2;
        y = (height - 362) / 2;
        hud.beginOverlay();
        hud.panel(0, 0, width, height, 0x82080D11);
        hud.panel(x - 14, y - 14, WIDTH + 28, 390, BAR);
        hud.panel(x - 14, y - 14, WIDTH + 28, 2, GOLD);
        hud.text(x, y, WIDTH - 30, t(page.name().toLowerCase(java.util.Locale.ROOT)), GOLD);
        hud.text(x, y + 21, WIDTH, data.room().mapName() + "   ·   " + data.room().gameType() + "   ·   " + data.dimension(), WHITE);
        hud.button(x + WIDTH - 23, y, 23, "×", false, this::dismiss);
        var draft = workspace.draft();
        switch (page) {
            case TEAMS -> {
                rows(data.teams().size());
                for (int i = offset; i < stop(); i++) {
                    String next = data.teams().get(i);
                    row(i, teamName(next), next.equals(team), () -> workspace.layer(next, kind));
                }
            }
            case HISTORY -> {
                var events = draft.history();
                rows(events.size() + 1);
                for (int i = offset; i < stop(); i++) {
                    int step = i;
                    var key = step == 0 ? "baseline" : events.get(step - 1);
                    row(i, "#" + i + "    " + t(key), draft.step() == i, () -> workspace.jump(step));
                }
            }
            case CLEAR -> {
                hud.text(x, y + 60, WIDTH, t("clear_target", teamName(team), kindName(data, kind), workspace.layer().size()), WARNING);
                action(0, 2, t("clear"), true, workspace::clear);
                action(1, 2, admin("cancel"), false, this::dismiss);
            }
            case CHECKS -> checks();
            case MERGE -> {
                var changes = draft.mergeSummary();
                summary(changes, t("merge_note"));
                if (changes.isEmpty()) hud.text(x, y + 117, WIDTH, t("too_many_points"), WARNING);
                else if (changes.stream().anyMatch(delta -> delta.changed() > 0))
                    action(0, 2, t("merge"), true, workspace::merge);
                action(1, 2, admin("cancel"), false, this::dismiss);
            }
            case DISCARD -> {
                summary(draft.summary(), t("discard_note"));
                action(0, 2, t("discard"), true, () -> workspace.discard(false));
                action(1, 2, admin("cancel"), false, this::dismiss);
            }
            case CONFLICT -> {
                summary(draft.summary(), t("conflict_note"));
                if (draft.canReapply() && data.blocked().isEmpty()) action(0, 3, t("reapply"), true, workspace::reapply);
                action(1, 3, t("discard"), false, () -> open(Page.DISCARD));
                action(2, 3, admin("refresh"), false, workspace::refresh);
            }
            case EXIT, SUBMIT -> {
                boolean exit = page == Page.EXIT;
                summary(draft.summary(), draft.conflict() ? t("conflict_note") : t("submit_note"));
                String issue = workspace.saveIssue();
                if (issue.isEmpty()) action(0, 2, t(exit ? "save_exit" : "submit"), true, () -> workspace.save(exit));
                else if ("outside_range".equals(issue))
                    action(0, 2, t("excluded", workspace.excluded()), true, () -> open(Page.CHECKS));
                else hud.text(x, y + 317, WIDTH / 2, reason(issue), WARNING);
                action(1, 2, admin("continue"), false, this::dismiss);
                if (exit) {
                    action(0, 2, t("keep_exit"), false, workspace::keepAndExit, 341);
                    action(1, 2, t("discard_exit"), false, () -> workspace.discard(true), 341);
                }
            }
        }
    }

    static String teamName(String team) {
        String key = "screen.codpattern.room.team." + team;
        return I18n.exists(key) ? I18n.get(key) : team;
    }

    static String kindName(DeploymentSnapshot data, SpawnPointKind kind) {
        for (var layer : DeploymentSchema.find(data.room().gameType()).orElseThrow().layers())
            if (layer.kind() == kind) return I18n.get(layer.displayNameKey());
        return kind.serializedName();
    }

    static String reason(String code) {
        String key = "screen.codpattern.map_admin.disabled." + code;
        return I18n.exists(key) ? I18n.get(key) : t(code);
    }

    private void checks() {
        int count = data.points().size();
        boolean complete = checks.cursor() == count;
        String title = !complete ? t("scan", checks.cursor(), count) : t("checked", count, checks.problems().size());
        hud.text(x, y + 41, WIDTH, title + "    ·    " + t(data.endConfigured() ? "configured" : "end_missing"), BLUE);
        hud.text(x, y + 60, WIDTH, data.blocked().isEmpty() ? t("checks_note") : reason(data.blocked()), WARNING);
        int teams = data.teams().size();
        rows(teams + checks.problems().size());
        for (int i = offset; i < stop(); i++) {
            if (i < teams) {
                String name = data.teams().get(i);
                int initial = checks.count(name, INITIAL);
                String label = teamName(name) + "    ·    " + kindName(data, INITIAL) + "   " + initial;
                if (workspace.dynamic()) {
                    int dynamic = checks.count(name, DYNAMIC_CANDIDATE);
                    label += "    ·    " + kindName(data, DYNAMIC_CANDIDATE) + "   " + dynamic;
                    if (complete && dynamic == 0) label += "    " + t("fallback");
                }
                if (complete && initial == 0) label += "    " + t("initial_missing");
                row(i, label, false, () -> workspace.layer(name, INITIAL));
            } else {
                var issue = checks.problems().get(i - teams);
                var p = issue.point();
                row(i, teamName(p.team()) + "    " + kindName(data, p.kind()) + "    #" + issue.index()
                        + "    ·    " + reason(issue.reason()), false, () -> {
                    workspace.layer(p.team(), p.kind());
                    workspace.selectPoint(p);
                    viewport.focus();
                });
            }
        }
        action(0, 2, admin("refresh"), false, () -> open(Page.CHECKS));
        action(1, 2, admin("back"), false, this::dismiss);
    }

    private void summary(List<PointDraft.Delta> changes, String note) {
        hud.text(x, y + 46, WIDTH, note, WARNING);
        var draft = workspace.draft();
        var area = workspace.resizing() ? workspace.range() : draft.conflict() ? draft.conflictRange() : draft.changes().range();
        if (area != null) {
            String current = AreaForm.pos(draft.baseline().first()) + " / " + AreaForm.pos(draft.baseline().second());
            String next = AreaForm.pos(area.first()) + " / " + AreaForm.pos(area.second());
            hud.text(x, y + 64, WIDTH, t("range_resize") + "    " + current + "    →    " + next, GOLD);
        }
        rows(changes.size());
        if (area == null && changes.isEmpty() && page != Page.MERGE) hud.text(x, y + 91, WIDTH, t("no_changes"), MUTED);
        for (int i = offset; i < stop(); i++) {
            var delta = changes.get(i);
            String info = teamName(delta.team()) + "    " + kindName(data, delta.kind()) + "    "
                    + t("delta", delta.before(), delta.after(), delta.changed());
            if (delta.conflict()) info += "    ·    " + t("server_count", delta.current());
            hud.text(x, rowY(i) + 3, WIDTH - 10, info, delta.conflict() ? WARNING : WHITE);
        }
    }

    private int size;
    private void rows(int count) {
        size = count;
        limit = Math.max(0, count - VISIBLE);
        offset = Mth.clamp(offset, 0, limit);
        if (count > VISIBLE) {
            int thumb = Math.max(6, ROW * VISIBLE * VISIBLE / count);
            hud.panel(x + WIDTH - 4, rowY(offset) + (ROW * VISIBLE - thumb) * offset / limit, 3, thumb, GOLD);
        }
    }
    private int stop() { return Math.min(size, offset + VISIBLE); }
    private int rowY(int i) { return y + 82 + (i - offset) * ROW; }
    private void run(Runnable action) {
        if (!valid()) { dismiss(); return; }
        dismiss();
        action.run();
    }
    private void row(int i, String label, boolean chosen, Runnable action) {
        hud.button(x, rowY(i), WIDTH - 9, label, chosen, () -> run(action));
    }
    private void action(int index, int count, String label, boolean primary, Runnable action) {
        action(index, count, label, primary, action, 315);
    }
    private void action(int index, int count, String label, boolean primary, Runnable action, int top) {
        int w = (WIDTH + 4) / count;
        hud.button(x + index * w, y + top, w - 4, label, primary, () -> run(action));
    }
}
