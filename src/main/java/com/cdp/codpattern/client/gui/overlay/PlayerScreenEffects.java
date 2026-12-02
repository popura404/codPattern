package com.cdp.codpattern.client.gui.overlay;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

import java.util.UUID;

/** Low-health breathing and damage feedback for the local player's screen. */
public final class PlayerScreenEffects {
    private static final int DAMAGE_VIGNETTE_MAX_ALPHA = 78;
    private static final int DAMAGE_VIGNETTE_DURATION_MULTIPLIER = 2;
    private static final int DAMAGE_VIGNETTE_EDGE_THICKNESS = 50;
    private static final int DAMAGE_VIGNETTE_EDGE_SEGMENTS = 16;
    private static final int DAMAGE_VIGNETTE_COLOR = 0xFFE02020;
    private static final float LOW_HEALTH_BREATH_THRESHOLD = 0.35f;
    private static final int LOW_HEALTH_BREATH_MIN_ALPHA = 30;
    private static final int LOW_HEALTH_BREATH_MAX_ALPHA = 112;
    private static final int LOW_HEALTH_BREATH_EDGE_THICKNESS = 92;
    private static final float LOW_HEALTH_BREATH_PERIOD_TICKS = 18.0f;
    private static final int LOW_HEALTH_BREATH_COLOR = 0xFFD91414;
    private static final int LOW_HEALTH_DARKEN_MAX_ALPHA = 128;

    private static UUID damageVignettePlayerId;
    private static int damageVignetteTicksRemaining = 0;
    private static int damageVignetteTotalTicks = 0;
    private static int lastDamageVignettePlayerTick = -1;
    private static int lastObservedHurtTime = 0;

    private PlayerScreenEffects() {}

    /** A disabled call clears the previous damage pulse. Each mode controls when this pass runs. */
    public static void render(GuiGraphics graphics, float partialTick, int screenWidth, int screenHeight,
                              boolean enabled) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (!enabled || player == null) {
            resetDamageVignetteState();
            return;
        }
        renderLowHealthBreath(graphics, partialTick, screenWidth, screenHeight, player);
        renderDamageVignette(graphics, partialTick, screenWidth, screenHeight, player);
    }

    private static void renderLowHealthBreath(GuiGraphics graphics, float partialTick, int screenWidth, int screenHeight,
                                              LocalPlayer player) {
        if (player.getHealth() <= 0.0f) {
            return;
        }

        float maxHealth = Math.max(1.0f, player.getMaxHealth());
        float healthRatio = Mth.clamp(player.getHealth() / maxHealth, 0.0f, 1.0f);
        if (healthRatio > LOW_HEALTH_BREATH_THRESHOLD) {
            return;
        }

        float severity = 1.0f - (healthRatio / LOW_HEALTH_BREATH_THRESHOLD);
        float wave = 0.5f + 0.5f * Mth.sin(((player.tickCount + partialTick) / LOW_HEALTH_BREATH_PERIOD_TICKS)
                * Mth.TWO_PI);
        float pulse = 0.45f + (0.55f * wave);
        int peakAlpha = Math.round(Mth.lerp(severity, LOW_HEALTH_BREATH_MIN_ALPHA, LOW_HEALTH_BREATH_MAX_ALPHA));
        int alpha = Mth.clamp(Math.round(peakAlpha * pulse), 0, LOW_HEALTH_BREATH_MAX_ALPHA);
        int darkenAlpha = Mth.clamp(Math.round(LOW_HEALTH_DARKEN_MAX_ALPHA * severity * pulse),
                0,
                LOW_HEALTH_DARKEN_MAX_ALPHA);
        if (darkenAlpha > 0) {
            graphics.fill(0, 0, screenWidth, screenHeight, darkenAlpha << 24);
        }
        drawScreenEdgeVignette(graphics, screenWidth, screenHeight, LOW_HEALTH_BREATH_EDGE_THICKNESS,
                alpha, LOW_HEALTH_BREATH_COLOR);
    }

    private static void renderDamageVignette(GuiGraphics graphics, float partialTick, int screenWidth, int screenHeight,
                                             LocalPlayer player) {
        updateDamageVignetteState(player);
        if (damageVignetteTicksRemaining <= 0 || damageVignetteTotalTicks <= 0) {
            return;
        }

        float remaining = Mth.clamp(
                (damageVignetteTicksRemaining - partialTick) / (float) damageVignetteTotalTicks,
                0.0f,
                1.0f);
        int alpha = Mth.clamp(Math.round(DAMAGE_VIGNETTE_MAX_ALPHA * remaining), 0, DAMAGE_VIGNETTE_MAX_ALPHA);
        if (alpha <= 0) {
            return;
        }

        drawScreenEdgeVignette(graphics, screenWidth, screenHeight, DAMAGE_VIGNETTE_EDGE_THICKNESS,
                alpha, DAMAGE_VIGNETTE_COLOR);
    }

    private static void updateDamageVignetteState(LocalPlayer player) {
        UUID playerId = player.getUUID();
        if (!playerId.equals(damageVignettePlayerId)) {
            resetDamageVignetteState();
            damageVignettePlayerId = playerId;
        }

        int playerTick = player.tickCount;
        if (lastDamageVignettePlayerTick < 0) {
            lastDamageVignettePlayerTick = playerTick;
        } else if (playerTick > lastDamageVignettePlayerTick) {
            int elapsedTicks = playerTick - lastDamageVignettePlayerTick;
            damageVignetteTicksRemaining = Math.max(0, damageVignetteTicksRemaining - elapsedTicks);
            lastDamageVignettePlayerTick = playerTick;
        } else if (playerTick < lastDamageVignettePlayerTick) {
            resetDamageVignetteState();
            damageVignettePlayerId = playerId;
            lastDamageVignettePlayerTick = playerTick;
        }

        int hurtTime = Math.max(0, player.hurtTime);
        if (hurtTime > 0 && (lastObservedHurtTime <= 0 || hurtTime > lastObservedHurtTime)) {
            int totalTicks = Math.max(1, player.hurtDuration * DAMAGE_VIGNETTE_DURATION_MULTIPLIER);
            damageVignetteTotalTicks = totalTicks;
            damageVignetteTicksRemaining = totalTicks;
        }
        lastObservedHurtTime = hurtTime;
    }

    private static void resetDamageVignetteState() {
        damageVignettePlayerId = null;
        damageVignetteTicksRemaining = 0;
        damageVignetteTotalTicks = 0;
        lastDamageVignettePlayerTick = -1;
        lastObservedHurtTime = 0;
    }

    private static void drawScreenEdgeVignette(GuiGraphics graphics, int screenWidth, int screenHeight,
            int thickness, int alpha, int color) {
        if (alpha <= 0 || screenWidth <= 0 || screenHeight <= 0) {
            return;
        }

        int horizontalThickness = Math.min(thickness, Math.max(0, screenWidth / 2));
        int verticalThickness = Math.min(thickness, Math.max(0, screenHeight / 2));
        int edgeColor = withAlpha(color, alpha);
        int transparentColor = withAlpha(color, 0);

        if (verticalThickness > 0) {
            graphics.fillGradient(0, 0, screenWidth, verticalThickness, edgeColor, transparentColor);
            graphics.fillGradient(0, screenHeight - verticalThickness, screenWidth, screenHeight,
                    transparentColor, edgeColor);
        }
        if (horizontalThickness > 0) {
            drawHorizontalVignetteEdge(graphics, 0, verticalThickness, horizontalThickness,
                    Math.max(verticalThickness, screenHeight - verticalThickness), alpha, true, color);
            drawHorizontalVignetteEdge(graphics, screenWidth - horizontalThickness, verticalThickness, screenWidth,
                    Math.max(verticalThickness, screenHeight - verticalThickness), alpha, false, color);
        }
    }

    private static void drawHorizontalVignetteEdge(GuiGraphics graphics, int left, int top, int right, int bottom,
            int alpha, boolean fadeRight, int color) {
        int width = right - left;
        if (width <= 0 || bottom <= top) {
            return;
        }

        int segments = Math.max(1, Math.min(DAMAGE_VIGNETTE_EDGE_SEGMENTS, width));
        for (int i = 0; i < segments; i++) {
            int segmentLeft = left + (width * i) / segments;
            int segmentRight = left + (width * (i + 1)) / segments;
            if (segmentRight <= segmentLeft) {
                continue;
            }

            float edgeProgress = (segments == 1) ? 0.0f : (float) i / (segments - 1);
            float fade = fadeRight ? 1.0f - edgeProgress : edgeProgress;
            int segmentAlpha = Mth.clamp(Math.round(alpha * fade), 0, alpha);
            if (segmentAlpha <= 0) {
                continue;
            }
            graphics.fill(segmentLeft, top, segmentRight, bottom, withAlpha(color, segmentAlpha));
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (Mth.clamp(alpha, 0, 255) << 24) | (color & 0x00FFFFFF);
    }
}
