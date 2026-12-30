package com.cdp.codpattern.client.gui.screen;

import icyllis.modernui.R;
import icyllis.modernui.fragment.Fragment;
import icyllis.modernui.graphics.BlendMode;
import icyllis.modernui.graphics.Image;
import icyllis.modernui.graphics.drawable.ColorDrawable;
import icyllis.modernui.graphics.drawable.GradientDrawable;
import icyllis.modernui.graphics.drawable.ShapeDrawable;
import icyllis.modernui.resources.TypedValue;
import icyllis.modernui.text.Editable;
import icyllis.modernui.text.InputFilter;
import icyllis.modernui.text.TextUtils;
import icyllis.modernui.text.TextWatcher;
import icyllis.modernui.util.ColorStateList;
import icyllis.modernui.util.DataSet;
import icyllis.modernui.view.*;
import icyllis.modernui.widget.*;

import java.util.function.Consumer;

import static icyllis.modernui.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static icyllis.modernui.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Native controls, focus, scrolling and text selection stay on the Modern UI thread. */
public final class ActionDialogFragment extends Fragment {
    enum Kind { VOTE, NOTICE, RENAME, DELETE }

    private static final int INK = 0xFFF3F6F6;
    private static final int SECONDARY = 0xFFCEDADB;
    private static final int[][] STATES = {
            {-R.attr.state_enabled}, {R.attr.state_pressed}, {R.attr.state_focused}, {R.attr.state_hovered}, {}
    };

    private final Kind kind;
    private final CharSequence title, message;
    private final String detail, confirmLabel, cancelLabel, hint;
    private final Consumer<String> confirm;
    private final Runnable cancel;
    private String draft;

    ActionDialogFragment(Kind kind, CharSequence title, CharSequence message, String detail,
                         String confirmLabel, String cancelLabel, String hint, String initialName,
                         Consumer<String> confirm, Runnable cancel) {
        this.kind = kind;
        this.title = title;
        this.message = message;
        this.detail = detail;
        this.confirmLabel = confirmLabel;
        this.cancelLabel = cancelLabel;
        this.hint = hint;
        this.draft = initialName;
        this.confirm = confirm;
        this.cancel = cancel;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, DataSet saved) {
        var scroll = new ScrollView(requireContext());
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setFocusable(false);
        scroll.setScrollBarSize(4);
        var root = new FrameLayout(requireContext()) {
            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && kind != Kind.RENAME) {
                    switch (event.getKeyCode()) {
                        case KeyEvent.KEY_PAGE_DOWN -> { return scroll.pageScroll(FOCUS_DOWN); }
                        case KeyEvent.KEY_PAGE_UP -> { return scroll.pageScroll(FOCUS_UP); }
                        case KeyEvent.KEY_END -> { return scroll.fullScroll(FOCUS_DOWN); }
                        case KeyEvent.KEY_HOME -> { return scroll.fullScroll(FOCUS_UP); }
                    }
                }
                return super.dispatchKeyEvent(event);
            }

            @Override public boolean onGenericMotionEvent(MotionEvent event) {
                if (event.getAction() == MotionEvent.ACTION_SCROLL) return scroll.onGenericMotionEvent(event);
                return super.onGenericMotionEvent(event);
            }
        };
        boolean loadout = kind == Kind.RENAME || kind == Kind.DELETE;
        root.setBackground(new ColorDrawable(loadout ? 0xFF10151D : 0x9C060B0E));
        if (loadout) {
            backdrop(root, "studio_wash", ImageView.ScaleType.FIT_XY, 0xFFF0BFC7);
            backdrop(root, "contours", ImageView.ScaleType.FIT_END, 0x80E6D1FF);
        }

        // Match the lobby's physical pixel grid. Constrain the scrollable body before the fixed actions.
        int width = kind == Kind.RENAME ? 448 : loadout ? 644 : 664;
        var panel = new LinearLayout(requireContext()) {
            @Override protected void onMeasure(int w, int h) {
                super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(MeasureSpec.getSize(w), width), MeasureSpec.EXACTLY), h);
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(loadout
                ? new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xF813171E, 0xF3202833})
                : new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFC192328, 0xFC0D1317}));
        int pad = loadout ? 24 : 32;
        panel.setPadding(pad, pad, pad, pad);
        var bounds = new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER);
        bounds.setMargins(12, 10, 12, 10);
        root.addView(panel, bounds);

        var header = row();
        var heading = label(title, loadout ? 20 : 26, INK);
        if (loadout) heading.setGravity(Gravity.CENTER);
        header.addView(heading, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        if (!detail.isEmpty()) {
            var threshold = label(detail, 16, 0xFFEAC489);
            threshold.setGravity(Gravity.END);
            var right = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
            right.leftMargin = 12;
            header.addView(threshold, right);
        }
        panel.addView(header, MATCH_PARENT, WRAP_CONTENT);
        if (!loadout) {
            var rule = new View(requireContext());
            rule.setBackground(new ColorDrawable(0x503F606A));
            var line = new LinearLayout.LayoutParams(MATCH_PARENT, 2);
            line.topMargin = 14;
            panel.addView(rule, line);
        }
        var body = label(message, 16, SECONDARY);
        body.setLineSpacing(4, 1);
        if (loadout) body.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(body, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        var content = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1);
        content.topMargin = loadout ? 8 : 12;
        panel.addView(scroll, content);

        var actions = row();
        var accept = button(confirmLabel, true, this::submit);
        if (kind == Kind.RENAME) {
            var entry = nameField(accept);
            var input = new LinearLayout.LayoutParams(MATCH_PARENT, 40);
            input.topMargin = 10;
            panel.addView(entry, input);
            entry.post(entry::requestFocus);
        }
        if (kind == Kind.NOTICE) {
            actions.setGravity(Gravity.END);
            actions.addView(accept, new LinearLayout.LayoutParams(216, MATCH_PARENT));
        } else {
            actions.addView(accept, new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
            var second = new LinearLayout.LayoutParams(0, MATCH_PARENT, 1);
            second.leftMargin = loadout ? 8 : 12;
            actions.addView(button(cancelLabel, false, cancel), second);
        }
        var controls = new LinearLayout.LayoutParams(MATCH_PARENT, loadout ? 40 : 48);
        controls.topMargin = loadout ? 18 : 32;
        panel.addView(actions, controls);
        return root;
    }

    private void submit() {
        String value = draft.trim();
        if (kind != Kind.RENAME || !value.isEmpty()) confirm.accept(value);
    }

    private void backdrop(FrameLayout root, String texture, ImageView.ScaleType fit, int tint) {
        var image = new ImageView(requireContext());
        image.setImage(Image.create("codpattern", "gui/backpack/" + texture + ".png"));
        image.setScaleType(fit);
        image.setImageTintBlendMode(BlendMode.MODULATE);
        image.setImageTintList(ColorStateList.valueOf(tint));
        root.addView(image, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
    }

    private LinearLayout row() {
        var row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private TextView label(CharSequence text, int size, int color) {
        var label = new TextView(requireContext());
        style(label, size);
        label.setTextColor(color);
        label.setText(text);
        return label;
    }

    private static void style(TextView view, int size) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        view.setMinHeight(0);
        view.setMinWidth(0);
        view.setMinimumHeight(0);
        view.setMinimumWidth(0);
        view.setPadding(0, 0, 0, 0);
    }

    private Button button(String label, boolean primary, Runnable click) {
        boolean reject = kind == Kind.VOTE && !primary;
        boolean delete = kind == Kind.DELETE && primary;
        boolean bright = primary && !delete;
        int face = delete ? 0xFF49292F : reject ? 0xFF2C2A2D : !primary ? 0xFF273441
                : kind == Kind.NOTICE ? 0xFF97CAFF : 0xFF98DDB7;
        int accent = reject || delete ? 0xFFE88279 : bright ? 0xFFFFFFFF : 0xFF97CAFF;
        int ink = bright ? 0xFF0C1A1C : delete ? 0xFFFFADA6 : INK;
        var button = new Button(requireContext());
        style(button, 16);
        var background = new ShapeDrawable();
        background.setColor(new ColorStateList(STATES, new int[]{0xFF1C2629, face, accent, accent, face}));
        background.setStroke(2, new ColorStateList(STATES, new int[]{0, INK, INK, accent, face}));
        button.setBackground(background);
        button.setTextColor(new ColorStateList(STATES, new int[]{0xFF899495, ink, 0xFF0C1A1C, 0xFF0C1A1C, ink}));
        button.setSingleLine();
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setGravity(Gravity.CENTER);
        button.setText(label);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    private EditText nameField(Button accept) {
        var field = new EditText(requireContext());
        style(field, 16);
        field.setSingleLine();
        field.setHint(hint);
        field.setContentDescription(hint);
        field.setHintTextColor(SECONDARY);
        field.setTextColor(INK);
        field.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        field.setPadding(12, 0, 12, 0);
        var background = new ShapeDrawable();
        background.setColor(0xFF0F141B);
        background.setStroke(2, new ColorStateList(new int[][]{{R.attr.state_focused}, {}},
                new int[]{0xFF78E2BA, 0xFF53677D}));
        field.setBackground(background);
        field.setFilters((source, start, end, dest, dstart, dend) -> {
            String raw = source.subSequence(start, end).toString();
            String cleaned = raw.replaceAll("[\\x00-\\x1F\\x7F§]", "");
            return cleaned.equals(raw) ? null : cleaned;
        }, new InputFilter.LengthFilter(32));
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                draft = s.toString();
                accept.setEnabled(!draft.trim().isEmpty());
            }
        });
        field.setText(draft);
        field.setSelection(field.getText().length());
        accept.setEnabled(!draft.trim().isEmpty());
        field.setOnKeyListener((view, key, event) -> {
            if (key != KeyEvent.KEY_ENTER && key != KeyEvent.KEY_KP_ENTER) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) submit();
            return true;
        });
        return field;
    }
}
