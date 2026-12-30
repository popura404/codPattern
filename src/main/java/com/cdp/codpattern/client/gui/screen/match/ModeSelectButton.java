package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.app.match.model.ModeDescriptor;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.mojang.math.Axis;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;

public class ModeSelectButton extends LobbyButton {
    private static final int ARROW_WIDTH = 5;
    private static final Quaternionf ARROW_ROTATION = Axis.ZP.rotationDegrees(45);
    private static final Component IN_ROOM = Component.translatable("screen.codpattern.mode_select.in_room");
    public static final int PRESS_DURATION_MS = 85;
    public static final float LABEL_SCALE = 1.5f;

    private final ModeDescriptor descriptor;
    private final int accentColor;
    private final String subtitleKey;
    private boolean joined;
    private boolean engaged;
    private final LobbyModeEffects.Motion motion = new LobbyModeEffects.Motion();
    private long pressStarted = -PRESS_DURATION_MS;

    public ModeSelectButton(
            int x,
            int y,
            int width,
            int height,
            ModeDescriptor descriptor,
            int accentColor,
            OnPress onPress) {
        this(fromGui(x, y, width, height), descriptor, accentColor, onPress);
    }

    public ModeSelectButton(ScreenRectangle bounds, ModeDescriptor descriptor, int accentColor, OnPress onPress) {
        super(bounds, Component.translatable(descriptor.displayNameKey()), onPress);
        this.descriptor = descriptor;
        this.subtitleKey = descriptor.displayNameKey() + ".subtitle";
        this.accentColor = 0xFF000000 | accentColor;
    }

    public ModeDescriptor descriptor() {
        return descriptor;
    }

    public void setPreviewing(boolean previewing) {
        setEngaged(previewing);
    }

    public void setEngaged(boolean engaged) {
        if (this.engaged != engaged) {
            motion.update(engaged, Util.getMillis());
            this.engaged = engaged;
        }
    }

    public void setRoomJoined(boolean joined) {
        this.joined = joined;
    }

    public void beginPress() {
        pressStarted = Util.getMillis();
    }

    @Override
    protected MutableComponent createNarrationMessage() {
        MutableComponent message = super.createNarrationMessage();
        if (hasSubtitle()) message.append(" ").append(Component.translatable(subtitleKey));
        return joined ? message.append(" ").append(IN_ROOM) : message;
    }

    @Override
    protected void drawButton(GuiGraphics graphics, ScreenRectangle bounds) {
        long now = Util.getMillis();
        motion.update(engaged, now);
        float press = 1f - Mth.clamp(((now - pressStarted) / (float) PRESS_DURATION_MS - .58f) / .42f, 0f, 1f);
        graphics.pose().pushPose();
        graphics.pose().translate(0f, press, 0f);
        LobbyModeEffects.drawFace(graphics, bounds, accentColor, joined, motion, 1f, 2);
        if (press > 0f) {
            int tint = joined ? 0 : 0xFFFFFF;
            UiCanvas.of(graphics).fill(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), Math.round(32f * press) << 24 | tint);
        }
        drawLabels(graphics, bounds, motion.highlight(), press);
        graphics.pose().popPose();
    }

    private boolean hasSubtitle() {
        return net.minecraft.client.resources.language.I18n.exists(subtitleKey);
    }

    private void drawLabels(GuiGraphics graphics, ScreenRectangle bounds, float highlight, float press) {
        Minecraft minecraft = Minecraft.getInstance();
        Font font = minecraft.font;
        boolean keyboard = isFocused() && minecraft.getLastInputType().isKeyboard();
        int padding = bounds.width() < 125 ? 5 : 11;
        int arrowX = bounds.right() - padding - 2 * ARROW_WIDTH;
        float labelX = bounds.left() + padding + 3f * highlight + 1.5f * press;
        int available = Math.max(0, arrowX - bounds.left() - padding - 9);
        float scale = Mth.clamp((float) available / Math.max(1, font.width(getMessage())), 1f, LABEL_SCALE);
        Component subtitle = hasSubtitle() ? Component.translatable(subtitleKey) : null;
        float subScale = subtitle == null ? 0 : Math.min(1f, available / (float) Math.max(1, font.width(subtitle)));
        float extra = (joined ? font.lineHeight + 2 : 0) + (subtitle == null ? 0 : subScale * font.lineHeight + 1);
        if (subtitle != null) scale = Math.min(scale, Math.max(.6f, (bounds.height() - extra - 2) / font.lineHeight));
        float titleHeight = font.lineHeight * scale;
        float labelY = bounds.top() + (bounds.height() - titleHeight - extra) / 2f;
        int ink = joined ? 0xFF071E1B : FastColor.ARGB32.lerp(highlight, 0xFFE4EBEA, 0xFFFFFFFF);
        GuiTextHelper.drawScaledString(graphics, font, GuiTextHelper.ellipsizeFormatted(font, getMessage(), (int) (available / scale)),
                labelX, labelY, scale, ink, !joined);
        if (subtitle != null && subScale > 0) {
            GuiTextHelper.drawScaledString(graphics, font, subtitle.getVisualOrderText(), labelX,
                    labelY + titleHeight + 1, subScale, joined ? 0xFF13251E : 0xFFFFD383, !joined);
            titleHeight += subScale * font.lineHeight + 1;
        }
        if (joined) {
            UiCanvas.of(graphics).drawString(font, GuiTextHelper.ellipsizeFormatted(font, IN_ROOM, available),
                    Math.round(labelX), Math.round(labelY + titleHeight) + 2, 0xFF173B32, false);
        }
        int alpha = keyboard ? 255 : Math.round(255 * highlight);
        if (alpha > 0) {
            int arrowY = bounds.top() + bounds.height() / 2;
            int color = joined ? 0xFF173D33 : accentColor;
            arrowX += Math.round(2 * press - 3 * (1 - highlight));
            if (keyboard) {
                UiCanvas.of(graphics).fill(arrowX - 2, arrowY - 6, arrowX + 2 * ARROW_WIDTH + 2,
                        arrowY + 6, joined ? 0xFF161C1B : 0xFFF4F7F5);
                color = joined ? 0xFFFFFFFF : 0xFF121717;
            }
            drawChevron(graphics, arrowX, arrowY, (Math.round(alpha * .4f) << 24) | (color & 0xFFFFFF));
            drawChevron(graphics, arrowX + ARROW_WIDTH, arrowY, (alpha << 24) | (color & 0xFFFFFF));
        }
    }

    // Font packs give the single-angle glyph very different widths and baselines.
    private static void drawChevron(GuiGraphics graphics, int x, int y, int color) {
        graphics.pose().pushPose();
        graphics.pose().translate(x + ARROW_WIDTH - 1, y, 0);
        graphics.pose().mulPose(ARROW_ROTATION);
        var ui = UiCanvas.of(graphics);
        ui.fill(-5, 0, 0, 1, color);
        ui.fill(-1, 1, 0, 5, color);
        graphics.pose().popPose();
    }
}
