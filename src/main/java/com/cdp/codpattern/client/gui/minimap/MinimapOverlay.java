package com.cdp.codpattern.client.gui.minimap;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.mojang.math.Axis;
import icyllis.modernui.graphics.Paint;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.client.gui.overlay.ForgeGui;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

public final class MinimapOverlay {
    private static final int FRAME = 0xBE758887;
    private static final ResourceLocation OUTSIDE =
            ResourceLocation.fromNamespaceAndPath(CodPatternConstants.MOD_ID, "textures/gui/minimap/outside.png");
    private static final int PATTERN_SIZE = 120;
    private static final ResourceLocation STATIC =
            ResourceLocation.fromNamespaceAndPath(CodPatternConstants.MOD_ID, "textures/gui/minimap/interference.png");
    private static final MinimapTerrain TERRAIN = new MinimapTerrain();

    private MinimapOverlay() {}

    public static void reset() {
        TERRAIN.close();
    }

    public static void tick() {
        var client = Minecraft.getInstance();
        if (MinimapClient.visibleBounds(client.getWindow().getGuiScaledHeight()).isEmpty() || MinimapClient.jammed()) {
            reset();
            return;
        }
        TERRAIN.tick(client.level, MinimapClient.arena());
    }

    public static void draw(ForgeGui gui, GuiGraphics graphics, float partialTick, int width, int height) {
        var bounds = MinimapClient.visibleBounds(height).orElse(null);
        if (bounds == null) return;
        var client = Minecraft.getInstance();
        var arena = MinimapClient.arena();
        var player = client.player;
        if (player == null || client.level == null || arena == null) return;
        if (MinimapClient.jammed()) {
            interference(client, graphics, bounds);
            return;
        }

        // A display request or a change of arena can arrive between ticks.
        if (!TERRAIN.readyFor(arena)) TERRAIN.tick(client.level, arena);
        var position = player.getPosition(partialTick);
        float rotation = 180f - player.getViewYRot(partialTick);
        int side = bounds.side();
        float centerX = bounds.x() + side / 2f, centerY = bounds.y() + side / 2f;
        int originX = Mth.floor(position.x), originZ = Mth.floor(position.z);
        float pixelsPerBlock = MinimapClient.pixelsPerBlock();
        var projection = new MinimapProjection(position.x, position.z, centerX, centerY, rotation, pixelsPerBlock);
        UiCanvas.of(graphics).enableScissor(bounds.x() + 1, bounds.y() + 1, bounds.x() + side - 1, bounds.bottom() - 1);
        try {
            UiCanvas.of(graphics).fill(bounds.x(), bounds.y(), bounds.x() + side, bounds.bottom(), MinimapTerrain.BELOW);
            var pose = graphics.pose();
            pose.pushPose();
            try {
                pose.translate(centerX, centerY, 0);
                pose.mulPose(Axis.ZP.rotationDegrees(rotation));
                // The terrain cache stays in blocks. Marker positions share this scale, glyphs stay in GUI pixels.
                pose.scale(pixelsPerBlock, pixelsPerBlock, 1);
                pose.translate(originX - position.x, originZ - position.z, 0);
                TERRAIN.draw(graphics, originX, originZ);
                drawScanLines(graphics, arena, originX, originZ, side, client.level.getGameTime(), partialTick);
            } finally {
                pose.popPose();
            }
            drawMarkers(graphics, bounds, arena, projection, rotation, client.level.getGameTime(), partialTick);
            drawOutside(graphics, bounds, arena, projection, originX, originZ, rotation, pixelsPerBlock);
            if (player.isAlive() && !player.isSpectator()) {
                pose.pushPose();
                try {
                    pose.translate(centerX, centerY, 4);
                    arrow(graphics, 0xFFF4F5EB);
                } finally {
                    pose.popPose();
                }
            }
        } finally {
            UiCanvas.of(graphics).disableScissor();
        }
        UiCanvas.of(graphics).renderOutline(bounds.x(), bounds.y(), side, side, FRAME);
    }

    private static void drawScanLines(GuiGraphics graphics, MinimapData.Arena arena, int originX, int originZ,
                                      int side, long tick, float partialTick) {
        int left = Math.max(-side, arena.minX() - originX), right = Math.min(side, arena.maxX() - originX);
        if (left >= right) return;
        for (var layer : MinimapClient.layers()) {
            float progress = layer.scan() == null ? -1 : layer.scan().progress(tick, partialTick);
            if (progress < 0) continue;
            int z = arena.minZ() - originZ + Math.round(progress * (arena.maxZ() - arena.minZ() - 1));
            if (z >= -side && z < side) UiCanvas.of(graphics).fill(left, z, right, z + 1, 0x8E61998C);
        }
    }

    record Contact(MinimapData.Marker marker, int color) {}

    static List<Contact> contacts(MinimapData.Arena arena, Collection<MinimapData.Layer> layers,
                                  long tick, float partialTick) {
        var contacts = new ArrayList<Contact>();
        // A legacy radar and a mode can publish the same objective independently.
        var objectives = layers.size() > 1 ? new HashSet<MinimapData.Marker>() : null;
        for (var layer : layers) {
            float progress = layer.scan() == null ? -1 : layer.scan().progress(tick, partialTick);
            for (var marker : layer.markers()) {
                if (marker.x() < arena.minX() || marker.x() >= arena.maxX()
                        || marker.z() < arena.minZ() || marker.z() >= arena.maxZ()) continue;
                if (objectives != null && MinimapData.OBJECTIVE.equals(marker.type()) && !marker.style().scanContact()
                        && !objectives.add(marker)) continue;
                int color = marker.style().color();
                if (marker.style().scanContact()) {
                    if (progress < 0) continue;
                    int alpha = Math.round((color >>> 24) * (1f - .8f * progress));
                    color = (alpha << 24) | (color & 0xFFFFFF);
                }
                contacts.add(new Contact(marker, color));
            }
        }
        contacts.sort(Comparator.comparingInt(contact -> contact.marker().style().order()));
        return contacts;
    }

    private static void drawMarkers(GuiGraphics graphics, MinimapClient.Bounds bounds, MinimapData.Arena arena,
                                    MinimapProjection projection, float rotation, long tick, float partialTick) {
        for (var contact : contacts(arena, MinimapClient.layers(), tick, partialTick)) {
            var marker = contact.marker();
            var style = marker.style();
            float angle = style.rotatesWithWorld() ? rotation + marker.yaw() + 180f : marker.yaw();
            var frame = new MinimapData.MarkerFrame(projection.x(marker.x(), marker.z()),
                    projection.y(marker.x(), marker.z()), angle, partialTick, contact.color());
            var renderer = MinimapClient.renderer(marker.type());
            if (renderer != null && !renderer.visible(marker, frame)) continue;
            var pose = graphics.pose();
            pose.pushPose();
            try {
                pose.translate(frame.guiX(), frame.guiY(), 0);
                pose.mulPose(Axis.ZP.rotationDegrees(angle));
                pose.scale(style.scale(), style.scale(), 1);
                if (renderer == null) {
                    drawDefaultMarker(graphics, marker, contact.color());
                } else {
                    // Existing add-ons receive a GuiGraphics with its own clip, independent of the Modern UI clip.
                    UiCanvas.flush();
                    graphics.enableScissor(bounds.x() + 1, bounds.y() + 1, bounds.right() - 1, bounds.bottom() - 1);
                    try {
                        renderer.draw(graphics, marker, frame);
                    } finally {
                        graphics.disableScissor();
                    }
                }
            } finally {
                pose.popPose();
            }
        }
    }

    private static void drawDefaultMarker(GuiGraphics graphics, MinimapData.Marker marker, int color) {
        var type = marker.type();
        if (type.equals(MinimapData.OBJECTIVE)) {
            int halfWidth = Math.max(4, Minecraft.getInstance().font.width(marker.label()) / 2 + 1);
            UiCanvas.of(graphics).fill(-halfWidth, -5, halfWidth + 1, 5, 0xD1192327);
        } else if (type.equals(MinimapData.ALLY)) {
            arrow(graphics, color);
        } else if (type.equals(MinimapData.ENEMY) || type.equals(MinimapData.TRACKED)) {
            if (type.equals(MinimapData.TRACKED)) UiCanvas.of(graphics).renderOutline(-4, -4, 9, 9, color);
            var pose = graphics.pose();
            pose.pushPose();
            pose.mulPose(Axis.ZP.rotationDegrees(45));
            UiCanvas.of(graphics).fill(-2, -2, 2, 2, color);
            pose.popPose();
        } else {
            UiCanvas.of(graphics).fill(-2, -2, 3, 3, color);
        }
        if (!marker.label().getString().isEmpty()) {
            UiCanvas.of(graphics).drawCenteredString(Minecraft.getInstance().font, marker.label(), 0,
                    type.equals(MinimapData.OBJECTIVE) ? -4 : 4, color);
        }
    }

    private static void arrow(GuiGraphics graphics, int color) {
        UiCanvas.of(graphics).fill(-1, -4, 1, 3, color);
        UiCanvas.of(graphics).fill(-2, -1, 2, 2, color);
        UiCanvas.of(graphics).fill(-3, 1, 3, 3, color);
    }

    /** Cover all pixels outside the rotated arena, including glyphs that straddle an edge.
     * Texture coordinates come from the projected viewport, so the stripes never rotate or scroll. */
    private static void drawOutside(GuiGraphics graphics, MinimapClient.Bounds bounds, MinimapData.Arena arena,
                                    MinimapProjection projection, int originX, int originZ,
                                    float rotation, float pixelsPerBlock) {
        int side = bounds.side();
        int x0 = originX - side, z0 = originZ - side, x1 = originX + side, z1 = originZ + side;
        int left = Mth.clamp(arena.minX(), x0, x1), right = Mth.clamp(arena.maxX(), x0, x1);
        int top = Mth.clamp(arena.minZ(), z0, z1), bottom = Mth.clamp(arena.maxZ(), z0, z1);
        if (left == x0 && right == x1 && top == z0 && bottom == z1) return;

        var canvas = UiCanvas.of(graphics).canvas();
        var stripes = UiCanvas.image(OUTSIDE);
        if (stripes == null) return;
        Paint paint = Paint.obtain();
        int save = canvas.save();
        try {
            if (right > left && bottom > top) {
                float x = (float) projection.x(left, top), y = (float) projection.y(left, top);
                canvas.rotate(rotation, x, y);
                canvas.clipOutRect(x, y, x + (right - left) * pixelsPerBlock, y + (bottom - top) * pixelsPerBlock);
                canvas.rotate(-rotation, x, y);
            }
            paint.setFilter(false);
            float fraction = side / (float) PATTERN_SIZE;
            canvas.drawImage(stripes, 0, 0, stripes.getWidth() * fraction, stripes.getHeight() * fraction,
                    bounds.x(), bounds.y(), bounds.right(), bounds.bottom(), paint);
        } finally {
            canvas.restoreToCount(save);
            paint.recycle();
        }
    }

    private static void interference(Minecraft client, GuiGraphics graphics, MinimapClient.Bounds bounds) {
        int x = bounds.x(), y = bounds.y(), side = bounds.side();
        long now = Util.getMillis();
        int frame = (int) (now / 85 % 8), band = (int) (now / 28 % 6);
        UiCanvas.of(graphics).fill(x, y, x + side, y + side, 0xFF1C2227);
        UiCanvas.of(graphics).enableScissor(x + 1, y + 1, x + side - 1, y + side - 1);
        try {
            for (int part = 0; part < 6; part++) {
                int start = part * 64 / 6, end = (part + 1) * 64 / 6;
                int top = y + part * side / 6, bottom = y + (part + 1) * side / 6;
                int dx = part == band ? (frame % 2 == 0 ? -3 : 3) : (frame + part) % 3 - 1;
                UiCanvas.of(graphics).blit(STATIC, x - 3 + dx, top, side + 6, bottom - top, 0, frame * 64 + start,
                        64, end - start, 64, 512);
            }
            int stripe = y + (int) (now / 33 % side);
            UiCanvas.of(graphics).fill(x + 1, stripe, x + side - 1, stripe + 2, 0x267F8790);
            Component warning = Component.translatable("hud.codpattern.minimap.jammed");
            int pill = Math.min(side - 4, client.font.width(warning) + 9);
            int center = x + side / 2, baseline = y + side / 2;
            UiCanvas.of(graphics).fill(center - pill / 2, baseline - 7, center + (pill + 1) / 2, baseline + 7, 0xE5191D21);
            UiCanvas.of(graphics).drawCenteredString(client.font, warning, center, baseline - 4, 0xFFE8D7CE);
        } finally {
            UiCanvas.of(graphics).disableScissor();
        }
        UiCanvas.of(graphics).renderOutline(x, y, side, side, 0xCC8A7770);
    }
}
