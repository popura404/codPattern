package com.cdp.codpattern.client.gui.modern;

import com.cdp.codpattern.client.gui.screen.match.LobbySounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Game-thread state for a native button whose artwork can include live item and weapon models. */
public class ActionControl {
    @FunctionalInterface public interface OnPress { void onPress(ActionControl control); }
    private final OnPress action;
    private Component message;
    private int x, y;
    protected int width, height;
    public boolean active = true, visible = true;
    protected boolean isHovered;
    boolean focused;
    private Tooltip tooltip;

    public ActionControl(int x, int y, int width, int height, Component label, OnPress action) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.message = label;
        this.action = action;
    }

    public int getX() { return x; }
    public int getY() { return y; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public void setX(int x) { this.x = x; }
    public void setY(int y) { this.y = y; }
    public void setWidth(int width) { this.width = width; }
    public void setHeight(int height) { this.height = height; }
    public void setPosition(int x, int y) { setX(x); setY(y); }
    public Component getMessage() { return message; }
    public void setMessage(Component message) { this.message = message; }
    public void setTooltip(Tooltip tooltip) { this.tooltip = tooltip; }
    public ScreenRectangle getRectangle() { return new ScreenRectangle(x, y, width, height); }
    public ScreenRectangle hitBounds() { return getRectangle(); }
    public boolean pointerEnabled() { return true; }
    public boolean focusable() { return true; }
    /** Nonzero for a text action drawn entirely by the native button. */
    public int textColor() { return 0; }
    public boolean draggable() { return false; }
    public void onClick(double x, double y) { activate(); }
    final void activate() {
        playDownSound(Minecraft.getInstance().getSoundManager());
        onPress();
    }
    public void onDrag(double x, double y, double dx, double dy) {}
    public void onPress() { action.onPress(this); }
    public void playDownSound(SoundManager manager) { LobbySounds.select(); }
    protected MutableComponent createNarrationMessage() { return message.copy(); }
    public boolean isFocused() { return focused; }
    public boolean isHovered() { return isHovered; }
    public boolean isHoveredOrFocused() { return isHovered || focused; }
    public boolean isMouseOver(double mx, double my) {
        return active && visible && mx >= x && my >= y && mx < x + width && my < y + height;
    }

    public final void render(GuiGraphics graphics, int mx, int my, float tick) {
        if (!visible) return;
        isHovered = isMouseOver(mx, my);
        renderWidget(graphics, mx, my, tick);
        if (tooltip != null && ((mx >= x && my >= y && mx < x + width && my < y + height)
                || (focused && Minecraft.getInstance().getLastInputType().isKeyboard()))) {
            Minecraft.getInstance().screen.setTooltipForNextRenderPass(tooltip, DefaultTooltipPositioner.INSTANCE, focused);
        }
    }

    protected void renderWidget(GuiGraphics graphics, int mx, int my, float tick) {}
}
