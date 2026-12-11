package com.cdp.codpattern.client.gui.screen.backpack;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/** Small controls have a clipped corner. Only the larger rows carry the halftone print. */
public final class LoadoutPlate {
    // Inset the 45-degree edge by the same pixel as the horizontal and vertical edges.
    private static final float INNER_CUT_OFFSET = 2f - (float) Math.sqrt(2);

    private LoadoutPlate() {}

    public enum Tone {
        STANDARD(0xFF26383E, 0xFF435859, 0xFF30524C, 0xFF98D8BC),
        SELECTED(0xFFA2D9C2, 0xFFB7EAD1, 0xFFC3F3DB, 0xFFE2FFF0),
        REFIT(0xFF39362F, 0xFF8F785A, 0xFF564634, BackpackUi.AMBER),
        DANGER(0xFF3B292C, 0xFF905450, 0xFF643438, 0xFFFF988E),
        DISABLED(0xFF1D2A2E, 0xFF2A393C, 0xFF1D2A2E, 0xFF2A393C);

        private final int fill, rim, hotFill, hotRim;

        Tone(int fill, int rim, int hotFill, int hotRim) {
            this.fill = fill;
            this.rim = rim;
            this.hotFill = hotFill;
            this.hotRim = hotRim;
        }
    }

    private static int corner(int w, int h) {
        return Math.min(5, Math.min(w / 6, h / 4));
    }

    public static void control(GuiGraphics g, int x, int y, int w, int h, Tone tone, float light) {
        if (w <= 0 || h <= 0) return;
        var pose = g.pose().last().pose();
        var mesh = g.bufferSource().getBuffer(RenderType.gui());
        int cut = corner(w, h);
        int rim = LoadoutFeedback.mix(light, tone.rim, tone.hotRim);
        clipped(mesh, pose, x, y, w, h, cut, rim, rim);
        if (w > 2 && h > 2) {
            // Let the leading edge light up first, without shifting the label or hit area.
            int left = LoadoutFeedback.mix(light, tone.fill, tone.hotFill);
            int right = LoadoutFeedback.mix(light * light, tone.fill, tone.hotFill);
            clipped(mesh, pose, x + 1, y + 1, w - 2, h - 2, Math.max(0, cut - INNER_CUT_OFFSET),
                    left, LoadoutFeedback.mix(.12f, right, 0xFF102123));
        }
        g.flush();
    }

    static void press(GuiGraphics g, int x, int y, int w, int h, float strength) {
        if (w <= 0 || h <= 0) return;
        var pose = g.pose().last().pose();
        var mesh = g.bufferSource().getBuffer(RenderType.gui());
        int shade = Math.round(85f * strength * strength) << 24 | 0x081918;
        int glint = Math.round(200f * strength) << 24 | 0xDAFFEB;
        clipped(mesh, pose, x, y, w, h, corner(w, h), shade, shade);
        rect(mesh, pose, x, y + h - 1, x + w, y + h, glint, glint);
        g.flush();
    }

    private static void clipped(VertexConsumer mesh, Matrix4f pose, int x, int y, int w, int h,
                                float cut, int left, int right) {
        float shoulder = x + w - cut;
        int tint = LoadoutFeedback.mix(cut / w, right, left);
        rect(mesh, pose, x, y, shoulder, y + h, left, tint);
        if (cut <= 0) return;
        vertex(mesh, pose, shoulder, y, tint);
        vertex(mesh, pose, shoulder, y + h, tint);
        vertex(mesh, pose, x + w, y + h, right);
        vertex(mesh, pose, x + w, y + cut, right);
    }

    static void row(GuiGraphics g, int x, int y, int w, int h, LoadoutFeedback feedback,
                    int left, int right, int ink) {
        if (w <= 0 || h <= 0) return;
        float idleDepth = h * .8f, hover = feedback.pointer(), sweep = feedback.sweep();
        float idleWidth = Math.min(w * .34f, h * 1.25f);
        float width = idleWidth * Mth.lerp(hover, 1f, 1.85f);
        float depth = Mth.lerp(hover, idleDepth, Math.min(h * .98f, idleDepth * 1.8f));
        float clearFraction = Mth.lerp(hover, .25f, .5f);
        int clear = right & 0x00FFFFFF;
        right = LoadoutFeedback.mix(.34f * hover, right, clear);
        float end = x + w, start = end - width, bottom = y + h;
        var pose = g.pose().last().pose();
        var mesh = g.bufferSource().getBuffer(RenderType.gui());
        // Carry the face alpha across the artwork; only the trailing section lets the backdrop through.
        int shoulder = (left & 0xFF000000) | (right & 0x00FFFFFF);
        rect(mesh, pose, x, y, start, bottom, left, shoulder);

        vertex(mesh, pose, start, y, shoulder);
        vertex(mesh, pose, start, bottom, shoulder);
        vertex(mesh, pose, end, bottom, right);
        vertex(mesh, pose, end, y + depth, right);
        vertex(mesh, pose, start, y, shoulder);
        vertex(mesh, pose, end, y + depth, right);
        vertex(mesh, pose, end, y + depth * clearFraction, clear);
        vertex(mesh, pose, end - width * clearFraction, y, clear);

        // The light runs under the artwork, then dissolves into the printed dots.
        if (sweep < 1f) {
            float span = w * .22f, rake = Math.min(h * .44f, w * .15f);
            float edge = x + span + rake + (w - span - rake) * sweep;
            int tint = (Math.round(48f * (1f - sweep * sweep)) << 24) | 0xA4FFE0;
            vertex(mesh, pose, edge - span, y, 0x00A4FFE0);
            vertex(mesh, pose, edge - span - rake, bottom, 0x00A4FFE0);
            vertex(mesh, pose, edge - rake, bottom, tint);
            vertex(mesh, pose, edge, y, tint);
        }
        int inkAlpha = ink >>> 24;
        if (inkAlpha > 0 && idleDepth >= 7f && idleWidth >= 14f) {
            // Keep the dot count stable as the corner opens. Short controls carry fewer rows.
            int rowIntervals = Mth.clamp(Math.round(idleDepth / 2.6f), 3, 13);
            int fullCount = Mth.clamp(Math.round(idleWidth / 2.7f), 4, 26);
            float dot = Mth.clamp(idleDepth / 28f, 1f, 1.25f);
            for (int row = 0; row <= rowIntervals; row++) {
                float span = 1f - row / (float) rowIntervals;
                float reach = .96f * span;
                int count = Math.max(1, Math.round(fullCount * reach));
                float falloff = span * span;
                int alpha = Math.round(inkAlpha * Mth.lerp(falloff, .075f, .52f));
                int color = (alpha << 24) | (ink & 0x00FFFFFF);
                float offset = (row & 1) == 0 ? .25f : .75f;
                // The last row is one dot flush with the corner, wholly inside the button.
                stipple(mesh, pose, end, y, Math.max(dot, width * reach), Math.max(dot, depth * reach),
                        count, offset, dot, color);
            }
        }
        g.flush();
    }

    private static void stipple(VertexConsumer mesh, Matrix4f pose, float end, float y,
                                float width, float depth, int count, float offset, float dot, int color) {
        for (int i = 0; i < count; i++) {
            float along = (i + offset) / count;
            float dx = end - width + (width - dot) * along;
            float dy = y + (depth - dot) * along;
            rect(mesh, pose, dx, dy, dx + dot, dy + dot, color, color);
        }
    }

    private static void rect(VertexConsumer mesh, Matrix4f pose, float x, float y, float right, float bottom,
                             int leftTint, int rightTint) {
        vertex(mesh, pose, x, y, leftTint);
        vertex(mesh, pose, x, bottom, leftTint);
        vertex(mesh, pose, right, bottom, rightTint);
        vertex(mesh, pose, right, y, rightTint);
    }

    private static void vertex(VertexConsumer mesh, Matrix4f pose, float x, float y, int color) {
        mesh.vertex(pose, x, y, 0).color(color).endVertex();
    }
}
