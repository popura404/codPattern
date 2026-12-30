package com.cdp.codpattern.client.gui.refit;

import com.cdp.codpattern.client.gui.CodTheme;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.gui.screen.match.LobbySounds;
import com.cdp.codpattern.client.gui.screen.match.RoomActionMotion;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FastColor;
import org.jetbrains.annotations.NotNull;

public class ModeRoomActionButton extends Button {
    private int accentColor;
    private final RoomActionMotion motion = new RoomActionMotion();
    private boolean primaryStyle;
    private Component primaryGlyph;
    private boolean readyControl;
    private boolean confirmed;
    private boolean cancelling;
    private float cancelProgress = -1;

    public ModeRoomActionButton(int x, int y, int width, int height, Component message, OnPress onPress) {
        this(x, y, width, height, message, onPress, CodTheme.HOVER_BORDER);
    }

    public ModeRoomActionButton(int x, int y, int width, int height, Component message, OnPress onPress, int accentColor) {
        super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
        this.accentColor = accentColor;
    }

    public void setAccentColor(int accentColor) {
        this.accentColor = accentColor;
    }

    public void setPrimaryStyle(boolean primaryStyle) {
        this.primaryStyle = primaryStyle;
    }

    public void setPrimaryGlyph(String primaryGlyph) {
        this.primaryGlyph = primaryGlyph == null || primaryGlyph.isBlank() ? null : Component.literal(primaryGlyph);
    }

    public void setConfirmed(boolean confirmed) {
        this.readyControl = true;
        this.confirmed = confirmed;
    }

    public void setCancelling(boolean cancelling) {
        this.cancelling = cancelling;
    }

    public void setCancelProgress(float remaining) {
        this.cancelProgress = remaining;
    }

    public void setTooltipText(Component tooltipText) {
        this.setTooltip(tooltipText == null ? null : Tooltip.create(tooltipText));
    }

    @Override
    public void playDownSound(@NotNull SoundManager manager) {
        motion.press(Util.getMillis());
        if (cancelling || confirmed) LobbySounds.back();
        else if (primaryStyle || readyControl) LobbySounds.accept();
        else LobbySounds.select();
    }

    @Override
    public void renderWidget(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x = getX();
        int y = getY();
        boolean focused = isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
        boolean highlighted = active && (isHovered || focused);
        motion.update(Util.getMillis(), active, !cancelling && (highlighted || confirmed));
        int accent = accentColor | 0xFF000000;
        int surface = primaryStyle ? accent : FastColor.ARGB32.lerp(.10f, 0xFF172125, accent);
        int ink = primaryStyle ? 0xFF0C1A1C : 0xFFEDF5F6;
        int wash = primaryStyle ? 0xFFFFFFFF : accent;
        float amount = motion.fill();
        if (!active) {
            surface = 0xFF1C2629;
            ink = 0xFF899495;
            amount = 0;
        } else if (cancelling) {
            wash = 0xFFFFE3B1;
            ink = 0xFF331A08;
            amount = cancelProgress;
        }
        int washInk = cancelling ? ink : RoomActionMotion.usesDarkInk(wash) ? 0xFF0C1A1C : 0xFFFFFFFF;
        Component label = primaryStyle && primaryGlyph != null ? primaryGlyph : getMessage();
        motion.draw(graphics, Minecraft.getInstance().font, label, x, y, width, height,
                GuiTextHelper.referenceScaled(8), surface, ink, wash, washInk, amount, 1f);
        if (active && !primaryStyle) {
            int inset = Math.round(height * .265f * (1f - amount));
            UiCanvas.of(graphics).fill(x, y + inset, x + Math.min(width, GuiTextHelper.referenceScaled(2)),
                    y + height - inset, accent);
        }
        if (focused) UiCanvas.of(graphics).renderOutline(x, y, width, height, 0xDFFFFFFF);
    }
}
