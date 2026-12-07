package com.cdp.codpattern.client.gui.screen.backpack;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.util.Mth;

/** One centered foreground transform for loadouts, the weapon picker and attachment controls. */
public final class LoadoutScale {
    public static final float FACTOR = 0.92f;

    private LoadoutScale() {}

    /** Tighten the button around the center of its layout cell without scaling the cell's contents. */
    public static ScreenRectangle buttonBounds(int x, int y, int width, int height) {
        int dx = Math.min(4, Math.round(width * .04f));
        int dy = Math.min(2, Math.round(height * .04f));
        return new ScreenRectangle(x + dx, y + dy, width - 2 * dx, height - 2 * dy);
    }

    public static ScreenRectangle cardBounds(int x, int y, int width, int height) {
        var button = buttonBounds(x, y, width, height);
        return new ScreenRectangle(button.left(), button.top(), Math.max(1, Math.round(button.width() * .93f)), button.height());
    }

    public static double inset(double extent) {
        return extent * (1.0 - FACTOR) * 0.5;
    }

    public static double toWindow(double coordinate, double extent) {
        return inset(extent) + coordinate * FACTOR;
    }

    public static double fromWindow(double coordinate, double extent) {
        return (coordinate - inset(extent)) / FACTOR;
    }

    public static void apply(GuiGraphics graphics, double width, double height) {
        var matrix = graphics.pose().last().pose();
        matrix.translate((float) inset(width), (float) inset(height), 0f);
        matrix.scale(FACTOR, FACTOR, 1f);
    }

    /** 1.20.1 GuiGraphics scissors take untransformed window GUI coordinates. */
    public static void scissor(GuiGraphics graphics, int left, int top, int right, int bottom) {
        int width = graphics.guiWidth(), height = graphics.guiHeight();
        graphics.enableScissor(Mth.floor(toWindow(left, width)), Mth.floor(toWindow(top, height)),
                Mth.ceil(toWindow(right, width)), Mth.ceil(toWindow(bottom, height)));
    }
}
