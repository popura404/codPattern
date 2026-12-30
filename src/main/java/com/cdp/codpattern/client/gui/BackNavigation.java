package com.cdp.codpattern.client.gui;

import com.cdp.codpattern.client.gui.modern.ActionControl;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackUi;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutScale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;

public final class BackNavigation {
    public static final Component LABEL = Component.translatable("screen.codpattern.common.back");
    private static final Component ESC = Component.literal("ESC");
    private static final int HEIGHT = 18;

    private BackNavigation() {}

    private static int contentWidth() {
        return Math.max(56, BackpackUi.textWidth(ESC, 1f) + 8 + 5 + BackpackUi.textWidth(LABEL, 1f));
    }

    /** Position relative to the lower left in each screen's own coordinate space. */
    public static ScreenRectangle bounds(int coordinateWidth, int coordinateHeight) {
        double scale = Math.min(coordinateWidth / 960.0, coordinateHeight / 540.0);
        return new ScreenRectangle((int) Math.round(36 * scale), coordinateHeight - (int) Math.round(35 * scale),
                Math.max(1, (int) Math.round(contentWidth() * scale)), Math.max(1, (int) Math.round(HEIGHT * scale)));
    }

    public static ActionControl button(ScreenRectangle bounds, Runnable action) {
        return button(bounds, bounds, action);
    }

    public static ScreenRectangle loadoutBounds(int width, int height) {
        var cell = bounds(width, height);
        double scale = Math.min(width / 960.0, height / 540.0);
        return new ScreenRectangle((int) Math.round(8 * scale), height - cell.height() - (int) Math.round(4 * scale),
                cell.width(), cell.height());
    }

    public static ActionControl loadoutButton(ScreenRectangle cell, Runnable action) {
        return button(cell, LoadoutScale.buttonBounds(cell.left(), cell.top(), cell.width(), cell.height()), action);
    }

    private static ActionControl button(ScreenRectangle cell, ScreenRectangle bounds, Runnable action) {
        return BackpackUi.button(bounds.left(), bounds.top(), bounds.width(), bounds.height(), LABEL, action,
                (g, b) -> draw(g, cell, bounds, b.isHovered() || (b.isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard())));
    }

    public static void draw(GuiGraphics g, ScreenRectangle bounds, boolean highlighted) {
        draw(g, bounds, bounds, highlighted);
    }

    private static void draw(GuiGraphics g, ScreenRectangle cell, ScreenRectangle bounds, boolean highlighted) {
        int keyWidth = BackpackUi.textWidth(ESC, 1f) + 8;
        int width = contentWidth();
        float scaleX = cell.width() / (float) width;
        float scaleY = cell.height() / (float) HEIGHT;
        int dx = Math.round((bounds.left() - cell.left()) / scaleX);
        int dy = Math.round((bounds.top() - cell.top()) / scaleY);
        int labelX = keyWidth + 5 - dx;
        int color = highlighted ? BackpackUi.INK : 0xFFC1C9C7;
        g.pose().pushPose();
        g.pose().translate(cell.left(), cell.top(), 0);
        g.pose().scale(scaleX, scaleY, 1);
        KeycapRenderer.draw(g, Minecraft.getInstance().font, ESC, dx, dy, keyWidth - dx, HEIGHT - 2 * dy,
                BackpackUi.BODY_SCALE, color, highlighted ? BackpackUi.ACCENT : 0xFF788B89);
        BackpackUi.text(g, LABEL, labelX, (HEIGHT - BackpackUi.lineHeight(1f)) / 2,
                width - dx - labelX, 1f, color);
        g.pose().popPose();
    }
}
