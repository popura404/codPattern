package com.cdp.codpattern.client.gui.refit;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.client.gui.CodTheme;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.refit.AttachmentRefitClientState;
import com.cdp.codpattern.network.RequestAttachmentPresetPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.jetbrains.annotations.NotNull;

/**
 * 配件配置按钮
 */
public class AttachmentConfigButton extends Button {
    private int focusedTimes = 0;

    public AttachmentConfigButton(int x, int y, int width, int height, int bagId, String slot, String requestedGunId) {
        super(x, y, width, height, Component.translatable("screen.codpattern.attachment_config.button"),
                button -> open(bagId, slot, requestedGunId, Minecraft.getInstance().screen),
                DEFAULT_NARRATION);
    }

    public static void open(int bagId, String slot, String requestedGunId, Screen parent) {
        if (AttachmentRefitClientState.prepareOpenRequest(bagId, slot, requestedGunId, parent)) {
            try {
                ModNetworkChannel.sendToServer(new RequestAttachmentPresetPacket(
                        AttachmentRefitClientState.getSessionId(), bagId, slot));
            } catch (RuntimeException failure) {
                AttachmentRefitClientState.onRequestSendFailed(failure);
            }
        }
    }

    @Override
    public void renderWidget(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (this.isHoveredOrFocused() && focusedTimes == 0) {
            Minecraft.getInstance().execute(() -> {
                if (Minecraft.getInstance().player != null) {
                    Minecraft.getInstance().player.playNotifySound(
                            SoundEvents.BAMBOO_WOOD_BUTTON_CLICK_ON,
                            SoundSource.PLAYERS, 0.5f, 1.2f);
                }
            });
            focusedTimes = 1;
        } else if (!this.isHoveredOrFocused()) {
            focusedTimes = 0;
        }

        // 基础背景 - MWII 风格
        UiCanvas.of(graphics).fillGradient(this.getX(), this.getY(),
                this.getX() + this.width, this.getY() + this.height,
                CodTheme.CARD_BG_TOP, CodTheme.CARD_BG_BOTTOM);

        if (isHoveredOrFocused()) {
            renderOnHoveredOrFocused(graphics);
        }
        renderTitle(graphics);
    }

    protected void renderOnHoveredOrFocused(GuiGraphics graphics) {
        // 悬停背景
        UiCanvas.of(graphics).fillGradient(this.getX(), this.getY(),
                this.getX() + this.width, this.getY() + this.height,
                CodTheme.HOVER_BG_TOP, CodTheme.HOVER_BG_BOTTOM);
        // 金色边框
        renderGoldBorder(graphics);
    }

    protected void renderTitle(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        int textX = this.getX() + 6;
        int textY = this.getY() + (this.height - GuiTextHelper.referenceLineHeight(minecraft.font)) / 2;

        int textColor = this.isHoveredOrFocused() ? CodTheme.SELECTED_TEXT : CodTheme.TEXT_PRIMARY;
        GuiTextHelper.drawReferenceString(
                graphics,
                minecraft.font,
                Component.translatable("screen.codpattern.attachment_config.button"),
                textX,
                textY,
                textColor,
                true);
    }

    private void renderGoldBorder(GuiGraphics graphics) {
        int borderWidth = CodTheme.BORDER_WIDTH;
        int color = CodTheme.SELECTED_BORDER;
        // 上
        UiCanvas.of(graphics).fill(this.getX() - borderWidth, this.getY() - borderWidth,
                this.getX() + this.width + borderWidth, this.getY(), color);
        // 下
        UiCanvas.of(graphics).fill(this.getX() - borderWidth, this.getY() + this.height,
                this.getX() + this.width + borderWidth, this.getY() + this.height + borderWidth, color);
        // 左
        UiCanvas.of(graphics).fill(this.getX() - borderWidth, this.getY(),
                this.getX(), this.getY() + this.height, color);
        // 右
        UiCanvas.of(graphics).fill(this.getX() + this.width, this.getY(),
                this.getX() + this.width + borderWidth, this.getY() + this.height, color);
    }

}
