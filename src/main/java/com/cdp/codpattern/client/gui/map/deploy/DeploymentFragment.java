package com.cdp.codpattern.client.gui.map.deploy;

import icyllis.modernui.R;
import icyllis.modernui.core.Core;
import icyllis.modernui.fragment.Fragment;
import icyllis.modernui.graphics.drawable.ColorDrawable;
import icyllis.modernui.graphics.drawable.ShapeDrawable;
import icyllis.modernui.resources.TypedValue;
import icyllis.modernui.text.Editable;
import icyllis.modernui.text.InputFilter;
import icyllis.modernui.text.Layout;
import icyllis.modernui.text.TextUtils;
import icyllis.modernui.text.TextWatcher;
import icyllis.modernui.util.ColorStateList;
import icyllis.modernui.util.DataSet;
import icyllis.modernui.view.Gravity;
import icyllis.modernui.view.LayoutInflater;
import icyllis.modernui.view.View;
import icyllis.modernui.view.ViewGroup;
import icyllis.modernui.widget.Button;
import icyllis.modernui.widget.EditText;
import icyllis.modernui.widget.FrameLayout;
import icyllis.modernui.widget.TextView;

import java.util.EnumMap;
import java.util.function.Consumer;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;
import static icyllis.modernui.view.ViewGroup.LayoutParams.MATCH_PARENT;

/** Native dock over the live world. Widget access is confined to the Modern UI thread. */
public final class DeploymentFragment extends Fragment {
    private static final int[][] STATES = {{R.attr.state_pressed}, {R.attr.state_focused}, {R.attr.state_hovered}, {}};
    private final EnumMap<FieldId, EditText> fields = new EnumMap<>(FieldId.class);
    private volatile Consumer<Input> send;
    private Scene scene;
    private FrameLayout root, controls;
    private TextView coordinates;
    private boolean binding;

    void bind(Consumer<Input> receiver) { send = receiver; }
    void release() { send = null; }
    private void emit(Input event) {
        var receiver = send;
        if (receiver != null && !binding) receiver.accept(event);
    }

    void publish(Scene next) {
        Core.postOnUiThread(() -> {
            if (send == null) return;
            var old = scene;
            scene = next;
            if (root != null) update(old);
        });
    }

    @Override public View onCreateView(LayoutInflater inflater, ViewGroup container, DataSet saved) {
        root = new FrameLayout(requireContext());
        controls = new FrameLayout(requireContext());
        root.addView(controls, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        coordinates = new TextView(requireContext());
        root.addView(coordinates);
        if (scene != null) update(null);
        return root;
    }

    @Override public void onDestroyView() {
        fields.clear();
        coordinates = null;
        root = controls = null;
        super.onDestroyView();
    }

    private int px(int value) { return Math.round(value * scene.scale()); }
    private FrameLayout.LayoutParams bounds(int x, int y, int w, int h) {
        var params = new FrameLayout.LayoutParams(Math.max(1, px(x + w) - px(x)),
                Math.max(1, px(y + h) - px(y)), Gravity.LEFT | Gravity.TOP);
        params.leftMargin = px(x);
        params.topMargin = px(y);
        return params;
    }

    private void style(TextView label, int color, int inset) {
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.max(1, px(10)));
        label.setTextColor(color);
        label.setMinHeight(0);
        label.setMinWidth(0);
        label.setMinimumHeight(0);
        label.setMinimumWidth(0);
        label.setSingleLine();
        label.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        label.setPadding(px(inset), 0, px(inset), 0);
    }

    private ShapeDrawable background(int color) {
        var shape = new ShapeDrawable();
        int hover = color == GOLD ? 0xFFFFD37D : color == TILE || color == BAR ? 0xFF405565 : 0xFF63353C;
        shape.setColor(new ColorStateList(STATES, new int[]{hover, color, hover, color}));
        shape.setStroke(Math.max(1, px(1)), new ColorStateList(STATES, new int[]{WHITE, GOLD, BLUE, 0}));
        return shape;
    }

    private View control(int index, Cell cell) {
        if (!cell.button() && cell.label().isEmpty()) {
            var panel = new View(requireContext());
            panel.setBackground(new ColorDrawable(cell.fill()));
            return panel;
        }
        TextView label;
        boolean active = scene.enabled() && index >= scene.modalStart();
        if (cell.button()) {
            var button = new Button(requireContext());
            button.setBackground(background(cell.fill()));
            button.setEnabled(active);
            long epoch = scene.epoch();
            button.setOnClickListener(v -> emit(new Click(epoch, index, cell)));
            label = button;
        } else {
            label = new TextView(requireContext());
            if (cell.fill() != 0) label.setBackground(new ColorDrawable(cell.fill()));
        }
        style(label, cell.color(), cell.button() ? 6 : 0);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setText(cell.label());
        if (active && Layout.getDesiredWidth(cell.label(), label.getPaint()) > px(cell.width() - (cell.button() ? 12 : 0)))
            label.setTooltipText(cell.label());
        return label;
    }

    private EditText makeField(Editor editor) {
        var field = new EditText(requireContext());
        style(field, editor.color(), 4);
        field.setHintTextColor(MUTED);
        field.setFilters(new InputFilter.LengthFilter(editor.limit()));
        field.setBackground(background(BAR));
        field.setOnFocusChangeListener((view, focused) -> {
            if (focused && view.getTag() instanceof Editor current) emit(new Focus(current.id(), current.revision()));
        });
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) {
                if (!binding && field.getTag() instanceof Editor current)
                    emit(new Edit(current.id(), current.revision(), text.toString()));
            }
        });
        return field;
    }

    private void updateFields(boolean resized) {
        fields.entrySet().removeIf(entry -> {
            if (!resized && scene.editors().stream().anyMatch(e -> e.id() == entry.getKey())) return false;
            root.removeView(entry.getValue());
            return true;
        });
        for (Editor editor : scene.editors()) {
            var field = fields.computeIfAbsent(editor.id(), key -> makeField(editor));
            var last = (Editor) field.getTag();
            boolean reset = last == null || last.revision() != editor.revision();
            if (!editor.equals(last)) {
                var params = bounds(editor.x(), editor.y(), editor.width(), editor.height());
                if (last == null) root.addView(field, params);
                else field.setLayoutParams(params);
                field.setTag(editor);
                field.setTextColor(editor.color());
                field.setHint(editor.hint());
                field.setContentDescription(editor.hint());
                // A round trip to the client must never replace a newer unacknowledged edit.
                if (reset) {
                    field.setText(editor.value());
                    field.setSelection(field.getText().length());
                }
            }
            field.setEnabled(editor.editable() && scene.enabled());
            if (editor.focused() && field.isEnabled()) {
                field.requestFocus();
                if (reset && editor.id() == FieldId.ELEMENT) field.selectAll();
            } else if (field.hasFocus()) field.clearFocus();
        }
    }

    private void update(Scene old) {
        binding = true;
        try {
            boolean resized = old == null || scene.scale() != old.scale();
            boolean replace = resized || old.epoch() != scene.epoch() || old.enabled() != scene.enabled()
                    || old.modalStart() != scene.modalStart();
            if (replace || old.cells() != scene.cells()) {
                int size = scene.cells().size();
                while (controls.getChildCount() > size) controls.removeViewAt(controls.getChildCount() - 1);
                for (int i = 0; i < size; ++i) {
                    var cell = scene.cells().get(i);
                    if (i < controls.getChildCount()) {
                        if (!replace && old.cells().get(i).equals(cell)) continue;
                        controls.removeViewAt(i);
                    }
                    controls.addView(control(i, cell), i, bounds(cell.x(), cell.y(), cell.width(), cell.height()));
                }
            }
            if (replace || !old.editors().equals(scene.editors())) updateFields(resized);
            if (resized || old.width() != scene.width() || old.height() != scene.height()) {
                style(coordinates, WHITE, 0);
                coordinates.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                coordinates.setLayoutParams(bounds(scene.width() - 250, scene.height() - 21, 240, 21));
            }
            if (old == null || !old.coordinates().equals(scene.coordinates())) coordinates.setText(scene.coordinates());
        } finally {
            binding = false;
        }
    }
}
