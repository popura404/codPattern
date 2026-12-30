package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.client.gui.BackNavigation;
import com.cdp.codpattern.client.gui.KeycapRenderer;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.NotNull;

public final class LobbyBackButton extends LobbyButton {
    private static final Component ESC = Component.literal("ESC");
    private int accent = 0xFF9EE8C0;
    private float hover;
    private long lastFrame;

    /** Keep the label above the credits printed at the bottom of the mode art. */
    public static ScreenRectangle bounds(int width, int height) {
        var cell = BackNavigation.bounds(width, height);
        return new ScreenRectangle(cell.left(), cell.top() - Math.round(cell.height() * .44f),
                cell.width(), cell.height());
    }

    public LobbyBackButton(int x, int y, int width, int height, OnPress onPress) {
        this(fromGui(x, y, width, height), onPress);
    }

    public LobbyBackButton(ScreenRectangle bounds, OnPress onPress) {
        super(bounds, BackNavigation.LABEL, onPress);
    }

    public void setAccentColor(int color) {
        accent = color | 0xFF000000;
    }

    @Override
    public void playDownSound(@NotNull SoundManager soundManager) {
        LobbySounds.back();
    }

    @Override
    protected void drawButton(GuiGraphics graphics, ScreenRectangle bounds) {
        Minecraft mc = Minecraft.getInstance();
        boolean hot = isHovered || (isFocused() && mc.getLastInputType().isKeyboard());
        long now = Util.getMillis();
        hover = Mth.approach(hover, hot ? 1f : 0f, (now - lastFrame) / 150f);
        lastFrame = now;
        int width = mc.font.width(ESC) + 8;
        int total = Math.max(56, width + 5 + mc.font.width(getMessage()));
        graphics.pose().pushPose();
        graphics.pose().translate(bounds.left(), bounds.top(), 0);
        graphics.pose().scale(bounds.width() / (float) total, bounds.height() / 18f, 1);
        KeycapRenderer.draw(graphics, mc.font, ESC, 0, 2, width, 14, 1f,
                FastColor.ARGB32.lerp(hover, 0xFFE2EBE9, 0xFF081710),
                FastColor.ARGB32.lerp(hover, 0xFFCDDAD8, accent),
                FastColor.ARGB32.lerp(hover, 0x990C1619, accent));
        UiCanvas.of(graphics).drawString(mc.font, getMessage(), width + 4 + Math.round(hover),
                (18 - mc.font.lineHeight) / 2, FastColor.ARGB32.lerp(hover, 0xFFD6DEDD, 0xFFFFFFFF), true);
        graphics.pose().popPose();
    }
}
