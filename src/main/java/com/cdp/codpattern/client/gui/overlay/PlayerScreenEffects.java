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
    // Stretch the middle of the gradient along each axis. The sides stay thin and
    // the rounded corners start closer to the screen boundary than a full ellipse.
    private static final float[] RIM_POINTS = grid(.36f);
    private static final float[] RIM_UV = grid(0f);
    private static final short[] RIM_TRIANGLES = {
            0, 1, 5, 0, 5, 4,    1, 2, 6, 1, 6, 5,    2, 3, 7, 2, 7, 6,
            4, 5, 9, 4, 9, 8,                         6, 7, 11, 6, 11, 10,
            8, 9, 13, 8, 13, 12, 9, 10, 14, 9, 14, 13, 10, 11, 15, 10, 15, 14
    };
    // Start with a long, nearly transparent shoulder so there is no hard inner ring.
    private static final float[] RIM_STOPS = {0f, .42f, .515f, .61f, .715f, .83f, .925f, 1f};
    private static final RadialGradient IMPACT = new RadialGradient(0, 0, CORNER,
            new int[]{0x00C51A16, 0x00C51A16, 0x04C51A16, 0x12C31512,
                    0x35B30E10, 0x6995090E, 0x9168050A, 0xA33D0307},
            RIM_STOPS, Shader.TileMode.CLAMP, null);
    private static final RadialGradient BREATH = new RadialGradient(0, 0, CORNER,
            new int[]{0x00900D13, 0x00900D13, 0x04900D13, 0x119C0B12,
                    0x32860810, 0x6265060D, 0x883E040A, 0x991D0308},
            RIM_STOPS, Shader.TileMode.CLAMP, null);

    private PlayerScreenEffects() {}

    private static float[] grid(float inner) {
        float[] axis = {-1, -inner, inner, 1};
        float[] points = new float[32];
        int i = 0;
        for (float y : axis) {
            for (float x : axis) {
                points[i++] = x;
                points[i++] = y;
            }
        }
        return points;
    }

    private static void drawRim(Canvas canvas, Paint paint, RadialGradient gradient, float alpha) {
        paint.setDither(true);
        paint.setShader(gradient);
        paint.setAlphaF(alpha);
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, RIM_POINTS.length, RIM_POINTS, 0,
                RIM_UV, 0, null, 0, RIM_TRIANGLES, 0, RIM_TRIANGLES.length, null, paint);
    }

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
                paint.setColor(0xFF000000);
                paint.setAlphaF(animation.dimming());
                canvas.drawRect(-1, -1, 1, 1, paint);
                drawRim(canvas, paint, BREATH, breath * (1f - .7f * impact));
            }
            if (impact > 0) {
                // Start at the breathing rim's radius on a full hit, then recede as it fades.
                float spread = 1f + .065f * (1f - impact);
                canvas.scale(spread, spread);
                drawRim(canvas, paint, IMPACT, impact);
            }
        } finally {
            canvas.restore();
            paint.recycle();
        }
    }
}
