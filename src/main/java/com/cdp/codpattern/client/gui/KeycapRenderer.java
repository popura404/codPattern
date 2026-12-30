package com.cdp.codpattern.client.gui;

import net.minecraft.client.gui.Font;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Draws a key label in the caller's coordinate space. The screen owns the hitbox and input. */
public final class KeycapRenderer {
    private KeycapRenderer() {}

    public static void draw(GuiGraphics graphics, Font font, Component key, int x, int y, int width, int height,
                            float glyphScale, int ink, int border) {
        draw(graphics, font, key, x, y, width, height, glyphScale, ink, border, 0xE0202B2D);
    }

    public static void draw(GuiGraphics graphics, Font font, Component key, int x, int y, int width, int height,
                            float glyphScale, int ink, int border, int fill) {
        UiCanvas.of(graphics).fill(x, y, x + width, y + height, fill);
        UiCanvas.of(graphics).renderOutline(x, y, width, height, border);
        int labelWidth = Mth.ceil(font.width(key) * glyphScale);
        if (labelWidth <= 0) return;
        int lineHeight = Math.max(1, Math.round(font.lineHeight * glyphScale));
        var label = GuiTextHelper.ellipsizeFormatted(font, key, Math.max(1, (int) (labelWidth / glyphScale)));
        GuiTextHelper.drawScaledString(graphics, font, label, x + (width - labelWidth) / 2,
                y + (height - lineHeight) / 2, glyphScale, ink, false);
    }
}
