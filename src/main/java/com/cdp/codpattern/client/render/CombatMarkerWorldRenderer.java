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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/** One batch of head markers, measured in physical screen pixels regardless of GUI scale. */
public final class CombatMarkerWorldRenderer {
    private static final int LIGHT_RADIUS = 9;
    private static final float ALLY_DOT_RADIUS = 4f;
    private static final int ALLY_DOT_Y = -9;
    private static final int BAR_WIDTH = 152;
    private static final int BAR_HEIGHT = 6;
    private static final int BAR_NAME_GAP = 2;
    private static final RadialGradient END_LIGHT = new RadialGradient(0, 0, LIGHT_RADIUS,
            0x26FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP, null);
    private static final Style NAME_STYLE = Style.EMPTY.withBold(true);
    private static final MarkerStyle ALLY = new MarkerStyle(0xB40D2033, 0x90051524, 0xFF308FFF,
            ALLY_DOT_Y - 23, 1.8f, 0xFF40A5FF);
    private static final MarkerStyle ENEMY = new MarkerStyle(0xC0FFFFFF, 0xBE270D15, 0xFFFF343E,
            -26, 2f, 0xFFFF484D);

    private record MarkerStyle(int border, int background, int fill,
                               int nameTop, float textScale, int textColor) {}

    private record Label(int x, int y, String name, MarkerStyle style) {}

    private final List<Label> labels = new ArrayList<>();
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
        drawMarker(viewProjection, relative, player, teammate, health, partialTick, player.getScoreboardName());
    }

    /** Submit a visible hostile mob to this frame's batch. The mode controls visibility and line of sight. */
    public void drawEnemy(Matrix4fc viewProjection, Vec3 relative, LivingEntity entity) {
        drawMarker(viewProjection, relative, entity, false, null, 0, entity.getDisplayName().getString());
    }

    private void drawMarker(Matrix4fc viewProjection, Vec3 relative, LivingEntity entity, boolean teammate,
                            @Nullable PlayerHealthBar health, float partialTick, String label) {
        viewProjection.transform(clip.set((float) relative.x, (float) relative.y, (float) relative.z, 1f));
        if (!(clip.w > .05f) || Math.abs(clip.z) > clip.w) return;
        int x = Math.round(halfWidth * (1 + clip.x / clip.w));
        int y = Math.round(halfHeight * (1 - clip.y / clip.w));
        var style = teammate ? ALLY : ENEMY;
        labels.add(new Label(x, y, label, style));
        if (teammate && health == null) return;
        position(x, y);
        var ui = UiCanvas.of(graphics);
        float scale = PlayerHealthBar.distanceScale(relative.length());
        if (health != null) {
            drawBar(ui, style, scale, health.ratio(), health.trailRatio(partialTick));
        } else {
            // A replacement entity can arrive between tick and render. Focus alone owns enemy visibility.
            float current = PlayerHealthBar.fraction(entity.getHealth(), entity.getMaxHealth());
            drawBar(ui, style, scale, current, current);
        }
    }

    private void position(int x, int y) {
        graphics.pose().last().pose().translation(x * pixel, y * pixel, 0).scale(pixel, pixel, 1);
    }

    /** A nearby player's bar must never paint over a name or a friendly dot. */
    public void drawLabels() {
        var ui = UiCanvas.of(graphics);
        for (var label : labels) {
            position(label.x, label.y);
            if (label.style == ALLY) drawAllyDot(ui.canvas());
            drawName(ui, label.name, label.style);
        }
        labels.clear();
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

    private static void drawBar(UiCanvas ui, MarkerStyle style, float scale, float current, float trail) {
        // Anchor to the name and snap to physical pixels so the fine outline never drops out.
        int width = 2 * Math.round(BAR_WIDTH * .5f * scale);
        int height = Math.round(BAR_HEIGHT * scale);
        int left = -width / 2;
        int bottom = style.nameTop - BAR_NAME_GAP;
        int top = bottom - height;
        if (style == ENEMY) {
            Canvas canvas = ui.canvas();
            Paint light = Paint.obtain();
            try {
                light.setShader(END_LIGHT);
                endLight(canvas, light, left - 1, top + height * .5f, scale);
                endLight(canvas, light, -left + 1, top + height * .5f, scale);
            } finally {
                light.recycle();
            }
        }
        ui.renderOutline(left - 1, top - 1, width + 2, height + 2, style.border);
        ui.fill(left, top, left + width, bottom, style.background);
        int edge = left + Math.max(current > 0 ? 1 : 0, Math.round(width * current));
        int previous = left + Math.round(width * trail);
        if (previous > edge) ui.fill(edge, top, previous, bottom, PlayerHealthBar.TRAIL_COLOR);
        ui.fill(left, top, edge, bottom, style.fill);
    }

    private static void endLight(Canvas canvas, Paint light, float x, float y, float scale) {
        canvas.save();
        try {
            canvas.translate(x, y);
            canvas.scale(scale, .65f * scale);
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
            float scaleX = Math.min(style.textScale, (float) BAR_WIDTH / Math.max(1, width));
            pose.scale(scaleX, style.textScale, 1);
            float x = -width * .5f;
            ui.drawString(font, label, x + .5f, .65f, 0xE0000810, false);
            ui.drawString(font, label, x, 0, style.textColor, false);
        } finally {
            pose.popPose();
        }
    }
}
