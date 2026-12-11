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
    private static final int HOVER_IN_MS = 130;
    private static final int HOVER_OUT_MS = 95;
    private static final int PRESS_MS = 120;
    private float hover;
    private long updatedAt;
    private long pressedUntil;

    private LoadoutFeedback() {}

    public static float highlight(AbstractWidget widget, boolean hot) {
        LoadoutFeedback state = STATES.computeIfAbsent(widget, key -> new LoadoutFeedback());
        long now = Util.getMillis();
        float elapsed = state.updatedAt == 0 ? 0f : now - state.updatedAt;
        state.updatedAt = now;
        state.hover = widget.active ? Mth.approach(state.hover, hot ? 1f : 0f,
                elapsed / (hot ? HOVER_IN_MS : HOVER_OUT_MS)) : 0f;
        return state.hover * (2f - state.hover);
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
        int alpha = Math.round(110f * remaining / PRESS_MS);
        g.fill(x, y, x + widget.getWidth(), y + 1, alpha << 24 | 0x081918);
    }

    public static boolean keyboardFocus(AbstractWidget widget) {
        return widget.active && widget.isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
    }

    public static void focusRing(GuiGraphics g, int x, int y, int w, int h, boolean lightFace) {
        if (w >= 5 && h >= 5) {
            g.renderOutline(x + 1, y + 1, w - 2, h - 2, lightFace ? 0xFF284946 : 0xFFCEF2E9);
        }
    }

    public static int mix(float amount, int idle, int hot) {
        return FastColor.ARGB32.lerp(amount, idle, hot);
    }
}
