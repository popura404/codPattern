package com.cdp.codpattern.client.gui.overlay;

import java.util.Optional;

/** Reference-space geometry shared by the bottom-right weapon cards. All viewport sizes are GUI units. */
public final class WeaponCardLayout {
    public static final float SVG_SCALE = 240.0F / 586.0F;
    public static final float WIDTH = 246.0F;
    public static final float HEIGHT = 156.0F * SVG_SCALE;
    public static final float MARGIN = 12.0F;
    public static final float BORDER_WIDTH = 5.0F * SVG_SCALE;
    public static final float IMAGE_RIGHT = 384.0F * SVG_SCALE;
    public static final float IMAGE_CENTER_Y = 77.0F * SVG_SCALE;
    public static final float IMAGE_SCALE = 0.94F;
    public static final float IMAGE_WIDTH = IMAGE_RIGHT * IMAGE_SCALE;
    public static final float IMAGE_HEIGHT = 128.0F * SVG_SCALE * IMAGE_SCALE;
    public static final float IMAGE_X = IMAGE_RIGHT - IMAGE_WIDTH;
    public static final float IMAGE_Y = IMAGE_CENTER_Y - IMAGE_HEIGHT / 2.0F;
    public static final float AMMO_LEFT = 386.88F * SVG_SCALE;
    public static final float AMMO_RIGHT = 546.003F * SVG_SCALE + 6.0F;
    public static final float CURRENT_Y = 29.8F * SVG_SCALE;
    public static final float RESERVE_CENTER_Y = 117.4F * SVG_SCALE;
    public static final float ICON_Y = 95.9F * SVG_SCALE;
    public static final float ICON_SIZE = 43.0F * SVG_SCALE;
    public static final float RESERVE_ICON_GAP = 6.0F * (25.2F * SVG_SCALE / 7.0F);
    public static final float RESERVE_LEFT = AMMO_RIGHT - 4.0F * RESERVE_ICON_GAP;
    public static final float ICON_X = RESERVE_LEFT - RESERVE_ICON_GAP - ICON_SIZE;
    public static final float AMMO_HEIGHT_RATIO = 8.0F / 3.0F;

    private WeaponCardLayout() {}

    /** A present but unreadable placement lets the mode position its fallback HUD. */
    public static Optional<Placement> measure(int guiWidth, int guiHeight, float referenceScale,
                                              int lineHeight, int digitAdvance, int magazineDigits, int reserveDigits) {
        if (!Float.isFinite(referenceScale) || referenceScale <= 0 || lineHeight <= 2 || digitAdvance <= 0) {
            return Optional.empty();
        }
        float availableWidth = Math.min(guiWidth - 2 * MARGIN, guiWidth * 0.30F);
        float availableHeight = Math.min(guiHeight - 2 * MARGIN, guiHeight * 0.20F);
        float scale = Math.min(referenceScale, Math.min(availableWidth / WIDTH, availableHeight / HEIGHT));
        if (scale <= 0) {
            return Optional.empty();
        }
        float glyphHeight = lineHeight - 2.0F;
        float reserveScale = 25.2F * SVG_SCALE / glyphHeight;
        float currentScale = reserveScale * AMMO_HEIGHT_RATIO;
        // Size by the digit bucket so the display does not move between shots.
        float magazineWidth = Math.max(3, magazineDigits) * (float) digitAdvance * currentScale;
        float reserveWidth = Math.max(4, reserveDigits) * (float) digitAdvance * reserveScale;
        float fit = Math.min(1.0F, Math.min((AMMO_RIGHT - AMMO_LEFT) / magazineWidth,
                (AMMO_RIGHT - RESERVE_LEFT) / reserveWidth));
        currentScale *= fit;
        reserveScale *= fit;
        boolean readable = scale >= referenceScale * 0.45F && glyphHeight * reserveScale * scale * 2.0F / referenceScale >= 6.0F;
        return Optional.of(new Placement(guiWidth - MARGIN - WIDTH * scale, guiHeight - MARGIN - HEIGHT * scale,
                scale, glyphHeight, currentScale, reserveScale, readable));
    }

    public record Placement(float left, float top, float scale, float glyphHeight,
                            float currentScale, float reserveScale, boolean readable) {
        public float currentX(int textAdvance) {
            return ammoX(textAdvance, currentScale);
        }

        public float reserveX(int textAdvance) {
            return ammoX(textAdvance, reserveScale);
        }

        private static float ammoX(int textAdvance, float textScale) {
            // The last advance carries one empty bitmap column.
            return AMMO_RIGHT - Math.max(0, textAdvance - 1) * textScale;
        }

        public float reserveY() {
            return RESERVE_CENTER_Y - glyphHeight * reserveScale / 2.0F;
        }
    }
}
