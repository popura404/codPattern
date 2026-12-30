package com.cdp.codpattern.client.render;

import com.cdp.codpattern.client.PlayerHealthBar;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import icyllis.modernui.graphics.Canvas;
import icyllis.modernui.graphics.Paint;
import icyllis.modernui.graphics.RadialGradient;
import icyllis.modernui.graphics.Shader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

import javax.annotation.Nullable;

/** One batch of head markers, measured in physical screen pixels regardless of GUI scale. */
public final class CombatMarkerWorldRenderer {
    private static final int LIGHT_RADIUS = 9;
    private static final float ALLY_DOT_RADIUS = 4f;
    private static final int ALLY_DOT_Y = -9;
    private static final int BAR_HEIGHT = 5;
    private static final RadialGradient END_LIGHT = new RadialGradient(0, 0, LIGHT_RADIUS,
            0x26FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP, null);
    private static final Style NAME_STYLE = Style.EMPTY.withBold(true);
    private static final MarkerStyle ALLY = new MarkerStyle(84, ALLY_DOT_Y - 30, 0xB40D2033, 0x90051524, 0xFF308FFF, 0xFFB6E3FF,
            ALLY_DOT_Y - 23, 1.8f, 0xFF40A5FF);
    private static final MarkerStyle ENEMY = new MarkerStyle(136, -33, 0xC0FFFFFF, 0xBE270D15, 0xFFFF343E, 0xFFFFB9B6,
            -26, 2f, 0xFFFF484D);

    private record MarkerStyle(int width, int top, int border, int background, int fill, int loss,
                               int nameTop, float textScale, int textColor) {}

    private final GuiGraphics graphics;
    private final Font font;
    private final float halfWidth;
    private final float halfHeight;
    private final float pixel;
    private final Vector4f clip = new Vector4f();

    public CombatMarkerWorldRenderer(Minecraft minecraft) {
        graphics = new GuiGraphics(minecraft, minecraft.renderBuffers().bufferSource());
        font = minecraft.font;
        var window = minecraft.getWindow();
        halfWidth = window.getWidth() * .5f;
        halfHeight = window.getHeight() * .5f;
        pixel = (float) (1.0 / window.getGuiScale());
    }

    public void draw(Matrix4fc viewProjection, Vec3 relative, Player player, boolean teammate,
                     @Nullable PlayerHealthBar health, float partialTick) {
        viewProjection.transform(clip.set((float) relative.x, (float) relative.y, (float) relative.z, 1f));
        if (!(clip.w > .05f) || Math.abs(clip.z) > clip.w) return;
        float x = halfWidth * (1 + clip.x / clip.w);
        float y = halfHeight * (1 - clip.y / clip.w);
        graphics.pose().last().pose().translation(Math.round(x) * pixel, Math.round(y) * pixel, 0)
                .scale(pixel, pixel, 1);
        var style = teammate ? ALLY : ENEMY;
        var ui = UiCanvas.of(graphics);
        if (teammate) drawAllyDot(ui.canvas());
        if (health != null) {
            drawBar(ui, style, health.ratio(), health.trailRatio(partialTick));
        } else if (!teammate) {
            // A replacement entity can arrive between tick and render. Focus alone owns enemy visibility.
            float current = PlayerHealthBar.fraction(player.getHealth(), player.getMaxHealth());
            drawBar(ui, style, current, current);
        }
        drawName(ui, player.getScoreboardName(), style);
    }

    private static void drawAllyDot(Canvas canvas) {
        Paint dot = Paint.obtain();
        try {
            dot.setAntiAlias(true);
            dot.setColor(0xCE071C31);
            canvas.drawCircle(0, ALLY_DOT_Y, ALLY_DOT_RADIUS + 1f, dot);
            dot.setColor(0xFF299AFF);
            canvas.drawCircle(0, ALLY_DOT_Y, ALLY_DOT_RADIUS, dot);
        } finally {
            dot.recycle();
        }
    }

    private static void drawBar(UiCanvas ui, MarkerStyle style, float current, float trail) {
        int left = -style.width / 2;
        int bottom = style.top + BAR_HEIGHT;
        if (style == ENEMY) {
            Canvas canvas = ui.canvas();
            Paint light = Paint.obtain();
            try {
                light.setShader(END_LIGHT);
                endLight(canvas, light, left - 1, style.top + BAR_HEIGHT * .5f);
                endLight(canvas, light, -left + 1, style.top + BAR_HEIGHT * .5f);
            } finally {
                light.recycle();
            }
        }
        ui.renderOutline(left - 1, style.top - 1, style.width + 2, BAR_HEIGHT + 2, style.border);
        ui.fill(left, style.top, left + style.width, bottom, style.background);
        int edge = left + Math.max(current > 0 ? 1 : 0, Math.round(style.width * current));
        int previous = left + Math.round(style.width * trail);
        if (previous > edge) ui.fill(edge, style.top, previous, bottom, style.loss);
        ui.fill(left, style.top, edge, bottom, style.fill);
    }

    private static void endLight(Canvas canvas, Paint light, float x, float y) {
        canvas.save();
        try {
            canvas.translate(x, y);
            canvas.scale(1f, .65f);
            canvas.drawRect(-LIGHT_RADIUS, -LIGHT_RADIUS, LIGHT_RADIUS, LIGHT_RADIUS, light);
        } finally {
            canvas.restore();
        }
    }

    private void drawName(UiCanvas ui, String name, MarkerStyle style) {
        if (name == null || name.isBlank()) return;
        var label = FormattedCharSequence.forward(name, NAME_STYLE);
        int width = font.width(label);
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(0, style.nameTop, 0);
            float scaleX = Math.min(style.textScale, 152f / Math.max(1, width));
            pose.scale(scaleX, style.textScale, 1);
            float x = -width * .5f;
            ui.drawString(font, label, x + .5f, .65f, 0xE0000810, false);
            ui.drawString(font, label, x, 0, style.textColor, false);
        } finally {
            pose.popPose();
        }
    }
}
