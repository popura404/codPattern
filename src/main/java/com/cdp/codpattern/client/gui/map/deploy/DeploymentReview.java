package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.util.Mth;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;
import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.*;

/** All destructive and whole-map actions review the captured target. A changed snapshot cancels review. */
final class DeploymentReview {
    private Runnable navigation;
    enum Page { NAVIGATE, CHECKS, HISTORY, CLEAR, DISCARD, SUBMIT, EXIT, MERGE, CONFLICT, TEAMS, CHOOSE, MERGE_ONE, REPAIR }
    record Choice(String text, boolean active, Runnable action) {}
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
    private ElementDraft elements;
    private long version;
    private String title, hint;
    private int count;
    private IntFunction<Choice> choices;
    private List<Choice> entries;
    private Element donor;
    private BiConsumer<String,String> locate;

    DeploymentReview(DeploymentWorkspace workspace, DeploymentViewport viewport, DeploymentHud hud) {
        this.workspace = workspace;
        this.viewport = viewport;
        this.hud = hud;
    }

    boolean active() { return page != null; }
    void onProblem(BiConsumer<String,String> callback) { locate = callback; }
    void navigate(Runnable next) {
        open(Page.NAVIGATE);
        if (page == Page.NAVIGATE) navigation = next;
    }
    void dismiss() {
        navigation = null;
        page = null;
        checks = null;
        data = null;
        elements = null;
        entries = null;
        choices = null;
        donor = null;
    }

    void open(Page next) {
        if (workspace.writing()) return;
        if (workspace.elements() != null) {
            openElements(next);
            return;
        }
        if (workspace.snapshot() == null) return;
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
        if (elements != null) return active() && elements == workspace.elements()
                && version == elements.version() && !workspace.writing();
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
        hud.text(x, y, WIDTH - 30, page == Page.CHOOSE ? title : t(page.name().toLowerCase(java.util.Locale.ROOT)), GOLD);
        var room = elements != null ? elements.base().room() : data.room();
        String dimension = elements != null ? elements.base().dimension() : data.dimension();
        hud.text(x, y + 21, WIDTH, room.mapName() + "   ·   " + room.gameType() + "   ·   " + dimension, WHITE);
        hud.button(x + WIDTH - 23, y, 23, "×", false, this::dismiss);
        if (elements != null) {
            displayElements(elements);
            return;
        }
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
            case NAVIGATE -> {
                summary(draft.summary(), t("navigate_note"));
                navigationButtons();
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

    void choose(String title, String hint, int count, IntFunction<Choice> choices) {
        if (workspace.elements() == null || workspace.writing()) return;
        open(Page.CHOOSE);
        this.title = title;
        this.hint = hint;
        this.count = count;
        this.choices = choices;
    }

    private void openElements(Page next) {
        dismiss();
        var d = workspace.elements();
        elements = d;
        version = d.version();
        page = next;
        offset = limit = 0;
        viewport.cancel();
        switch (page) {
            case HISTORY -> {
                var history = d.history();
                offset = Math.max(0, d.step() - VISIBLE + 2);
                count = history.size() + 1;
                choices = i -> new Choice("#" + i + "    " + t(i == 0 ? "baseline" : history.get(i - 1)),
                        d.step() == i, () -> { if (workspace.editable()) d.jump(i); });
            }
            case CHECKS -> entries = ElementInspection.problems(d, workspace.problems(), locate);
            case MERGE -> {
                var donors = d.elements().stream().filter(e -> e.layer().equals(d.layer().id())
                        && !e.scope().equals(d.scope())).toList();
                count = donors.size();
                choices = i -> {
                    var e = donors.get(i);
                    return new Choice(ElementOptions.label(d.descriptor(), e.scope()) + "   ·   "
                            + ElementOptions.describe(d.descriptor(), e), false, () -> {
                        open(Page.MERGE_ONE);
                        donor = e;
                    });
                };
            }
            case NAVIGATE, EXIT, SUBMIT, DISCARD, CONFLICT -> entries = ElementInspection.changes(d);
            default -> { }
        }
    }

    private void displayElements(ElementDraft d) {
        String name = ElementOptions.label(d.descriptor(), d.layer().id()) + "   /   "
                + ElementOptions.label(d.descriptor(), d.scope());
        switch (page) {
            case HISTORY, CHOOSE, MERGE -> {
                String note = page == Page.CHOOSE ? hint : page == Page.MERGE ? t("choose_source", name)
                        : t("history_steps", d.step(), count - 1);
                hud.text(x, y + 45, WIDTH, note, BLUE);
                rows(count);
                if (count == 0) hud.text(x, y + 86, WIDTH, t("no_choices"), MUTED);
                for (int i = offset; i < stop(); i++) {
                    var choice = choices.apply(i);
                    row(i, choice.text(), choice.active(), choice.action());
                }
                pageButtons();
            }
            case CLEAR -> {
                hud.text(x, y + 60, WIDTH, t("clear_elements", name, d.visible().size()), WARNING);
                hud.text(x, y + 83, WIDTH, t("clear_note"), MUTED);
                confirm(t("clear"), () -> workspace.message(d.clear()));
            }
            case MERGE_ONE -> {
                var source = donor;
                hud.text(x, y + 60, WIDTH, t("merge_item", name, d.visible().size(), d.visible().size() + 1), WARNING);
                hud.text(x, y + 83, WIDTH, ElementOptions.label(d.descriptor(), source.scope()) + "   ·   "
                        + ElementOptions.describe(d.descriptor(), source), WHITE);
                confirm(t("merge"), () -> workspace.message(d.merge(source.id())));
            }
            case REPAIR -> {
                hud.text(x, y + 60, WIDTH, t("repair_note"), WARNING);
                hud.text(x, y + 83, WIDTH, name + "   ·   " + ElementOptions.describe(d.descriptor(), d.selected()), WHITE);
                confirm(t("repair"), () -> workspace.message(d.repair()));
            }
            case CHECKS -> {
                hud.text(x, y + 43, WIDTH, t("element_checks", d.elements().size(), entries.size()), BLUE);
                hud.text(x, y + 61, WIDTH, t("element_check_note"), MUTED);
                rows(entries.size());
                for (int i = offset; i < stop(); i++) {
                    var entry = entries.get(i);
                    if (entry.action() != null) row(i, entry.text(), false, entry.action());
                    else hud.text(x, rowY(i) + 3, WIDTH - 9, entry.text(), WARNING);
                }
                action(0, 2, admin("refresh"), false, () -> open(Page.CHECKS));
                action(1, 2, admin("back"), false, this::dismiss);
            }
            case NAVIGATE, DISCARD, CONFLICT, EXIT, SUBMIT -> {
                boolean exit = page == Page.EXIT;
                String note = page == Page.NAVIGATE ? t("navigate_note") : page == Page.DISCARD ? t("discard_note") : d.uncertain()
                        ? t("unknown_result") : d.conflict() ? t("stale") : t("submit_note");
                hud.text(x, y + 43, WIDTH, note, WARNING);
                hud.text(x, y + 61, WIDTH, d.differences(), BLUE);
                rows(entries.size());
                for (int i = offset; i < stop(); i++)
                    hud.text(x, rowY(i) + 3, WIDTH - 9, entries.get(i).text(), entries.get(i).active() ? GOLD : WHITE);
                if (page == Page.NAVIGATE) {
                    navigationButtons();
                } else if (page == Page.DISCARD) {
                    confirm(t("discard"), () -> workspace.discard(false));
                } else if (page == Page.CONFLICT) {
                    action(0, 3, admin("refresh"), true, workspace::refresh);
                    if (!d.uncertain()) action(1, 3, t("discard"), false, () -> open(Page.DISCARD));
                    action(2, 3, admin("back"), false, this::dismiss);
                } else {
                    String issue = workspace.saveIssue();
                    if (d.uncertain()) action(0, 2, t("verify_save"), true, workspace::verifySave);
                    else if (issue.isEmpty()) action(0, 2, t(exit ? "save_exit" : "submit"), true, () -> workspace.save(exit));
                    else action(0, 2, reason(issue) + "    ›", false, () -> open(Page.CHECKS));
                    action(1, 2, admin("continue"), false, this::dismiss);
                    if (exit) {
                        action(0, 2, t("keep_exit"), false, workspace::keepAndExit, 341);
                        if (!d.uncertain()) action(1, 2, t("discard_exit"), false, () -> workspace.discard(true), 341);
                    }
                }
            }
            default -> dismiss();
        }
    }

    private void navigationButtons() {
        var next = navigation;
        String issue = workspace.saveIssue();
        if (workspace.uncertain()) action(0, 3, admin("refresh"), true,
                workspace.elements() == null ? workspace::refresh : workspace::verifySave);
        else if (issue.isEmpty())
            action(0, 3, t("submit"), true, () -> workspace.transition(true, next));
        else hud.text(x, y + 318, WIDTH / 3 - 4, reason(issue), WARNING);
        if (!workspace.uncertain())
            action(1, 3, t("discard"), false, () -> workspace.transition(false, next));
        action(2, 3, admin("cancel"), false, this::dismiss);
    }

    private void pageButtons() {
        if (limit > 0) {
            hud.text(x, y + 62, WIDTH, (offset + 1) + " – " + stop() + " / " + count, MUTED);
            if (offset > 0) hud.button(x, y + 315, 146, "‹   " + t("previous_page"), false, () -> scroll(-VISIBLE));
            if (offset < limit) hud.button(x + 152, y + 315, 146, t("next_page") + "   ›", false, () -> scroll(VISIBLE));
        }
        action(2, 3, admin("back"), false, this::dismiss);
    }

    private void confirm(String label, Runnable action) {
        action(0, 2, label, true, action);
        action(1, 2, admin("cancel"), false, this::dismiss);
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
