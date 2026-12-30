package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.client.gui.map.deploy.DeploymentReview.Choice;
import com.cdp.codpattern.client.gui.modern.CanvasEditBox;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.function.IntConsumer;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;
import static com.cdp.codpattern.client.gui.map.deploy.DeploymentReview.Page.*;

/** A single focused editor overlays the active virtual row. Row callbacks capture the displayed ID and revision. */
final class ElementOptions {
    private static final int ROW = 23;
    private final DeploymentWorkspace workspace;
    private final DeploymentViewport viewport;
    private final DeploymentReview review;
    private final DeploymentHud hud;
    private final EditBox input;
    private final List<IntConsumer> rows = new ArrayList<>();
    private ElementDraft draft;
    private String target = "", slot = "", initial = "";
    private Function<String, String> update;
    private long editingVersion;
    private int x, w, scroll, limit, problemCount;
    private boolean invalid;
    private String reveal = "";

    ElementOptions(Font font, DeploymentWorkspace workspace, DeploymentViewport viewport,
                   DeploymentReview review, DeploymentHud hud) {
        this.workspace = workspace;
        this.viewport = viewport;
        this.review = review;
        this.hud = hud;
        input = new CanvasEditBox(font, 0, 0, 80, 19, Component.empty());
        input.setMaxLength(512);
    }

    static String label(DeploymentDescriptor descriptor, String key) {
        var id = descriptor.id();
        String name = "deployment." + id.getNamespace() + "." + id.getPath() + "." + key;
        return I18n.exists(name) ? I18n.get(name) : key;
    }

    static String describe(DeploymentDescriptor desc, Element e) {
        String text = desc.layer(e.layer()).fields().stream().filter(f -> f.kind() == Kind.TEXT && f.visible(e.fields()))
                .map(f -> e.fields().getOrDefault(f.id(), List.of())).filter(v -> !v.isEmpty() && !v.get(0).isBlank())
                .findFirst().map(v -> v.get(0) + "    ").orElse("");
        return text + AreaForm.pos(e.anchors().values().stream().findFirst().orElse(null)) + "    ·    " + e.id();
    }

    boolean typing() { return update != null; }
    void tick() { if (typing()) input.tick(); }
    void blur() {
        input.setFocused(false);
        slot = initial = "";
        update = null;
        invalid = false;
    }
    void hide() {
        blur();
        rows.clear();
        draft = null;
        target = reveal = "";
        scroll = limit = 0;
    }
    void reveal(String key) { reveal = key; }
    void scroll(int amount) { if (commit()) scroll = Mth.clamp(scroll + amount, 0, limit); }
    boolean click(double mx, double my, int button) {
        if (input.isMouseOver(mx, my)) {
            input.mouseClicked(mx, my, button);
            return true;
        }
        return !commit() || button != 0;
    }
    void key(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_TAB) commit();
        else input.keyPressed(key, scan, modifiers);
    }
    boolean character(char c, int modifiers) { return typing() && input.charTyped(c, modifiers); }
    void render(GuiGraphics g, int mx, int my, float partial) {
        if (typing()) input.render(g, mx, my, partial);
    }
    boolean commit() {
        if (!typing()) return true;
        if (draft == null || workspace.elements() != draft || editingVersion != draft.version() || !workspace.editable()) {
            blur();
            return false;
        }
        String value = input.getValue();
        String issue = initial.equals(value) ? "" : update.apply(value);
        workspace.message(issue);
        if (issue.isEmpty()) {
            blur();
            return true;
        }
        invalid = true;
        input.setFocused(true);
        return false;
    }

    private void cell(String key, int left, int y, int width, String value, String hint, Function<String, String> submit) {
        if (key.equals(slot)) {
            input.setX(left);
            input.setY(y);
            input.setWidth(width);
            input.setTextColor(invalid ? WARNING : WHITE);
            return;
        }
        hud.button(left, y, width, value.isEmpty() ? hint : value, false, () -> {
            if (!workspace.editable()) return;
            editingVersion = draft.version();
            slot = key;
            initial = value;
            update = submit;
            input.setMessage(Component.literal(hint));
            input.setHint(Component.literal(hint));
            input.setValue(value);
            input.setFocused(true);
            input.moveCursorToEnd();
            input.setHighlightPos(0);
        });
    }

    void build(int left, int width, int bottom, Runnable list, boolean objects) {
        draft = workspace.elements();
        var layer = draft.layer();
        var e = draft.selected();
        String next = layer.id() + "\n" + draft.scope() + "\n" + (e == null ? "" : e.id());
        if (!next.equals(target)) {
            scroll = 0;
            target = next;
            blur();
        }
        if (typing() && (editingVersion != draft.version() || !workspace.editable())) blur();
        x = left;
        w = width;
        int y = 137;
        var desc = draft.descriptor();
        hud.button(x, y, w, label(desc, layer.section()) + "   /   " + label(desc, layer.id()) + "   ›",
                false, this::chooseLayer);
        y += ROW;
        if (layer.keys().size() > 1) {
            hud.button(x, y, w, t("scope", label(desc, draft.scope())) + "   ›", false, this::chooseScope);
            y += ROW;
        }
        boolean clear = can(Action.CLEAR);
        boolean merge = can(Action.MERGE) && layer.keys().size() > 1;
        int size = (w + 4) / (1 + (clear ? 1 : 0) + (merge ? 1 : 0));
        hud.button(x, y, size - 4, t("list_count", draft.visible().size()), objects, list);
        if (clear) hud.button(x + size, y, size - 4, t("clear"), false, () -> review.open(CLEAR));
        if (merge) hud.button(x + w - size + 4, y, size - 4, t("merge"), false, () -> review.open(MERGE));
        y += ROW + 2;

        rows.clear();
        if (!DeploymentComponents.supports(layer)) text(t("component_missing"), WARNING);
        else if (draft.uncertain()) button(t("verify_save"), true, workspace::verifySave);
        else if (draft.conflict()) button(t("conflict"), true, () -> review.open(CONFLICT));
        else if (!workspace.editable()) text(draft.base().blocked().isEmpty() ? t("readonly")
                : DeploymentReview.reason(draft.base().blocked()), WARNING);
        // A delayed validation response must not move a focused input out of its visible row.
        if (!typing()) problemCount = workspace.problems().size();
        if (problemCount > 0) button(t("problem_count", problemCount), true, () -> review.open(CHECKS));
        if (can(Action.ADD) && (viewport.tool().equals("place") || !draft.pending().isEmpty())) {
            String key = draft.anchor();
            if (key != null && !key.isEmpty()) {
                var pick = layer.anchors().get(key);
                text(t("anchor_hint", label(desc, key)), GOLD);
                if (pick != null) text(t("pick_" + pick.name().toLowerCase(Locale.ROOT)), BLUE);
            }
            draft.pending().forEach((name, position) -> text(label(desc, name) + "   " + AreaForm.pos(position), WHITE));
            if (!draft.pending().isEmpty()) button(t("cancel_pending"), false, draft::cancel);
            if (layer.shape() == Shape.POINT) numeric(t("new_yaw"), "new_yaw", workspace.yaw(), false, true);
        }
        if (e == null) {
            if (draft.visible().isEmpty()) text(t("no_elements"), MUTED);
            else text(t("choose_element"), MUTED);
        } else selected(layer, e);
        text(draft.base().dimension(), MUTED);
        var bounds = draft.bounds();
        text("A   " + AreaForm.pos(bounds.first()), WHITE);
        text("B   " + AreaForm.pos(bounds.second()), WHITE);
        if (workspace.dirty() && !draft.uncertain()) button(t("discard"), false, () -> review.open(DISCARD));

        int visible = Math.max(1, (bottom - y) / ROW);
        limit = Math.max(0, rows.size() - visible);
        scroll = Mth.clamp(scroll, 0, limit);
        for (int i = scroll; i < Math.min(rows.size(), scroll + visible); i++)
            rows.get(i).accept(y + ROW * (i - scroll));
        if (limit > 0) {
            int track = visible * ROW, thumb = Math.max(8, track * visible / rows.size());
            hud.panel(x + w + 3, y + scroll * (track - thumb) / limit, 2, thumb, GOLD);
        }
        reveal = "";
    }

    private boolean can(Action action) {
        return workspace.editable() && draft.allowed(action) && DeploymentComponents.supports(draft.layer());
    }
    private void button(String title, boolean active, Runnable action) {
        rows.add(y -> hud.button(x, y, w, title, active, action));
    }
    private void text(String text, int color) { rows.add(y -> hud.text(x, y + 3, w, text, color)); }
    private void locate(String field) {
        if (field.equals(reveal)) scroll = Math.max(0, rows.size() - 1);
    }
    private void chooseLayer() {
        var desc = draft.descriptor();
        var layers = desc.layers().stream().filter(l -> !l.keys().isEmpty()).toList();
        var totals = new HashMap<String,Integer>();
        for (var e : draft.elements()) totals.merge(e.layer(), 1, Integer::sum);
        review.choose(t("layers"), t("section_layer"), layers.size(), i -> {
            var layer = layers.get(i);
            String name = label(desc, layer.section()) + "   /   " + label(desc, layer.id()) + "   ·   "
                    + totals.getOrDefault(layer.id(), 0);
            if (!DeploymentComponents.supports(layer)) name += "    " + t("readonly");
            return new Choice(name, layer.equals(draft.layer()), () -> switchTo(layer,
                    layer.keys().contains(draft.scope()) ? draft.scope() : layer.keys().get(0)));
        });
    }
    private void chooseScope() {
        var layer = draft.layer();
        var totals = new HashMap<String,Integer>();
        for (var e : draft.elements()) if (e.layer().equals(layer.id())) totals.merge(e.scope(), 1, Integer::sum);
        review.choose(t("scopes"), label(draft.descriptor(), layer.id()), layer.keys().size(), i -> {
            String scope = layer.keys().get(i);
            String name = label(draft.descriptor(), scope) + "   ·   " + totals.getOrDefault(scope, 0);
            return new Choice(name, scope.equals(draft.scope()), () -> switchTo(layer, scope));
        });
    }
    private void switchTo(Layer layer, String scope) {
        if (!draft.pending().isEmpty()) {
            workspace.message("finish_pending");
            return;
        }
        draft.layer(layer.id(), scope);
        if (!can(Action.ADD) || !"place".equals(viewport.tool())) viewport.tool("select");
        workspace.message("");
    }

    private void selected(Layer layer, Element e) {
        var desc = draft.descriptor();
        int half = (w - 4) / 2;
        rows.add(y -> {
            hud.button(x, y, w - 25, describe(desc, e), true, viewport::focus);
            hud.button(x + w - 21, y, 21, "×", false, () -> draft.select(""));
        });
        if (can(Action.REORDER)) {
            int index = draft.visible().indexOf(e);
            rows.add(y -> {
                if (index > 0) hud.button(x, y, half, t("earlier"), false, () -> workspace.message(draft.reorder(-1)));
                if (index + 1 < draft.visible().size())
                    hud.button(x + half + 4, y, half, t("later"), false, () -> workspace.message(draft.reorder(1)));
            });
        }
        for (var anchor : layer.anchors().keySet()) {
            locate(anchor);
            String name = label(desc, anchor) + "   " + AreaForm.pos(e.anchors().get(anchor));
            if (can(Action.MOVE) && layer.anchors().size() > 1) {
                button(name, anchor.equals(viewport.anchor()) && "move".equals(viewport.tool()), () -> {
                    viewport.tool("move");
                    viewport.anchor(anchor);
                });
            } else text(name, BLUE);
        }
        if (can(Action.ROTATE)) {
            numeric(t("yaw"), "yaw", e.yaw(), false, false);
            numeric(t("pitch"), "pitch", e.pitch(), true, false);
            button(t("use_camera"), false, () -> workspace.message(draft.rotate(Mth.wrapDegrees(viewport.yaw()), e.pitch())));
        }
        if (can(Action.EDIT) && !layer.component().isEmpty()) {
            button(t("custom_editor"), false, () -> {
                var current = draft;
                long version = current.version();
                if (!DeploymentComponents.edit(layer, e, fields -> Minecraft.getInstance().execute(() -> {
                    if (current == draft && current == workspace.elements() && current.version() == version
                            && current.selected() == e && workspace.editable() && current.allowed(Action.EDIT))
                        workspace.message(current.edit(fields));
                }))) workspace.message("component_failed");
            });
        }
        for (var field : layer.fields()) {
            if (!field.visible(e.fields())) continue;
            locate(field.id());
            var values = e.fields().getOrDefault(field.id(), List.of());
            var unit = field.unit();
            String suffix = unit.isEmpty() ? "" : " (" + (I18n.exists(unit) ? I18n.get(unit) : unit) + ")";
            String title = label(desc, field.id()) + suffix + (field.required() ? " *" : "");
            if (!can(Action.EDIT) || !field.writable(e.fields())) {
                String value = field.kind() == Kind.TABLE ? t("table_rows", values.size() / field.options().size())
                        : values.isEmpty() ? t("unset") : values.size() > 1 ? t("links", values.size())
                        : option(field, values.get(0));
                text(title + "    " + value, MUTED);
                continue;
            }
            switch (field.kind()) {
                case REFERENCE, REFERENCES -> {
                    String shown = values.isEmpty() ? t("choose") : values.size() > 1 ? t("links", values.size())
                            : referenceText(values.get(0));
                    button(title + "   ·   " + shown + "   ›", false, () -> references(e, field, values));
                }
                case BOOLEAN, ENUM, RESOURCE -> {
                    String shown = values.isEmpty() ? t("unset") : option(field, values.get(0));
                    button(title + "   ·   " + shown + "   ›", false, () -> options(e, field, values));
                }
                case TABLE -> table(e, field, title, values);
                case DECIMAL, INTEGER, TEXT -> {
                    String hint = field.kind() == Kind.TEXT ? t("type_value")
                            : number(field.min()) + " … " + number(field.max());
                    String value = values.isEmpty() ? "" : values.get(0);
                    rows.add(y -> {
                        int third = w * 2 / 5;
                        hud.text(x, y + 3, third - 3, title, WHITE);
                        cell("value/" + field.id(), x + third, y, w - third, value, hint,
                                v -> scalar(e, field, v));
                    });
                }
            }
        }
        if (can(Action.REPAIR) && draft.base().elements().stream().anyMatch(e::equals))
            button(t("repair"), false, () -> review.open(REPAIR));
        if (can(Action.DELETE)) button(t("delete"), false, () -> workspace.message(draft.delete()));
    }

    private static String number(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private void numeric(String title, String id, float value, boolean pitch, boolean placing) {
        locate(id);
        rows.add(y -> {
            int left = w * 2 / 5;
            hud.text(x, y + 3, left - 3, title, GOLD);
            cell(id, x + left, y, w - left, Float.toString(value), title, v -> {
                try {
                    float angle = Float.parseFloat(v);
                    if (!Float.isFinite(angle) || pitch && Math.abs(angle) > 90) return "invalid_angle";
                    if (placing) { workspace.yaw(angle); return ""; }
                    var e = draft.selected();
                    return pitch ? draft.rotate(e.yaw(), angle) : draft.rotate(Mth.wrapDegrees(angle), e.pitch());
                } catch (NumberFormatException invalid) { return "invalid_angle"; }
            });
        });
    }

    private String option(Field field, String option) {
        return field.kind() == Kind.BOOLEAN ? t("bool_" + option) : label(draft.descriptor(), option);
    }
    private String referenceText(String id) {
        for (var item : draft.elements()) if (item.id().equals(id)) return describe(draft.descriptor(), item);
        return id;
    }
    private void options(Element e, Field field, List<String> values) {
        var choices = field.kind() == Kind.BOOLEAN ? List.of("true", "false") : field.options();
        review.choose(label(draft.descriptor(), field.id()), describe(draft.descriptor(), e), choices.size() + (field.required() ? 0 : 1), i -> {
            String value = i == choices.size() ? "" : choices.get(i);
            return new Choice(value.isEmpty() ? t("unset") : option(field, value),
                    value.isEmpty() ? values.isEmpty() : values.contains(value),
                    () -> workspace.message(change(e, field, value.isEmpty() ? List.of() : List.of(value))));
        });
    }

    private void references(Element e, Field field, List<String> values) {
        var targets = new ArrayList<Element>();
        for (var item : draft.elements()) if (item.layer().equals(field.target())) targets.add(item);
        boolean many = field.kind() == Kind.REFERENCES;
        var ids = new HashSet<String>();
        for (var item : targets) ids.add(item.id());
        var missing = values.stream().filter(id -> !ids.contains(id)).toList();
        int limit = field.collectionLimit();
        var desc = draft.descriptor();
        String title = label(desc, field.id()) + "   ·   " + label(desc, field.target());
        int count = targets.size() + missing.size() + (field.required() ? 0 : 1);
        review.choose(title, many ? t("link_limit", values.size(), limit) : describe(desc, e), count, i -> {
            if (i == targets.size() + missing.size())
                return new Choice(t("unset"), values.isEmpty(), () -> workspace.message(change(e, field, List.of())));
            var item = i < targets.size() ? targets.get(i) : null;
            String id = item == null ? missing.get(i - targets.size()) : item.id();
            String text = item == null ? t("remove_missing", id) : label(desc, item.scope()) + "    " + describe(desc, item);
            return new Choice(text, values.contains(id), () -> {
                var next = new ArrayList<>(values);
                if (item == null || many && next.contains(id)) next.remove(id);
                else if (!many) { next.clear(); next.add(id); }
                else if (next.size() >= limit) { workspace.message("reference_limit"); return; }
                else next.add(id);
                workspace.message(change(e, field, next));
            });
        });
    }

    private String scalar(Element element, Field field, String text) {
        if (text.isBlank()) return field.required() ? "field_required" : change(element, field, List.of());
        if (text.getBytes(StandardCharsets.UTF_8).length > 512) return "invalid_field";
        try {
            if (field.kind() == Kind.TEXT) {
                if (field.max() > 0 && text.codePointCount(0, text.length()) > field.max()) return "invalid_field";
            } else {
                double value = field.kind() == Kind.INTEGER ? Long.parseLong(text) : new BigDecimal(text).doubleValue();
                if (!Double.isFinite(value) || value < field.min() || value > field.max()) return "invalid_field";
            }
        } catch (NumberFormatException malformed) { return "invalid_field"; }
        return change(element, field, List.of(text));
    }

    private String change(Element element, Field field, List<String> values) {
        if (!can(Action.EDIT) || !field.writable(element.fields()) || draft.selected() != element) return "stale";
        var fields = new LinkedHashMap<>(element.fields());
        if (values.isEmpty()) fields.remove(field.id());
        else fields.put(field.id(), List.copyOf(values));
        return draft.edit(fields);
    }

    private void table(Element e, Field field, String title, List<String> values) {
        int columns = field.options().size();
        int count = values.size() / columns;
        int max = field.collectionLimit();
        if (values.size() % columns != 0) { text(t("invalid_field"), WARNING); return; }
        rows.add(y -> {
            hud.text(x, y + 3, w - 28, title + "   " + count + " / " + max, GOLD);
            if (count < max) hud.button(x + w - 22, y, 22, "+", false, () -> {
                var next = new ArrayList<>(values);
                next.addAll(Collections.nCopies(columns, ""));
                workspace.message(change(e, field, next));
            });
        });
        for (int row = 0; row < count; row++) {
            int start = row * columns;
            for (int col = 0; col < columns; col++) {
                int index = start + col;
                String column = label(draft.descriptor(), field.options().get(col));
                String label = "#" + (row + 1) + "  " + column;
                rows.add(y -> {
                    int left = w * 2 / 5;
                    hud.text(x, y + 3, left - 3, label, WHITE);
                    cell("table/" + field.id() + "/" + index, x + left, y, w - left - 24, values.get(index), column, v -> {
                        if (v.getBytes(StandardCharsets.UTF_8).length > 512) return "invalid_field";
                        var next = new ArrayList<>(values);
                        next.set(index, v);
                        return change(e, field, next);
                    });
                    if (index == start) hud.button(x + w - 21, y, 21, "−", false, () -> {
                        var next = new ArrayList<>(values);
                        next.subList(start, start + columns).clear();
                        workspace.message(change(e, field, next));
                    });
                });
            }
        }
    }
}
