package com.cdp.codpattern.client.gui.modern;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** A focusable button whose background and scrolling label are recorded on the same UI layer. */
public final class CanvasButton extends Button {
    private CanvasButton(Component label, OnPress press, int x, int y, int width, int height) {
        super(x, y, width, height, label, press, DEFAULT_NARRATION);
    }

    public static CanvasButton create(Component label, OnPress press, int x, int y, int width, int height) {
        return new CanvasButton(label, press, x, y, width, height);
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (width <= 0 || height <= 0 || alpha <= 0f) return;
        UiCanvas ui = UiCanvas.of(graphics);
        int v = !active ? 46 : isHoveredOrFocused() ? 86 : 66;
        // Preserve the 20 x 4 corners of the 200 x 20 widget, including resource pack replacements.
        int edgeX = Math.min(20, width / 2);
        int edgeY = Math.min(4, height / 2);
        for (int dy = 0; dy < height;) {
            int h = sliceSize(dy, height, edgeY, 20);
            int sourceY = v + sliceOffset(dy, height, h, 20);
            for (int dx = 0; dx < width;) {
                int w = sliceSize(dx, width, edgeX, 200);
                int sourceX = sliceOffset(dx, width, w, 200);
                ui.blit(WIDGETS_LOCATION, getX() + dx, getY() + dy, w, h,
                        (float) sourceX, (float) sourceY, w, h, 256, 256, alpha);
                dx += w;
            }
            dy += h;
        }
        renderString(graphics, Minecraft.getInstance().font, (getFGColor() & 0xFFFFFF) | Mth.ceil(alpha * 255f) << 24);
    }

    private static int sliceSize(int pos, int length, int edge, int sourceLength) {
        if (length == sourceLength) return length;
        if (edge > 0 && (pos == 0 || pos == length - edge)) return edge;
        return Math.min(sourceLength - 2 * edge, length - edge - pos);
    }

    private static int sliceOffset(int pos, int length, int size, int sourceLength) {
        if (pos == 0) return 0;
        return pos + size == length ? sourceLength - size : (sourceLength - size) / 2;
    }

    @Override
    public void renderString(GuiGraphics graphics, Font font, int color) {
        if (width <= 4) return;
        UiCanvas ui = UiCanvas.of(graphics);
        int left = getX() + 2, right = getX() + width - 2;
        int y = getY() + (height - font.lineHeight) / 2 + 1;
        int overflow = font.width(getMessage()) - (right - left);
        if (overflow <= 0) {
            ui.drawCenteredString(font, getMessage(), (left + right) / 2, y, color);
            return;
        }
        double phase = Util.getMillis() * (2 * Math.PI / 1000) / Math.max(3, overflow * .5);
        int scroll = (int) (overflow * (.5 + .5 * Math.sin(Math.PI * .5 * Math.cos(phase))));
        ui.clipLocal(left, getY(), right, getY() + height);
        try {
            ui.drawString(font, getMessage(), left - scroll, y, color, true);
        } finally {
            ui.disableScissor();
        }
    }
}
