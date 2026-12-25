package com.cdp.codpattern.client.gui.map.admin;

import com.cdp.codpattern.client.gui.CodTheme;
import icyllis.modernui.R;
import icyllis.modernui.core.Context;
import icyllis.modernui.graphics.drawable.ShapeDrawable;
import icyllis.modernui.resources.TypedValue;
import icyllis.modernui.text.Editable;
import icyllis.modernui.text.InputFilter;
import icyllis.modernui.text.TextUtils;
import icyllis.modernui.text.TextWatcher;
import icyllis.modernui.util.ColorStateList;
import icyllis.modernui.view.Gravity;
import icyllis.modernui.view.View;
import icyllis.modernui.widget.Button;
import icyllis.modernui.widget.EditText;
import icyllis.modernui.widget.LinearLayout;
import icyllis.modernui.widget.TextView;

import java.util.function.Consumer;

import static icyllis.modernui.view.ViewGroup.LayoutParams.*;

/** Framebuffer-pixel layout independent of Minecraft's GUI-scale rounding. */
final class MapAdminWidgets {
    static final int PANEL = 0xFF171A1D, FIELD = 0xFF0F1114, EDGE = 0xFF34383D;
    static final int LIGHT = CodTheme.TEXT_PRIMARY, MUTED = 0xFFB8BDC2, GOLD = 0xFFFFC559;
    static final int NORMAL = 0xFF2C3136, PRIMARY = 0xFF634319, DANGER = 0xFF532528;
    private static final int[][] STATES = {{-R.attr.state_enabled}, {R.attr.state_pressed},
            {R.attr.state_focused}, {R.attr.state_hovered}, {}};

    final Context context;
    final float scale;
    MapAdminWidgets(Context context, MapAdminView state) {
        this.context = context;
        this.scale = Math.max(.1f, Math.min(state.width() / 860f, state.height() / 515f));
    }

    int px(int n) { return n <= 0 ? n : Math.max(1, Math.round(n * scale)); }

    ShapeDrawable shape(int color) {
        var shape = new ShapeDrawable();
        shape.setColor(color);
        shape.setCornerRadius(px(4));
        return shape;
    }

    private ShapeDrawable interactive(int color) {
        var background = shape(color);
        int hover = color == DANGER ? 0xFF77343C : color == PRIMARY ? 0xFF865B21 : 0xFF384049;
        background.setColor(new ColorStateList(STATES, new int[]{0xFF202327, FIELD, color, hover, color}));
        background.setStroke(px(1), new ColorStateList(STATES,
                new int[]{0, GOLD, GOLD, color == DANGER ? CodTheme.TEXT_DANGER : 0xFF9E885A, EDGE}));
        return background;
    }

    LinearLayout line(boolean vertical, int color, int pad) {
        var line = new LinearLayout(context);
        line.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        line.setBaselineAligned(false);
        if (!vertical) line.setGravity(Gravity.CENTER_VERTICAL);
        if (color != 0) line.setBackground(shape(color));
        line.setPadding(px(pad), px(pad), px(pad), px(pad));
        return line;
    }

    <T extends View> T add(LinearLayout parent, T child, int width, int height, int gap, float weight) {
        var lp = new LinearLayout.LayoutParams(px(width), px(height), weight);
        if (parent.getOrientation() == LinearLayout.VERTICAL) lp.topMargin = px(gap);
        else lp.leftMargin = px(gap);
        parent.addView(child, lp);
        return child;
    }

    <T extends View> T block(LinearLayout parent, T child, int gap) {
        return add(parent, child, MATCH_PARENT, WRAP_CONTENT, gap, 0);
    }

    TextView text(String value, int size, int color) {
        var label = new TextView(context);
        style(label, size, color);
        label.setText(value);
        return label;
    }

    private void style(TextView label, int size, int color) {
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        label.setTextColor(color);
        label.setMinHeight(0);
        label.setMinWidth(0);
        label.setMinimumHeight(0);
        label.setMinimumWidth(0);
        label.setPadding(0, 0, 0, 0);
    }

    static void caption(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    Button button(String title, int color, Runnable click) {
        var button = new Button(context);
        style(button, 13, LIGHT);
        button.setSingleLine();
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setGravity(Gravity.CENTER);
        button.setBackground(interactive(color));
        button.setTextColor(new ColorStateList(new int[][]{{-R.attr.state_enabled}, {}},
                new int[]{0xFF858C95, color == DANGER ? 0xFFFFADAD : color == PRIMARY ? 0xFFFFDC88 : LIGHT}));
        button.setPadding(px(7), 0, px(7), 0);
        caption(button, title);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    EditText field(String hint, int max, Consumer<String> change) {
        var field = new EditText(context);
        style(field, 14, LIGHT);
        field.setSingleLine();
        field.setHint(hint);
        field.setContentDescription(hint);
        field.setHintTextColor(MUTED);
        field.setFilters(new InputFilter.LengthFilter(max));
        field.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        field.setBackground(interactive(FIELD));
        field.setPadding(px(9), 0, px(9), 0);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) { change.accept(text.toString()); }
        });
        return field;
    }
}
