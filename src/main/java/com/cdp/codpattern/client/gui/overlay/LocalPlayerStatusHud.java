package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.client.PlayerHealthBar;
import com.cdp.codpattern.client.TdmCombatMarkerTracker;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;

/** The default local-player health bar and label, drawn in the current GUI coordinates. */
public final class LocalPlayerStatusHud {
    private static final int PLAYER_STATUS_MARGIN_LEFT = 8;
    private static final int PLAYER_STATUS_MARGIN_RIGHT = 8;
    private static final int PLAYER_STATUS_BOTTOM_MARGIN = 16;
    private static final int PLAYER_STATUS_BAR_WIDTH = 148;
    private static final int PLAYER_STATUS_BAR_MIN_WIDTH = 72;
    private static final int PLAYER_STATUS_BAR_HEIGHT = 2;
    private static final int PLAYER_STATUS_TEXT_GAP = 3;
    private static final int PLAYER_STATUS_HEALTH_COLOR = 0xFFE53935;
    private static final int PLAYER_STATUS_TRACK_COLOR = 0xFFA0A8B0;

    private LocalPlayerStatusHud() {}

    static float trailRatio(LocalPlayer player, float current, float partialTick) {
        PlayerHealthBar bar = TdmCombatMarkerTracker.INSTANCE.healthBar(player);
        return bar == null || current > bar.ratio() ? current : bar.trailRatio(partialTick);
    }

    public static void render(GuiGraphics graphics, Font font, int screenWidth, int screenHeight,
                              String statusLabel, int statusColor) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        int x = PLAYER_STATUS_MARGIN_LEFT;
        int maxWidth = screenWidth - x - PLAYER_STATUS_MARGIN_RIGHT;
        int barWidth = Math.min(PLAYER_STATUS_BAR_WIDTH, maxWidth);
        if (barWidth < PLAYER_STATUS_BAR_MIN_WIDTH) {
            return;
        }

        int textY = screenHeight - PLAYER_STATUS_BOTTOM_MARGIN - font.lineHeight;
        int barY = textY - PLAYER_STATUS_TEXT_GAP - PLAYER_STATUS_BAR_HEIGHT;
        if (barY < 0) {
            return;
        }

        float healthRatio = PlayerHealthBar.fraction(player.getHealth(), player.getMaxHealth());
        float trail = trailRatio(player, healthRatio, Minecraft.getInstance().getFrameTime());
        int filledWidth = Math.round(barWidth * healthRatio);
        if (player.getHealth() > 0.0f && filledWidth <= 0) {
            filledWidth = 1;
        }

        UiCanvas.of(graphics).fill(x - 1, barY - 1, x + barWidth + 1, barY + PLAYER_STATUS_BAR_HEIGHT + 1, 0x99000000);
        UiCanvas.of(graphics).fill(x, barY, x + barWidth, barY + PLAYER_STATUS_BAR_HEIGHT, PLAYER_STATUS_TRACK_COLOR);
        int end = Math.round(barWidth * trail);
        if (end > filledWidth) {
            UiCanvas.of(graphics).fill(x + filledWidth, barY, x + end, barY + PLAYER_STATUS_BAR_HEIGHT, PlayerHealthBar.TRAIL_COLOR);
        }
        if (filledWidth > 0) {
            UiCanvas.of(graphics).fill(x, barY, x + filledWidth, barY + PLAYER_STATUS_BAR_HEIGHT, PLAYER_STATUS_HEALTH_COLOR);
        }

        String label = statusLabel == null || statusLabel.isBlank() ? "-" : statusLabel;
        int labelMaxWidth = Math.min(font.width(label), Math.max(18, barWidth / 2));
        String fittedLabel = GuiTextHelper.ellipsize(font, label, labelMaxWidth);
        int labelWidth = font.width(fittedLabel);

        String playerId = player.getGameProfile().getName();
        int idMaxWidth = Math.max(1, barWidth - labelWidth - 5);
        String fittedPlayerId = GuiTextHelper.ellipsize(font, playerId, idMaxWidth);

        UiCanvas.of(graphics).drawString(font, fittedLabel, x, textY, statusColor, true);
        UiCanvas.of(graphics).drawString(font, fittedPlayerId, x + labelWidth + 5, textY, 0xFFF4F4F4, true);
    }
}
