package com.cdp.codpattern.client.gui.screen.backpack;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/** A solid lower-left face with fine halftone dots over the transparent upper-right corner. */
public final class LoadoutPlate {
    private LoadoutPlate() {}

    public static void control(GuiGraphics g, int x, int y, int w, int h, float hover, int left, int right, int ink) {
        draw(g, x, y, w, h, h * .36f, hover, left, right, ink);
    }

    static void artwork(GuiGraphics g, int x, int y, int w, int h, float hover, int left, int right, int ink) {
        draw(g, x, y, w, h, h * .63f, hover, left, right, ink);
    }

    private static void draw(GuiGraphics g, int x, int y, int w, int h, float idleDepth, float hover,
                             int left, int right, int ink) {
        if (w <= 0 || h <= 0) return;
        float idleWidth = Math.min(w * .34f, h * 1.25f);
        float width = idleWidth * Mth.lerp(hover, 1f, 2.25f);
        float depth = Mth.lerp(hover, idleDepth, Math.min(h * .98f, idleDepth * 1.8f));
        float clearFraction = Mth.lerp(hover, .33f, .71f);
        int clear = right & 0x00FFFFFF;
        right = LoadoutFeedback.mix(.62f * hover, right, clear);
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
                int alpha = Math.round(inkAlpha * Mth.lerp(falloff * falloff, .085f, .34f));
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
