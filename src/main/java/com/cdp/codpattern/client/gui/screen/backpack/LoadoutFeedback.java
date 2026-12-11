package com.cdp.codpattern.client.gui.screen.backpack;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;

import java.util.WeakHashMap;

/** Paint-only feedback shared with TaCZ widgets, whose instances are owned by the native screen. */
public final class LoadoutFeedback {
    private static final WeakHashMap<AbstractWidget, LoadoutFeedback> STATES = new WeakHashMap<>();
    private static final int HOVER_IN_MS = 145;
    private static final int HOVER_OUT_MS = 100;
    private static final int SWEEP_MS = 225;
    private static final int PRESS_MS = 120;
    private float highlight;
    private float pointer;
    private long updatedAt;
    private long pressedUntil;
    private long sweepStart;
    private boolean lit;

    private LoadoutFeedback() {}

    public static LoadoutFeedback update(AbstractWidget widget, boolean highlighted, boolean pointerOver) {
        LoadoutFeedback state = STATES.computeIfAbsent(widget, key -> new LoadoutFeedback());
        long now = Util.getMillis();
        boolean first = state.updatedAt == 0;
        float elapsed = first ? 0f : now - state.updatedAt;
        state.updatedAt = now;
        boolean lit = widget.active && highlighted;
        // A scrolled or rebuilt list can mount an already selected row. Don't replay its arrival.
        if (lit && !state.lit && !first) state.sweepStart = now;
        state.lit = lit;
        if (first || !widget.active) state.highlight = lit ? 1f : 0f;
        else state.highlight = approach(state.highlight, lit, elapsed);
        // The preview can remain selected after the pointer has left the button.
        boolean hovered = pointerOver && !Minecraft.getInstance().getLastInputType().isKeyboard();
        state.pointer = widget.active ? approach(state.pointer, hovered, elapsed) : 0f;
        return state;
    }

    private static float approach(float value, boolean on, float elapsed) {
        return Mth.approach(value, on ? 1f : 0f, elapsed / (on ? HOVER_IN_MS : HOVER_OUT_MS));
    }

    public float highlight() {
        return highlight * (2f - highlight);
    }

    public float pointer() {
        return pointer * (2f - pointer);
    }

    /** A single pass on entering a row. Stop immediately if another row takes over. */
    float sweep() {
        if (!lit || sweepStart == 0) return 1f;
        float t = Math.min(1f, (updatedAt - sweepStart) / (float) SWEEP_MS);
        return t * (1.55f - .55f * t);
    }

    static void pressed(AbstractWidget widget) {
        STATES.computeIfAbsent(widget, key -> new LoadoutFeedback()).pressedUntil = Util.getMillis() + PRESS_MS;
    }

    static void drawPress(GuiGraphics g, AbstractWidget widget) {
        LoadoutFeedback state = STATES.get(widget);
        if (state == null || state.pressedUntil == 0 || !widget.active) return;
        long remaining = state.pressedUntil - Util.getMillis();
        if (remaining <= 0) {
            state.pressedUntil = 0;
            return;
        }
        int x = widget.getX(), y = widget.getY();
        float strength = remaining / (float) PRESS_MS;
        int right = x + widget.getWidth(), bottom = y + widget.getHeight();
        int alpha = Math.round(85f * strength * strength);
        g.fill(x, y, right, bottom, alpha << 24 | 0x081918);
        g.fill(x, bottom - 1, right, bottom, Math.round(200f * strength) << 24 | 0xDAFFEB);
    }

    public static boolean hot(AbstractWidget widget) {
        return widget.active && (Minecraft.getInstance().getLastInputType().isKeyboard()
                ? widget.isFocused() : widget.isHovered());
    }

    public static boolean keyboardFocus(AbstractWidget widget) {
        return widget.active && widget.isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
    }

    public static void focusRing(GuiGraphics g, int x, int y, int w, int h) {
        focusRing(g, x, y, w, h, 0xFFCEF2E9);
    }

    static void focusRing(GuiGraphics g, int x, int y, int w, int h, int ink) {
        if (w < 5 || h < 5) return;
        int arm = Math.min(Math.min(w / 3, h / 3), 13);
        int left = x + 1, top = y + 1, right = x + w - 1, bottom = y + h - 1;
        g.fill(left, top, left + arm, top + 1, ink);
        g.fill(left, top, left + 1, top + arm, ink);
        g.fill(right - arm, bottom - 1, right, bottom, ink);
        g.fill(right - 1, bottom - arm, right, bottom, ink);
    }

    public static int mix(float amount, int idle, int hot) {
        return FastColor.ARGB32.lerp(amount, idle, hot);
    }
}
