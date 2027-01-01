package com.cdp.codpattern.client.gui.map.admin;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.admin.MapAdminView.*;
import icyllis.modernui.core.Core;
import icyllis.modernui.fragment.Fragment;
import icyllis.modernui.graphics.drawable.ColorDrawable;
import icyllis.modernui.text.TextUtils;
import icyllis.modernui.util.DataSet;
import icyllis.modernui.view.Gravity;
import icyllis.modernui.view.LayoutInflater;
import icyllis.modernui.view.View;
import icyllis.modernui.view.ViewGroup;
import icyllis.modernui.widget.*;

import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import static com.cdp.codpattern.client.gui.map.admin.MapAdminView.Action.*;
import static com.cdp.codpattern.client.gui.map.admin.MapAdminWidgets.*;
import static icyllis.modernui.view.ViewGroup.LayoutParams.*;

/** Native controls only. Widget references are confined to the MUI thread. */
public final class MapAdminFragment extends Fragment {
    private volatile Consumer<Intent> send;
    private volatile boolean editing;
    private MapAdminView state;
    private MapAdminWidgets w;
    private FrameLayout root, modal;
    private LinearLayout page, overview, form, sections;
    private ScrollView scroll;
    private TextView total, empty, title, status, footer, hint, reason, note, message;
    private TextView basics, deployment, endPoint, tasks;
    private Rows adapter;
    private ListView list;
    private final EnumMap<Action, EditText> fields = new EnumMap<>(Action.class);
    private final EnumMap<Action, Button> buttons = new EnumMap<>(Action.class);
    private boolean binding;
    private long input;

    void bind(Consumer<Intent> listener) { send = listener; }
    boolean editing() { return editing; }
    void release() { send = null; }
    void publish(MapAdminView snapshot) {
        Core.postOnUiThread(() -> {
            if (send == null) return;
            var old = state;
            state = snapshot;
            if (root != null) update(old);
        });
    }

    @Override public View onCreateView(LayoutInflater inflater, ViewGroup container, DataSet saved) {
        root = new FrameLayout(requireContext());
        root.setBackground(new ColorDrawable(0xF70D0F11));
        if (state != null) update(null);
        return root;
    }

    @Override public void onDestroyView() {
        editing = false;
        fields.clear();
        buttons.clear();
        root = modal = null;
        super.onDestroyView();
    }

    private void emit(Action action, RoomId target, String value) {
        var receiver = send;
        if (binding || receiver == null) return;
        receiver.accept(new Intent(action, target, value, state.room(), state.revision(), state.form() != null,
                state.form() != null && state.form().global(), state.prompt(), ++input));
    }

    private String label(String key) { return state.labels().get(key); }

    private Button button(LinearLayout parent, Action key, String title, int color, int width, int gap) {
        var button = w.button(label(title), color, () -> emit(key, null, ""));
        buttons.put(key, button);
        return w.add(parent, button, width, 32, gap, width == 0 ? 1 : 0);
    }

    private EditText field(LinearLayout parent, Action key, String hint, int max, int gap) {
        var field = w.field(hint, max, value -> emit(key, null, value));
        fields.put(key, field);
        field.setOnFocusChangeListener((v, focus) -> editing = focus);
        return w.add(parent, field, 0, 32, gap, 1);
    }

    private void build() {
        root.removeAllViews();
        fields.clear();
        buttons.clear();
        editing = false;
        modal = null;
        w = new MapAdminWidgets(requireContext(), state);
        page = w.line(true, 0, 15);
        root.addView(page, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        var top = w.block(page, w.line(false, 0, 0), 0);
        w.add(top, w.text(label("title"), 20, LIGHT), WRAP_CONTENT, WRAP_CONTENT, 0, 0);
        button(top, CHOOSE_MODE, "title", NORMAL, 174, 18);
        field(top, SEARCH, label("search"), 100, 7);
        button(top, REFRESH, "refresh", NORMAL, WRAP_CONTENT, 7);
        button(top, DEFAULTS, "global", NORMAL, WRAP_CONTENT, 7);
        button(top, BACK, "back", NORMAL, WRAP_CONTENT, 7);
        var body = w.add(page, w.line(false, 0, 0), MATCH_PARENT, 0, 13, 1);
        var left = w.add(body, w.line(true, PANEL, 9), 0, MATCH_PARENT, 0, 0.3f);
        total = w.block(left, w.text("", 13, MUTED), 0);
        empty = w.block(left, w.text("", 14, MUTED), 12);
        list = w.add(left, new ListView(w.context), MATCH_PARENT, 0, 7, 1);
        list.setDivider(new ColorDrawable(PANEL));
        list.setDividerHeight(w.px(3));
        list.setSelector(w.shape(0x664E575E));
        list.setAdapter(adapter = new Rows());
        list.setOnItemClickListener((parent, v, index, id) -> {
            if (index >= 0 && index < adapter.rows.size()) emit(SELECT, adapter.rows.get(index).room(), "");
        });
        var right = w.add(body, w.line(true, PANEL, 14), 0, MATCH_PARENT, 10, 0.7f);
        var header = w.block(right, w.line(false, 0, 0), 0);
        title = w.add(header, w.text("", 21, LIGHT), 0, WRAP_CONTENT, 0, 1);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        status = w.add(header, w.text("", 14, GOLD), WRAP_CONTENT, WRAP_CONTENT, 8, 0);
        scroll = w.add(right, new ScrollView(w.context), MATCH_PARENT, 0, 6, 1);
        scroll.setVerticalScrollBarEnabled(true);
        sections = w.line(true, 0, 0);
        scroll.addView(sections, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        buildOverview();
        buildForm();
        footer = w.block(page, w.text("", 13, MUTED), 9);
        footer.setMaxLines(2);
        footer.setEllipsize(TextUtils.TruncateAt.END);
    }

    private TextView section(String title) {
        var section = w.block(overview, w.line(true, 0xFF1E2226, 10), 8);
        w.block(section, w.text(label(title), 13, GOLD), 0);
        return w.block(section, w.text("", 14, LIGHT), 4);
    }

    private void buildOverview() {
        overview = w.block(sections, w.line(true, 0, 0), 0);
        var row = w.block(overview, w.line(false, 0, 0), 4);
        field(row, NAME, label("name"), 100, 0);
        button(row, RENAME, "save", PRIMARY, WRAP_CONTENT, 7);
        hint = w.block(overview, w.text("", 13, GOLD), 4);
        reason = w.block(overview, w.text("", 13, 0xFFFFAE92), 4);
        basics = section("tp.basic_tab");
        deployment = section("deployment");
        endPoint = section("tp.map_tab");
        var end = w.block(overview, w.line(false, 0, 0), 4);
        button(end, END_POINT, "tp.map_tab", NORMAL, WRAP_CONTENT, 0);
        tasks = section("tasks");
        w.block(overview, w.text(label("maintenance"), 13, 0xFFFFABAB), 16);
        var actions = w.block(overview, w.line(false, 0, 0), 6);
        button(actions, FORCE, "force_end", NORMAL, 0, 0);
        button(actions, DELETE, "delete", DANGER, 0, 8);
        button(actions, RETRY, "retry_deletion", DANGER, 0, 0);
        button(actions, CANCEL_DELETE, "cancel_deletion", NORMAL, 0, 8);
    }

    private void buildForm() {
        form = w.block(sections, w.line(true, 0, 0), 0);
        note = w.block(form, w.text("", 14, MUTED), 5);
        var world = w.block(form, w.line(false, 0, 0), 16);
        w.add(world, w.text(label("world"), 14, MUTED), WRAP_CONTENT, WRAP_CONTENT, 0, 0);
        field(world, DIMENSION, label("world"), 128, 8);
        var coordinates = w.block(form, w.line(false, 0, 0), 10);
        for (var axis : List.of(X, Y, Z, YAW)) {
            String name = axis == YAW ? label("rotation") : axis.name();
            w.add(coordinates, w.text(name, 14, MUTED), WRAP_CONTENT, WRAP_CONTENT, axis == X ? 0 : 8, 0);
            field(coordinates, axis, name, 16, 5);
        }
        var fill = w.block(form, w.line(false, 0, 0), 12);
        button(fill, CURRENT, "tp.current", NORMAL, 0, 0);
        button(fill, FILL, "tp.global", NORMAL, 0, 8);
        message = w.block(form, w.text("", 14, GOLD), 15);
        var bottom = w.block(form, w.line(false, 0, 0), 15);
        button(bottom, SAVE, "tp.save", PRIMARY, 0, 0);
        button(bottom, CLEAR_POINT, "tp.clear", DANGER, 0, 8);
    }

    private void update(MapAdminView old) {
        binding = true;
        try {
            boolean rebuild = old == null || old.labels() != state.labels() || old.width() != state.width()
                    || old.height() != state.height();
            Action focus = null;
            if (rebuild) {
                for (var entry : fields.entrySet()) if (entry.getValue().isFocused()) focus = entry.getKey();
                build();
            }
            boolean settings = state.form() != null;
            boolean targetChanged = old == null || !Objects.equals(old.room(), state.room())
                    || settings != (old.form() != null) || settings && old.form() != null && old.form().global() != state.form().global();
            if (targetChanged) scroll.scrollTo(0, 0);
            caption(buttons.get(CHOOSE_MODE), state.filter() + "  ▾");
            buttons.get(CHOOSE_MODE).setTooltipText(state.filter());
            for (Action key : List.of(CHOOSE_MODE, REFRESH, DEFAULTS)) buttons.get(key).setEnabled(state.browse());
            buttons.get(DEFAULTS).setVisibility(settings && state.form().global() ? View.GONE : View.VISIBLE);
            caption(buttons.get(BACK), label(settings ? "tp.basic_tab" : "back"));
            edit(SEARCH, state.search(), state.browse());
            caption(total, state.total());
            show(empty, state.rows().isEmpty() ? state.empty() : "");
            list.setEnabled(state.browse());
            adapter.update();
            caption(title, settings ? state.form().title() : state.title());
            title.setTooltipText(title.getText());
            show(status, settings ? "" : state.status());
            overview.setVisibility(settings ? View.GONE : View.VISIBLE);
            form.setVisibility(settings ? View.VISIBLE : View.GONE);
            if (settings) updateForm(state.form());
            else updateOverview();
            caption(footer, state.footer());
            if (rebuild || !Objects.equals(state.prompt(), old.prompt())) overlay();
            if (focus != null && !targetChanged && modal == null) fields.get(focus).requestFocus();
        } finally {
            binding = false;
        }
    }

    private void updateOverview() {
        // Put live recovery above the fold without reparenting any editable controls.
        var progress = (View) tasks.getParent();
        int position = state.deleting() || state.retryEnd() ? 3 : overview.getChildCount() - 3;
        if (overview.indexOfChild(progress) != position) {
            overview.removeView(progress);
            overview.addView(progress, position);
        }
        edit(NAME, state.name(), state.editingName());
        buttons.get(RENAME).setEnabled(state.rename());
        show(hint, state.validation());
        show(reason, state.reason());
        caption(basics, state.basics());
        sectionText(deployment, state.deployment());
        sectionText(endPoint, state.endPoint());
        sectionText(tasks, state.tasks());
        buttons.get(END_POINT).setEnabled(state.endEdit());
        caption(buttons.get(FORCE), label(state.retryEnd() ? "retry_end" : "force_end"));
        buttons.get(FORCE).setEnabled(state.force());
        buttons.get(DELETE).setEnabled(state.remove());
        buttons.get(RETRY).setEnabled(state.retry());
        buttons.get(CANCEL_DELETE).setEnabled(state.cancel());
        buttons.get(FORCE).setVisibility(state.deleting() ? View.GONE : View.VISIBLE);
        buttons.get(DELETE).setVisibility(state.deleting() ? View.GONE : View.VISIBLE);
        buttons.get(RETRY).setVisibility(state.deleting() ? View.VISIBLE : View.GONE);
        buttons.get(CANCEL_DELETE).setVisibility(state.cancel() ? View.VISIBLE : View.GONE);
    }

    private void updateForm(Form value) {
        caption(note, label(value.global() ? "tp.global_note" : "tp.map_note"));
        edit(DIMENSION, value.dimension(), value.editable());
        edit(X, value.x(), value.editable());
        edit(Y, value.y(), value.editable());
        edit(Z, value.z(), value.editable());
        edit(YAW, value.yaw(), value.editable());
        caption(message, value.message());
        buttons.get(FILL).setVisibility(value.global() ? View.GONE : View.VISIBLE);
        buttons.get(CURRENT).setEnabled(value.editable());
        buttons.get(FILL).setEnabled(value.canFill());
        buttons.get(SAVE).setEnabled(value.save());
        buttons.get(CLEAR_POINT).setVisibility(value.global() ? View.GONE : View.VISIBLE);
        buttons.get(CLEAR_POINT).setEnabled(value.canClear());
    }

    private void edit(Action key, String value, boolean enabled) {
        EditText field = fields.get(key);
        field.setEnabled(enabled);
        if (state.input() >= input && !value.contentEquals(field.getText())) {
            field.setText(value);
            field.setSelection(field.getText().length());
        }
    }

    private static void show(TextView view, String text) {
        view.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        caption(view, text);
    }

    private static void sectionText(TextView view, String text) {
        ((View) view.getParent()).setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        caption(view, text);
    }

    private void overlay() {
        if (modal != null) root.removeView(modal);
        modal = null;
        var dialog = state.prompt();
        if (dialog == null) {
            page.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            return;
        }
        if (page.findFocus() != null) page.findFocus().clearFocus();
        page.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        modal = new FrameLayout(w.context);
        modal.setClickable(true);
        modal.setBackground(new ColorDrawable(0xC0000000));
        root.addView(modal, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        var panel = w.line(true, PANEL, 16);
        boolean modes = dialog.type() == CHOOSE_MODE;
        modal.addView(panel, new FrameLayout.LayoutParams(w.px(510), w.px(modes ? 380 : 265), Gravity.CENTER));
        var body = w.add(panel, new ScrollView(w.context), MATCH_PARENT, 0, 0, 1);
        var content = w.line(true, 0, 0);
        body.addView(content, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        w.block(content, w.text(dialog.title(), 18, GOLD), 0);
        if (modes) {
            for (var option : state.modes()) {
                var button = w.button(option.name(), NORMAL, () -> emit(MODE, null, option.id()));
                button.setTooltipText(option.name());
                w.add(content, button, MATCH_PARENT, 32, 6, 0);
            }
        } else w.block(content, w.text(dialog.description(), 15, LIGHT), 13);
        var row = w.block(panel, w.line(false, 0, 0), 12);
        boolean dirty = dialog.type() == KEEP;
        var cancel = w.add(row, w.button(label(dirty ? "continue" : "cancel"), NORMAL,
                () -> emit(CANCEL, null, "")), 0, 34, 0, 1);
        if (dirty) w.add(row, w.button(label("keep"), PRIMARY, () -> emit(KEEP, null, "")), 0, 34, 7, 1);
        if (!modes) w.add(row, w.button(label(dirty ? "discard" : "confirm"), DANGER,
                () -> emit(dirty ? DISCARD : ACCEPT, null, "")), 0, 34, 7, 1);
        cancel.requestFocus();
    }

    private final class Rows extends BaseAdapter {
        private List<Row> rows = List.of();
        private RoomId selected;
        void update() {
            if (rows == state.rows() && Objects.equals(selected, state.room())) return;
            boolean changed = !Objects.equals(selected, state.room());
            rows = state.rows();
            selected = state.room();
            notifyDataSetChanged();
            if (changed) for (int i = 0; i < rows.size(); i++)
                if (rows.get(i).room().equals(selected)) { list.setSelection(i); break; }
        }
        @Override public int getCount() { return rows.size(); }
        @Override public Row getItem(int index) { return rows.get(index); }
        @Override public long getItemId(int index) { return index; }
        @Override public View getView(int index, View recycled, ViewGroup parent) {
            var row = getItem(index);
            boolean chosen = row.room().equals(selected);
            var item = recycled instanceof LinearLayout old ? old : w.line(true, 0, 8);
            if (item.getChildCount() == 0) {
                for (int size : new int[]{15, 12}) {
                    var label = w.block(item, w.text("", size, MUTED), 1);
                    label.setSingleLine();
                    label.setEllipsize(TextUtils.TruncateAt.END);
                }
            }
            item.setBackground(w.shape(chosen ? 0xFF40321F : 0x551E2225));
            var name = (TextView) item.getChildAt(0);
            name.setTextColor(chosen ? GOLD : LIGHT);
            name.setText(row.room().mapName());
            ((TextView) item.getChildAt(1)).setText(row.subtitle());
            item.setTooltipText(row.room().mapName() + " · " + row.subtitle());
            return item;
        }
    }
}
