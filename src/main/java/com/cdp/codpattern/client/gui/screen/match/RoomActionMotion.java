package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;

/** Shared timing and fill for inline room actions and the controls below the roster. */
public final class RoomActionMotion {
    private static final int FILL_MS = 180;
    private static final int APPEAR_MS = 150;
    private static final int PRESS_MS = 90;
    private long lastUpdate = -1;
    private long pressedAt = -PRESS_MS;
    private float reveal, highlight;
    private boolean showing, hot;

    public void press(long now) {
        pressedAt = now;
    }

    public void update(long now, boolean visible, boolean highlighted) {
        long elapsed = lastUpdate < 0 ? 0 : Math.max(0, now - lastUpdate);
        lastUpdate = now;
        reveal = Mth.approach(reveal, showing ? 1 : 0, elapsed / (float) APPEAR_MS);
        highlight = Mth.approach(highlight, hot ? 1 : 0, elapsed / (float) FILL_MS);
        showing = visible;
        hot = visible && highlighted;
        if (!visible) highlight = 0;
    }

    /** The first painted frame already has a visible target for a fast click. */
    public float appearance() {
        return showing ? Math.max(.25f, ease(reveal)) : 0;
    }

    public float fill() {
        return ease(highlight);
    }

    float pressDepth(long now) {
        return 1 - Mth.clamp((now - pressedAt) / (float) PRESS_MS, 0, 1);
    }

    private static float ease(float t) {
        float remaining = 1 - t;
        return 1 - remaining * remaining * remaining;
    }

    public static int progressWidth(int width, float remaining) {
        return Math.round(width * Mth.clamp(remaining, 0, 1));
    }

    public static boolean usesDarkInk(int accent) {
        // Add-on modes can supply dark team and room accents.
        return 299 * FastColor.ARGB32.red(accent) + 587 * FastColor.ARGB32.green(accent)
                + 114 * FastColor.ARGB32.blue(accent) >= 128000;
    }

    private static int fade(int color, float alpha) {
        return Math.round((color >>> 24) * alpha) << 24 | (color & 0xFFFFFF);
    }

    /**
     * Keep the label legible on both sides of a moving light/dark boundary. Scissoring
     * is only needed while the fill is crossing the label, never on idle buttons.
     */
    public void draw(GuiGraphics graphics, Font font, Component label, int x, int y, int w, int h,
                     int padding, int surface, int ink, int wash, int washInk, float amount, float alpha) {
        var ui = UiCanvas.of(graphics);
        if (w <= 0 || h <= 0 || alpha < .02f) return;
        int extent = progressWidth(w, amount);
        int right = x + w;
        int bottom = y + h;
        int textWidth = Math.max(1, w - padding);
        float press = pressDepth(lastUpdate);
        int labelY = y + Math.round(press * GuiTextHelper.referenceScaled(1));
        if (extent < w) ui.fill(x, y, right, bottom, fade(surface, alpha));
        if (extent > 0) ui.fill(x, y, x + extent, bottom, fade(wash, alpha));
        if (press > 0) ui.fill(x, y, right, bottom, fade(0x33000000, press * alpha));
        if (extent == 0 || extent == w || ink == washInk) {
            GuiTextHelper.drawReferenceButtonLabel(graphics, font, label, x, labelY, w, h, textWidth,
                    fade(extent == w ? washInk : ink, alpha));
            return;
        }
        ui.enableScissor(x, y, x + extent, bottom);
        GuiTextHelper.drawReferenceButtonLabel(graphics, font, label, x, labelY, w, h, textWidth, fade(washInk, alpha));
        ui.disableScissor();
        ui.enableScissor(x + extent, y, right, bottom);
        GuiTextHelper.drawReferenceButtonLabel(graphics, font, label, x, labelY, w, h, textWidth, fade(ink, alpha));
        ui.disableScissor();
    }
}
