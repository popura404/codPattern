package com.cdp.codpattern.compat.tacz.client;

import com.cdp.codpattern.client.gui.modern.ActionControl;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackUi;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutFeedback;
import com.cdp.codpattern.client.refit.AttachmentRefitClientState;
import com.cdp.codpattern.core.refit.AttachmentRefitInventory;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.resource.pojo.display.LaserConfig;
import com.tacz.guns.util.LaserColorUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.util.function.Consumer;

/** The two sliders share one color. Only actual edits are added to the active refit queue. */
final class RefitLaserControls {
    private final int gunSlot;
    private final AttachmentType type;
    private final int margin;
    private final float[] hsv;
    private int color;

    private RefitLaserControls(int gunSlot, AttachmentType type, int margin, int color) {
        this.gunSlot = gunSlot;
        this.type = type;
        this.margin = margin;
        this.color = color | 0xFF000000;
        hsv = Color.RGBtoHSB(color >> 16 & 255, color >> 8 & 255, color & 255, null);
    }

    static void add(Consumer<ActionControl> add, AttachmentRefitInventory catalog,
                    AttachmentType type, int width, int margin, int y) {
        ItemStack gun = catalog.getSelected();
        ItemStack source;
        LaserConfig config;
        if (type == AttachmentType.NONE) {
            source = gun;
            config = TimelessAPI.getGunDisplay(gun).map(display -> display.getLaserConfig()).orElse(null);
        } else {
            var api = IGun.getIGunOrNull(gun);
            if (api == null) return;
            source = api.getAttachment(gun, type);
            var attachment = IAttachment.getIAttachmentOrNull(source);
            if (attachment == null) return;
            config = TimelessAPI.getClientAttachmentIndex(attachment.getAttachmentId(source))
                    .map(index -> index.getLaserConfig()).orElse(null);
        }
        if (config == null || !config.canEdit()) return;
        var controls = new RefitLaserControls(catalog.selected, type, margin, LaserColorUtil.getLaserColor(source));
        int w = Math.min(120, width / 4);
        int x = width - margin - w;
        add.accept(controls.new Slider(x, y, w, 0));
        add.accept(controls.new Slider(x, y + 18, w, 1));
    }

    final class Slider extends ActionControl {
        private final int channel;
        private String percentage;

        Slider(int x, int y, int width, int channel) {
            super(x, y, width, 16, Component.translatable(channel == 0
                    ? "screen.codpattern.refit.hue" : "screen.codpattern.refit.saturation"), ignored -> {});
            this.channel = channel;
            updateLabel();
        }

        private float value() { return hsv[channel]; }

        private void updateLabel() {
            percentage = Math.round(value() * 100) + "%";
        }

        private void set(double next) {
            float rounded = Math.round(Mth.clamp(next, 0, 1) * 100) / 100f;
            if (rounded == value()) return;
            hsv[channel] = rounded;
            updateLabel();
            int rgb = Color.HSBtoRGB(hsv[0], hsv[1], 1f);
            if (rgb == color) return;
            color = rgb;
            AttachmentRefitClientState.onLaserColorEdited(gunSlot, type, color);
        }

        @Override public boolean draggable() { return true; }
        @Override public void onClick(double x, double y) {
            set((x - getX() - 4) / Math.max(1, width - 8));
        }
        @Override public void onDrag(double x, double y, double dx, double dy) { onClick(x, y); }

        boolean key(int key) {
            switch (key) {
                case GLFW.GLFW_KEY_LEFT -> set(value() - .01);
                case GLFW.GLFW_KEY_RIGHT -> set(value() + .01);
                case GLFW.GLFW_KEY_HOME -> set(0);
                case GLFW.GLFW_KEY_END -> set(1);
                default -> { return false; }
            }
            return true;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mx, int my, float tick) {
            int x = getX(), y = getY();
            int labelWidth = Math.min(x - margin, BackpackUi.textWidth(getMessage(), .85f) + 5);
            var ui = UiCanvas.of(g);
            ui.fill(x - labelWidth - 3, y, x + width, y + height, 0xEB232C39);
            BackpackUi.text(g, getMessage(), x - labelWidth, y + 4, labelWidth, .85f, BackpackUi.INK);
            int left = x + 4, right = x + width - 4;
            int track = y + height - 4;
            if (channel == 0) {
                for (int i = 0; i < 6; i++) {
                    int start = left + i * (right - left) / 6;
                    int end = left + (i + 1) * (right - left) / 6;
                    BackpackUi.horizontalGradient(g, start, track, end - start, 2,
                            Color.HSBtoRGB(i / 6f, 1f, 1f), Color.HSBtoRGB((i + 1) / 6f, 1f, 1f));
                }
            } else {
                BackpackUi.horizontalGradient(g, left, track, right - left, 2, 0xFFFFFFFF, Color.HSBtoRGB(hsv[0], 1f, 1f));
            }
            int thumb = left + Math.round((right - left) * value());
            boolean hot = LoadoutFeedback.hot(this);
            int ink = hot ? BackpackUi.MINT : BackpackUi.INK;
            ui.fill(thumb - 2, track - 2, thumb + 2, track + 4, 0xFF101A24);
            ui.fill(thumb - 1, track - 1, thumb + 1, track + 3, ink);
            ui.drawCenteredString(Minecraft.getInstance().font, percentage, x + width / 2, y + 1, ink);
            if (hot) LoadoutFeedback.focusRing(g, x, y, width, height);
        }
    }
}
