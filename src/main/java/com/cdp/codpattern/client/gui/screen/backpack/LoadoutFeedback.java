package com.cdp.codpattern.client.gui.screen.backpack;

import com.cdp.codpattern.client.gui.modern.UiCanvas;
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
    private float interaction;
    private long updatedAt;
    private long pressedUntil;
    private long sweepStart;
    private boolean engaged;

    private LoadoutFeedback() {}

    public static LoadoutFeedback update(AbstractWidget widget, boolean highlighted, boolean hot) {
        LoadoutFeedback state = STATES.computeIfAbsent(widget, key -> new LoadoutFeedback());
        long now = Util.getMillis();
        boolean first = state.updatedAt == 0;
        float elapsed = first ? 0f : now - state.updatedAt;
        state.updatedAt = now;
        boolean lit = widget.active && highlighted;
        // A scrolled or rebuilt list can mount an already selected row. Don't replay its arrival.
        boolean engaged = widget.active && hot;
        if (engaged && !state.engaged && !first) state.sweepStart = now;
        state.engaged = engaged;
        if (first || !widget.active) state.highlight = lit ? 1f : 0f;
        else state.highlight = approach(state.highlight, lit, elapsed);
        // The preview can remain selected after the pointer or keyboard focus leaves.
        state.interaction = widget.active ? approach(state.interaction, engaged, elapsed) : 0f;
        return state;
    }

    private static float approach(float value, boolean on, float elapsed) {
        return Mth.approach(value, on ? 1f : 0f, elapsed / (on ? HOVER_IN_MS : HOVER_OUT_MS));
    }

    public float highlight() {
        return highlight * (2f - highlight);
    }

    public float interaction() {
        return interaction * (2f - interaction);
    }

    /** A single pass on entering a row. Stop immediately if another row takes over. */
    float sweep() {
        if (!engaged || sweepStart == 0) return 1f;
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
        LoadoutPlate.press(g, widget.getX(), widget.getY(), widget.getWidth(), widget.getHeight(),
                remaining / (float) PRESS_MS);
    }

    public static boolean hot(AbstractWidget widget) {
        return hot(widget, widget.isHovered());
    }

    /** Slots painted in a native coordinate system supply their own hit test. */
    public static boolean hot(AbstractWidget widget, boolean pointerOver) {
        return widget.active && (Minecraft.getInstance().getLastInputType().isKeyboard()
                ? widget.isFocused() : pointerOver);
    }

    public static boolean keyboardFocus(AbstractWidget widget) {
        return widget.active && widget.isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
    }

    public static void focusRing(GuiGraphics g, int x, int y, int w, int h) {
        if (w < 5 || h < 5) return;
        int ink = 0xFFCEF2E9;
        int arm = Math.min(Math.min(w / 3, h / 3), 13);
        int left = x + 1, top = y + 1, right = x + w - 1, bottom = y + h - 1;
        UiCanvas.of(g).fill(left, top, left + arm, top + 1, ink);
        UiCanvas.of(g).fill(left, top, left + 1, top + arm, ink);
        UiCanvas.of(g).fill(right - arm, bottom - 1, right, bottom, ink);
        UiCanvas.of(g).fill(right - 1, bottom - arm, right, bottom, ink);
    }

    public static int mix(float amount, int idle, int hot) {
        return FastColor.ARGB32.lerp(amount, idle, hot);
    }
}
