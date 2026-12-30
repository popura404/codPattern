package com.cdp.codpattern.client.gui.modern;

import icyllis.modernui.R;
import icyllis.modernui.core.Core;
import icyllis.modernui.graphics.drawable.ShapeDrawable;
import icyllis.modernui.mc.UIManager;
import icyllis.modernui.resources.TypedValue;
import icyllis.modernui.text.TextUtils;
import icyllis.modernui.util.ColorStateList;
import icyllis.modernui.view.Gravity;
import icyllis.modernui.view.WindowManager;
import icyllis.modernui.widget.Button;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.CommonInputs;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.network.chat.Component;

/** Keep the pause menu's native tab order and narration while hosting CDP buttons in the MUI overlay. */
public final class PauseMenuEntry implements GuiEventListener, Renderable, NarratableEntry {
    private final ScreenRectangle bounds;
    private final Component label;
    private boolean hovered, focused;
    private Button button; // MUI thread only

    public PauseMenuEntry(PauseScreen parent, int offset, String key, Runnable action) {
        bounds = new ScreenRectangle(parent.width / 2 - 102, parent.height - offset, 204, 16);
        label = Component.translatable(key);
        String text = label.getString();
        var mc = Minecraft.getInstance();
        float scale = (float) mc.getWindow().getGuiScale();
        Core.postOnUiThread(() -> {
            var decor = UIManager.getInstance().getDecorView();
            var params = new WindowManager.LayoutParams();
            params.type = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL;
            params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            params.gravity = Gravity.LEFT | Gravity.TOP;
            params.x = Math.round(bounds.left() * scale);
            params.y = Math.round(bounds.top() * scale);
            params.width = Math.round(bounds.width() * scale);
            params.height = Math.round(bounds.height() * scale);
            button = new Button(decor.getContext());
            button.setText(text);
            button.setSingleLine();
            button.setEllipsize(TextUtils.TruncateAt.END);
            button.setTextSize(TypedValue.COMPLEX_UNIT_PX, 9 * scale);
            button.setTextColor(0xFFF0F5F4);
            button.setGravity(Gravity.CENTER);
            button.setPadding(4, 0, 4, 0);
            var background = new ShapeDrawable();
            int[][] states = {{R.attr.state_selected}, {R.attr.state_hovered}, {}};
            background.setColor(new ColorStateList(states, new int[]{0xFF285045, 0xFF28414A, 0xF51A242C}));
            background.setStroke(1, new ColorStateList(states, new int[]{0xFF92DEB8, 0xFF8ECADB, 0xFF64747D}));
            button.setBackground(background);
            button.setOnClickListener(v -> mc.execute(() -> {
                if (mc.screen == parent && parent.children().contains(this)) action.run();
            }));
            decor.addView(button, params);
        });
    }

    public Component label() { return label; }

    public void detach() {
        Core.postOnUiThread(() -> {
            if (button != null) UIManager.getInstance().getDecorView().removeView(button);
            button = null;
        });
    }

    @Override public ScreenRectangle getRectangle() { return bounds; }
    @Override public boolean isMouseOver(double x, double y) {
        return x >= bounds.left() && y >= bounds.top() && x < bounds.right() && y < bounds.bottom();
    }
    @Override public ComponentPath nextFocusPath(FocusNavigationEvent event) {
        return focused ? null : ComponentPath.leaf(this);
    }
    @Override public boolean isFocused() { return focused; }
    @Override public void setFocused(boolean value) {
        focused = value;
        Core.postOnUiThread(() -> { if (button != null) button.setSelected(value); });
    }
    @Override public void render(GuiGraphics graphics, int x, int y, float partialTick) {
        boolean inside = isMouseOver(x, y);
        if (hovered == inside) return;
        hovered = inside;
        Core.postOnUiThread(() -> { if (button != null) button.setHovered(inside); });
    }
    private boolean click() {
        Core.postOnUiThread(() -> { if (button != null) button.performClick(); });
        return true;
    }
    @Override public boolean mouseClicked(double x, double y, int key) {
        return key == 0 && isMouseOver(x, y) && click();
    }
    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        return focused && CommonInputs.selected(key) && click();
    }
    @Override public NarrationPriority narrationPriority() {
        return focused ? NarrationPriority.FOCUSED : hovered ? NarrationPriority.HOVERED : NarrationPriority.NONE;
    }
    @Override public void updateNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, Component.translatable("gui.narrate.button", label));
    }
}
