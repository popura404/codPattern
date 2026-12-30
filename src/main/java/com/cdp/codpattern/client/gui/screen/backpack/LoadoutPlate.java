package com.cdp.codpattern.client.gui.screen.backpack;

import com.cdp.codpattern.client.gui.modern.UiCanvas;
import icyllis.modernui.graphics.Canvas;
import icyllis.modernui.graphics.Paint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/** Resting surfaces dissolve into the screen. Only the current input target draws an edge. */
public final class LoadoutPlate {
    private LoadoutPlate() {}

    public enum Tone {
        STANDARD(0x42456283, 0xEF285270, 0xA522364D, BackpackUi.INFO),
        SELECTED(0xCB24715F, 0xFA246855, 0xCD244456, BackpackUi.ACTIVE_INK),
        REFIT(0x87784323, 0xF47F4522, 0xB3473329, BackpackUi.AMBER),
        DANGER(0x90632C38, 0xF47C303E, 0xC84D2534, 0xFFFF958D),
        DISABLED(0, 0, 0, 0);

        private final int idle, hotLeft, hotRight, accent;

        Tone(int idle, int hotLeft, int hotRight, int accent) {
            this.idle = idle;
            this.hotLeft = hotLeft;
            this.hotRight = hotRight;
            this.accent = accent;
        }
    }

    private static int corner(int w, int h) {
        return Math.min(5, Math.min(w / 6, h / 4));
    }

    // On a compact canvas one logical unit can fall between two framebuffer pixel centres.
    private static float hairline(Matrix4f pose) {
        double pixels = Math.abs(pose.m11()) * Minecraft.getInstance().getWindow().getGuiScale();
        return pixels > 0 && pixels < 1 ? (float) (1 / pixels) : 1f;
    }

    public static void slotMark(GuiGraphics g, int x, int y, int radius, boolean plus, int ink) {
        var pose = g.pose().last().pose();
        var mesh = QUADS.get();
        float inset = (1f - hairline(pose)) * .5f;
        rect(mesh, x - radius, y + inset, x + radius + 1, y + 1 - inset, ink, ink);
        if (plus) rect(mesh, x + inset, y - radius, x + 1 - inset, y + radius + 1, ink, ink);
        mesh.draw(g);
    }

    public static void control(GuiGraphics g, int x, int y, int w, int h, Tone tone, float light) {
        if (w <= 0 || h <= 0 || tone == Tone.DISABLED) return;
        var pose = g.pose().last().pose();
        var mesh = QUADS.get();
        int cut = corner(w, h);
        int left = LoadoutFeedback.mix(light, tone.idle, tone.hotLeft);
        int right = LoadoutFeedback.mix(light * light, tone.hotRight & 0xFFFFFF, tone.hotRight);
        clipped(mesh, x, y, w, h, cut, left, right);
        if (light > 0f) {
            int accent = LoadoutFeedback.mix(light, tone.accent & 0xFFFFFF, tone.accent);
            // Reveal two opposing edges, with the far cut catching the light last.
            float span = w * light, stroke = Math.min(h, hairline(pose));
            rect(mesh, x, y + h - stroke, x + span, y + h, accent, accent & 0xFFFFFF);
            if (cut > 0) {
                int end = x + w;
                rect(mesh, end - cut - span * .5f, y, end - cut, y + stroke, accent & 0xFFFFFF, accent);
                mesh.vertex(end - cut, y, accent);
                mesh.vertex(end - cut, y + stroke, accent);
                mesh.vertex(end, y + cut + stroke, accent);
                mesh.vertex(end, y + cut, accent);
            }
        }
        mesh.draw(g);
    }

    static void press(GuiGraphics g, int x, int y, int w, int h, float strength) {
        if (w <= 0 || h <= 0) return;
        var mesh = QUADS.get();
        int shade = Math.round(85f * strength * strength) << 24 | 0x090D15;
        int glint = Math.round(200f * strength) << 24 | 0xECF4FF;
        clipped(mesh, x, y, w, h, corner(w, h), shade, shade);
        rect(mesh, x, y + h - 1, x + w, y + h, glint, glint);
        mesh.draw(g);
    }

    private static void clipped(Quads mesh, int x, int y, int w, int h,
                                float cut, int left, int right) {
        float shoulder = x + w - cut;
        int tint = LoadoutFeedback.mix(cut / w, right, left);
        rect(mesh, x, y, shoulder, y + h, left, tint);
        if (cut <= 0) return;
        mesh.vertex(shoulder, y, tint);
        mesh.vertex(shoulder, y + h, tint);
        mesh.vertex(x + w, y + h, right);
        mesh.vertex(x + w, y + cut, right);
    }

    static void row(GuiGraphics g, int x, int y, int w, int h, LoadoutFeedback feedback, int resting) {
        if (w <= 0 || h <= 0) return;
        float hover = feedback.interaction(), sweep = feedback.sweep();
        int left = LoadoutFeedback.mix(hover, resting, 0xFF246855);
        int right = LoadoutFeedback.mix(hover * hover, resting & 0xFFFFFF, 0xAF2A486B);
        float end = x + w, bottom = y + h;
        var pose = g.pose().last().pose();
        var mesh = QUADS.get();
        // A single four-colour quad would leave a diagonal seam across the artwork.
        // Interpolate in strips within one draw, keeping the light under the name.
        int top = LoadoutFeedback.mix(.22f + .66f * hover, left & 0xFFFFFF, left);
        float from = x;
        int topLeft = top, bottomLeft = left;
        for (int i = 1; i <= 4; i++) {
            float t = i * .25f;
            float to = x + w * t;
            // At rest the wash fades early. Focus carries the colour across the row.
            float fade = t + .65f * t * (1f - t) * (1f - hover);
            int topRight = LoadoutFeedback.mix(fade, top, right & 0xFFFFFF);
            int bottomRight = LoadoutFeedback.mix(fade, left, right);
            mesh.vertex(from, y, topLeft);
            mesh.vertex(from, bottom, bottomLeft);
            mesh.vertex(to, bottom, bottomRight);
            mesh.vertex(to, y, topRight);
            from = to;
            topLeft = topRight;
            bottomLeft = bottomRight;
        }

        // The light runs under the artwork, then dissolves into the printed dots.
        if (sweep < 1f) {
            float span = w * .22f, rake = Math.min(h * .44f, w * .15f);
            float edge = x + span + rake + (w - span - rake) * sweep;
            int tint = (Math.round(48f * (1f - sweep * sweep)) << 24) | 0xA4FFE0;
            mesh.vertex(edge - span, y, 0x00A4FFE0);
            mesh.vertex(edge - span - rake, bottom, 0x00A4FFE0);
            mesh.vertex(edge - rake, bottom, tint);
            mesh.vertex(edge, y, tint);
        }
        if (hover > 0f) {
            int ink = LoadoutFeedback.mix(hover, BackpackUi.ACTIVE_INK & 0xFFFFFF, BackpackUi.ACTIVE_INK);
            rect(mesh, x, y, x + w * hover, y + hairline(pose), ink, ink & 0xFFFFFF);
            float width = Math.min(w * .5f, h * 1.55f) * (.6f + .4f * hover);
            float depth = h * (.45f + .4f * hover);
            int rowIntervals = Mth.clamp(Math.round(h / 3.6f), 3, 13);
            int fullCount = Mth.clamp(Math.round(w / 9f), 4, 26);
            float dot = Mth.clamp(h / 36f, 1f, 1.25f);
            for (int row = 0; row <= rowIntervals; row++) {
                float span = 1f - row / (float) rowIntervals;
                float reach = .96f * span;
                int count = Math.max(1, Math.round(fullCount * reach));
                float falloff = span * span;
                int alpha = Math.round(hover * Mth.lerp(falloff, 16f, 105f));
                int color = (alpha << 24) | (BackpackUi.INFO & 0xFFFFFF);
                float offset = (row & 1) == 0 ? .25f : .75f;
                // The last row is one dot flush with the corner, wholly inside the button.
                stipple(mesh, end, y, Math.max(dot, width * reach), Math.max(dot, depth * reach),
                        count, offset, dot, color);
            }
        }
        mesh.draw(g);
    }

    private static void stipple(Quads mesh, float end, float y,
                                float width, float depth, int count, float offset, float dot, int color) {
        for (int i = 0; i < count; i++) {
            float along = (i + offset) / count;
            float dx = end - width + (width - dot) * along;
            float dy = y + (depth - dot) * along;
            rect(mesh, dx, dy, dx + dot, dy + dot, color, color);
        }
    }

    private static void rect(Quads mesh, float x, float y, float right, float bottom,
                             int leftTint, int rightTint) {
        mesh.vertex(x, y, leftTint);
        mesh.vertex(x, bottom, leftTint);
        mesh.vertex(right, bottom, rightTint);
        mesh.vertex(right, y, rightTint);
    }

    static void horizontalGradient(GuiGraphics g, int x, int y, int w, int h, int left, int right) {
        if (w <= 0 || h <= 0) return;
        var mesh = QUADS.get();
        rect(mesh, x, y, x + w, y + h, left, right);
        mesh.draw(g);
    }

    static void cutPlate(GuiGraphics g, int x, int y, int w, int h,
                         int topLeftInset, int bottomRightInset, int ink) {
        var mesh = QUADS.get();
        mesh.vertex(x + Mth.clamp(topLeftInset, 0, w), y, ink);
        mesh.vertex(x, y + h, ink);
        mesh.vertex(x + w - Mth.clamp(bottomRightInset, 0, w), y + h, ink);
        mesh.vertex(x + w, y, ink);
        mesh.draw(g);
    }

    // ArcCanvas copies the arrays when recording. Reuse the staging space for the next plate.
    private static final ThreadLocal<Quads> QUADS = ThreadLocal.withInitial(Quads::new);

    private static final class Quads {
        // Four strips, a sweep, a highlight and at most 14 rows of 26 dots.
        private static final int CAPACITY = 6 + 14 * 26;
        private final float[] positions = new float[CAPACITY * 8];
        private final int[] colors = new int[CAPACITY * 4];
        private final short[] indices = new short[CAPACITY * 6];
        private int count;

        Quads() {
            for (int i = 0; i < CAPACITY; i++) {
                short first = (short) (i * 4);
                int base = i * 6;
                indices[base] = indices[base + 3] = first;
                indices[base + 1] = (short) (first + 1);
                indices[base + 2] = indices[base + 4] = (short) (first + 2);
                indices[base + 5] = (short) (first + 3);
            }
        }

        void vertex(float x, float y, int color) {
            positions[2 * count] = x;
            positions[2 * count + 1] = y;
            colors[count++] = color;
        }

        void draw(GuiGraphics g) {
            int vertices = count;
            count = 0;
            Paint paint = Paint.obtain();
            try {
                paint.setColor(0xFFFFFFFF);
                UiCanvas.of(g).canvas().drawVertices(Canvas.VertexMode.TRIANGLES, vertices * 2,
                        positions, 0, null, 0, colors, 0, indices, 0, vertices / 4 * 6, null, paint);
            } finally {
                paint.recycle();
            }
        }
    }
}
