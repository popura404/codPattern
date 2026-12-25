package com.cdp.codpattern.client.gui.screen.backpack;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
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
        var mesh = g.bufferSource().getBuffer(RenderType.gui());
        float inset = (1f - hairline(pose)) * .5f;
        rect(mesh, pose, x - radius, y + inset, x + radius + 1, y + 1 - inset, ink, ink);
        if (plus) rect(mesh, pose, x + inset, y - radius, x + 1 - inset, y + radius + 1, ink, ink);
        g.flush();
    }

    public static void control(GuiGraphics g, int x, int y, int w, int h, Tone tone, float light) {
        if (w <= 0 || h <= 0 || tone == Tone.DISABLED) return;
        var pose = g.pose().last().pose();
        var mesh = g.bufferSource().getBuffer(RenderType.gui());
        int cut = corner(w, h);
        int left = LoadoutFeedback.mix(light, tone.idle, tone.hotLeft);
        int right = LoadoutFeedback.mix(light * light, tone.hotRight & 0xFFFFFF, tone.hotRight);
        clipped(mesh, pose, x, y, w, h, cut, left, right);
        if (light > 0f) {
            int accent = LoadoutFeedback.mix(light, tone.accent & 0xFFFFFF, tone.accent);
            // Reveal two opposing edges, with the far cut catching the light last.
            float span = w * light, stroke = Math.min(h, hairline(pose));
            rect(mesh, pose, x, y + h - stroke, x + span, y + h, accent, accent & 0xFFFFFF);
            if (cut > 0) {
                int end = x + w;
                rect(mesh, pose, end - cut - span * .5f, y, end - cut, y + stroke, accent & 0xFFFFFF, accent);
                vertex(mesh, pose, end - cut, y, accent);
                vertex(mesh, pose, end - cut, y + stroke, accent);
                vertex(mesh, pose, end, y + cut + stroke, accent);
                vertex(mesh, pose, end, y + cut, accent);
            }
        }
        g.flush();
    }

    static void press(GuiGraphics g, int x, int y, int w, int h, float strength) {
        if (w <= 0 || h <= 0) return;
        var pose = g.pose().last().pose();
        var mesh = g.bufferSource().getBuffer(RenderType.gui());
        int shade = Math.round(85f * strength * strength) << 24 | 0x090D15;
        int glint = Math.round(200f * strength) << 24 | 0xECF4FF;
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

    static void row(GuiGraphics g, int x, int y, int w, int h, LoadoutFeedback feedback, int resting) {
        if (w <= 0 || h <= 0) return;
        float hover = feedback.interaction(), sweep = feedback.sweep();
        int left = LoadoutFeedback.mix(hover, resting, 0xFF246855);
        int right = LoadoutFeedback.mix(hover * hover, resting & 0xFFFFFF, 0xAF2A486B);
        float end = x + w, bottom = y + h;
        var pose = g.pose().last().pose();
        var mesh = g.bufferSource().getBuffer(RenderType.gui());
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
            vertex(mesh, pose, from, y, topLeft);
            vertex(mesh, pose, from, bottom, bottomLeft);
            vertex(mesh, pose, to, bottom, bottomRight);
            vertex(mesh, pose, to, y, topRight);
            from = to;
            topLeft = topRight;
            bottomLeft = bottomRight;
        }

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
        if (hover > 0f) {
            int ink = LoadoutFeedback.mix(hover, BackpackUi.ACTIVE_INK & 0xFFFFFF, BackpackUi.ACTIVE_INK);
            rect(mesh, pose, x, y, x + w * hover, y + hairline(pose), ink, ink & 0xFFFFFF);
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
