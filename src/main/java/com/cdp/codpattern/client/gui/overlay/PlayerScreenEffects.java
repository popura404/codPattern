package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.client.gui.modern.UiCanvas;
import icyllis.modernui.graphics.Canvas;
import icyllis.modernui.graphics.Paint;
import icyllis.modernui.graphics.RadialGradient;
import icyllis.modernui.graphics.Shader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;

/** A short red impact over a softer low-health pulse, leaving the sight picture clear. */
public final class PlayerScreenEffects {
    private static final HealthVignette animation = new HealthVignette();
    private static final float CORNER = (float) Math.sqrt(2);
    private static final float[] RIM_STOPS = {0f, .625f, .685f, .745f, .86f, 1f};
    private static final RadialGradient IMPACT = new RadialGradient(0, 0, CORNER,
            new int[]{0x00C51A16, 0x00C51A16, 0x19C31512, 0x81B30E10, 0xB486080D, 0xD03D0307},
            RIM_STOPS, Shader.TileMode.CLAMP, null);
    private static final RadialGradient BREATH = new RadialGradient(0, 0, CORNER,
            new int[]{0x00900D13, 0x00900D13, 0x239C0B12, 0x80860810, 0xB050050B, 0xDE1D0308},
            RIM_STOPS, Shader.TileMode.CLAMP, null);

    private PlayerScreenEffects() {}

    public static void render(GuiGraphics graphics, float partialTick, int width, int height, boolean enabled) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (!enabled || player == null || !player.isAlive() || player.isSpectator()) {
            animation.reset();
            return;
        }
        animation.update(player.getId(), player.tickCount + (double) partialTick, player.getHealth(), player.getMaxHealth());
        float impact = animation.impact();
        float breath = animation.breathing();
        if (impact <= 0 && breath <= 0) return;

        Canvas canvas = UiCanvas.of(graphics).canvas();
        Paint paint = Paint.obtain();
        canvas.save();
        try {
            // Map the viewport to [-1,1] on both axes so side and top falloff match at every aspect ratio.
            canvas.translate(width * .5f, height * .5f);
            canvas.scale(width * .5f, height * .5f);
            if (breath > 0) {
                paint.setShader(BREATH);
                paint.setAlphaF(breath * (1f - .45f * impact));
                canvas.drawRect(-1, -1, 1, 1, paint);
            }
            if (impact > 0) {
                // Start at the breathing rim's radius on a full hit, then recede as it fades.
                float spread = 1f + .065f * (1f - impact);
                canvas.scale(spread, spread);
                paint.setShader(IMPACT);
                paint.setAlphaF(impact);
                canvas.drawRect(-1, -1, 1, 1, paint);
            }
        } finally {
            canvas.restore();
            paint.recycle();
        }
    }
}
