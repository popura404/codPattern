package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.client.gui.modern.UiCanvas;
import icyllis.modernui.graphics.Canvas;
import icyllis.modernui.graphics.LinearGradient;
import icyllis.modernui.graphics.Paint;
import icyllis.modernui.graphics.Shader;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;

public final class LobbyModeEffects {
    // The approved artwork is a 56-unit-high face with four-unit sculk tiles.
    private static final int HEIGHT = 56;
    private static final int TILE = 4;
    private static final int RAIL = 3;
    private static final int BREATH_PERIOD_MS = 3200;
    private static final float HOVER_GRADIENT_SLOPE = (float) Math.tan(Math.toRadians(8));
    private static final String[] BRANCHES = {
            "v#", "#ov...v+", "#v#v.v", "#ov#v", "#v#..vv+", "#ov", "v#",
            "#v", "#ov", "v#vv..v+", "#vo.vv", "#ovv..vv+", "#v..v", "v#...+"
    };
    private static final Spark[] SPARKS = {
            new Spark(.15f, 4, -3, 920, 1f, .46f),
            new Spark(.71f, 5, 4, 1740, .86f, .41f),
            new Spark(.37f, 3, -4, 3200, 1.2f, .26f),
            new Spark(.84f, 3, -2, 410, 1.05f, .32f),
            new Spark(.51f, 4, 3, 3710, .94f, .28f),
            new Spark(.23f, 3, 4, 2530, 1.12f, .36f)
    };

    private LobbyModeEffects() {}

    public static final class Motion {
        private long lastUpdate = -1L;
        private boolean engaged;
        private long hoveredMillis;
        private float hover, rail, growth, glow;
        private Layer tiles;

        public void update(boolean nextEngaged, long nowMs) {
            long elapsed = lastUpdate < 0L ? 0L : Math.max(0L, nowMs - lastUpdate);
            lastUpdate = nowMs;
            if (engaged) hoveredMillis += elapsed;
            float target = engaged ? 1f : 0f;
            hover = Mth.approach(hover, target, elapsed / 170f);
            rail = Mth.approach(rail, target, elapsed / 185f);
            growth = Mth.approach(growth, target, elapsed / (engaged ? 1450f : 1100f));
            glow = Mth.approach(glow, target, elapsed / 320f);
            engaged = nextEngaged;
        }

        float highlight() {
            return ease(hover);
        }

        float railCoverage(boolean joined) {
            return Mth.lerp(ease(rail), joined ? .70f : .45f, 1f);
        }
    }

    private static float ease(float t) {
        return t * t * (3f - 2f * t);
    }

    static void drawFace(GuiGraphics graphics, ScreenRectangle bounds, int accent, boolean joined,
                         Motion motion, float opacity, int edgeWidth) {
        if (opacity <= 0f || bounds.height() <= 0 || bounds.width() <= 0) return;
        opacity = Math.min(1f, opacity);
        int railWidth = Mth.clamp(edgeWidth, 0, bounds.width());
        int edge = joined ? Math.min(railWidth, bounds.width() / 2) : 0;
        drawSurface(graphics, bounds, accent, joined, edge, motion.highlight(), opacity);
        // Preview/focus is independent from membership, including during a pending room switch.
        if (joined) {
            if (motion.tiles == null) motion.tiles = new Layer();
            drawSculk(UiCanvas.of(graphics).canvas(), bounds, motion, opacity);
        }

        drawRail(graphics, bounds, accent, joined, motion, opacity, railWidth, edge);
    }

    private static void drawRail(GuiGraphics graphics, ScreenRectangle bounds, int accent, boolean joined,
                                 Motion motion, float opacity, int railWidth, int edge) {
        float rail = ease(motion.rail);
        int railHeight = Math.max(1, Math.round(bounds.height() * motion.railCoverage(joined)));
        int railY = bounds.top() + (bounds.height() - railHeight) / 2;
        int railColor = joined ? FastColor.ARGB32.lerp(.32f, 0xFF101918, accent) : accent;
        UiCanvas.of(graphics).fill(bounds.left() + edge, railY, Math.min(bounds.right(), bounds.left() + edge + railWidth),
                railY + railHeight, (Math.round((143 + 112 * rail) * opacity) << 24) | (railColor & 0xFFFFFF));
    }

    private static int fade(int color, float opacity) {
        return (Math.round((color >>> 24) * opacity) << 24) | (color & 0xFFFFFF);
    }

    private static void drawSurface(GuiGraphics graphics, ScreenRectangle bounds, int accent, boolean joined,
                                    int edge, float highlight, float opacity) {
        int x = bounds.left();
        int y = bounds.top();
        var ui = UiCanvas.of(graphics);
        if (joined) {
            if (edge > 0) {
                int borderColor = fade(0xFF080A09, opacity);
                ui.fill(x, y, x + edge, bounds.bottom(), borderColor);
                ui.fill(bounds.right() - edge, y, bounds.right(), bounds.bottom(), borderColor);
            }
            ui.fill(x + edge, y, bounds.right() - edge, bounds.bottom(),
                    fade(FastColor.ARGB32.lerp(.07f * highlight, accent, 0xFFFFFFFF), opacity));
            return;
        }
        var canvas = ui.canvas();
        var paint = Paint.obtain();
        try {
            paint.setAntiAlias(false);
            paint.setShader(new LinearGradient(x, y, bounds.right(), y, fade(0xF2101A1D, opacity),
                    fade(0xDF0D1517, opacity), Shader.TileMode.CLAMP, null));
            canvas.drawRect(x, y, bounds.right(), bounds.bottom(), paint);
            if (highlight > 0f) drawDarkHover(canvas, paint, bounds, accent, highlight * opacity);
        } finally {
            paint.recycle();
        }
    }

    private static void drawDarkHover(Canvas canvas, Paint paint, ScreenRectangle bounds, int accent, float highlight) {
        // Blend the accent into the common dark surface by the 63% stop.
        float skew = Math.min(bounds.width() / 3f, bounds.height() * HOVER_GRADIENT_SLOPE);
        float stop = .63f * (bounds.width() + skew);
        int left = bounds.left(), right = bounds.right();
        int top = bounds.top(), bottom = bounds.bottom();
        int accentMix = FastColor.ARGB32.lerp(.27f, 0xFF0C191C, accent);
        int start = (Math.round(255 * highlight) << 24) | (accentMix & 0xFFFFFF);
        int end = (Math.round(232 * highlight) << 24) | 0x243438;
        // The projected gradient reaches the stop at x = stop - slope * y.
        float slope = skew / bounds.height();
        float dx = stop / (1f + slope * slope);
        paint.setShader(new LinearGradient(left, top, left + dx, top + slope * dx,
                start, end, Shader.TileMode.CLAMP, null));
        canvas.drawRect(left, top, right, bottom, paint);
    }

    private static void drawSculk(Canvas canvas, ScreenRectangle bounds, Motion motion, float opacity) {
        float scale = bounds.height() / (float) HEIGHT;
        float width = bounds.width() / scale - 2 * RAIL;
        if (width <= 0) return;

        Layer layer = motion.tiles;
        layer.width = width;
        layer.count = 0;
        drawBranches(layer, motion.growth, opacity);
        if (motion.glow > 0) drawSparks(layer, ease(motion.glow) * opacity, motion.hoveredMillis);
        int saved = canvas.save();
        var paint = Paint.obtain();
        try {
            canvas.translate(bounds.left() + RAIL * scale, bounds.top());
            canvas.scale(scale, scale);
            canvas.drawVertices(Canvas.VertexMode.TRIANGLES, 2 * layer.count, layer.positions, 0,
                    null, 0, layer.colors, 0, null, 0, 0, null, paint);
        } finally {
            paint.recycle();
            canvas.restoreToCount(saved);
        }
    }

    private static void drawBranches(Layer layer, float growth, float faceOpacity) {
        float opacity = .24f * faceOpacity;
        for (int row = 0; row < BRANCHES.length; row++) {
            String pattern = BRANCHES[row];
            // Middle branches open a little sooner. All rows reach the same mask at either end.
            float lead = (5 - Math.abs(row - 3)) * .045f;
            float reveal = growth + lead * growth * (1 - growth);
            float front = Mth.lerp(reveal, 2.88f, 54f);
            for (int column = 0; column < pattern.length(); column++) {
                float x = column * TILE;
                if (x >= front + 15 || x + RAIL >= layer.width) break;
                char tile = pattern.charAt(column);
                if (tile == '.') continue;
                int color = switch (tile) {
                    case 'v' -> 0x51867E;
                    case '+' -> 0x97BFB7;
                    default -> 0x355E58;
                };
                float leftAlpha = opacity * Mth.clamp((front + 15 - x) / 30, 0f, 1f);
                float rightAlpha = opacity * Mth.clamp((front + 15 - x - TILE) / 30, 0f, 1f);
                layer.quad(RAIL + x, row * TILE, RAIL + x + TILE, (row + 1) * TILE, color, leftAlpha, rightAlpha);
            }
        }
    }

    private static void drawSparks(Layer layer, float glow, long hoveredMillis) {
        int color = 0xECFFF6;
        for (Spark spark : SPARKS) {
            double period = BREATH_PERIOD_MS * (double) spark.pace;
            double clock = hoveredMillis + spark.phaseMillis;
            float phase = (float) ((clock % period) / period);
            float peak = .42f;
            float end = .80f;
            if (phase <= .08f || phase >= end) continue;
            float lift = phase <= peak ? ramp(phase, .08f, peak) : 1 - ramp(phase, peak, end);
            float alpha = glow * spark.power * lift;
            float x = phase * layer.width;
            float y = spark.lane * HEIGHT + spark.rise * lift;
            float radius = 2;
            float halo = alpha * .12f;
            layer.quad(x - radius, y - radius, x + spark.size + radius, y + spark.size + radius, color, halo, halo);
            layer.quad(x, y, x + spark.size, y + spark.size, color, alpha, alpha);
        }
    }

    private static float ramp(float phase, float start, float end) {
        float t = (phase - start) / (end - start);
        return ease(t);
    }

    private record Spark(float lane, int size, int rise, int phaseMillis, float pace, float power) {}

    // Reuse one triangle mesh per joined row, including the spark halos.
    private static final class Layer {
        private static final int CAPACITY = 6 * (java.util.Arrays.stream(BRANCHES).mapToInt(String::length).sum()
                + 2 * SPARKS.length);
        private final float[] positions = new float[CAPACITY * 2];
        private final int[] colors = new int[CAPACITY];
        private float width;
        private int count;

        private void vertex(float x, float y, int color) {
            positions[count * 2] = x;
            positions[count * 2 + 1] = y;
            colors[count++] = color;
        }

        void quad(float left, float top, float right, float bottom, int rgb, float leftAlpha, float rightAlpha) {
            left = Math.max(0, left);
            top = Math.max(0, top);
            right = Math.min(width, right);
            bottom = Math.min(HEIGHT, bottom);
            int a = Math.round(leftAlpha * 255);
            int b = Math.round(rightAlpha * 255);
            if (left >= right || top >= bottom || (a | b) == 0) return;
            int leftColor = a << 24 | rgb & 0xFFFFFF;
            int rightColor = b << 24 | rgb & 0xFFFFFF;
            vertex(left, top, leftColor);
            vertex(left, bottom, leftColor);
            vertex(right, bottom, rightColor);
            vertex(right, bottom, rightColor);
            vertex(right, top, rightColor);
            vertex(left, top, leftColor);
        }
    }
}
