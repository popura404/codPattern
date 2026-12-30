package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.gui.overlay.HudBitmap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.Vec3;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;

/** A private north-up heightmap. Never requests terrain or borrows the match map's texture. */
final class DeploymentNavigator implements AutoCloseable {
    private static final int SIDE = 96, ROWS = 4, STEP = 2;
    private static final int EMPTY = 0xFF211911;
    static final int SIZE = 116;
    private final BlockPos.MutableBlockPos sample = new BlockPos.MutableBlockPos();
    private HudBitmap terrain;
    private int x0, z0, row, x, y;

    void anchor(int right, int top) {
        x = right - SIZE - 14;
        y = top + 7;
    }

    void tick(ClientLevel level, Vec3 eye) {
        if (level == null) return;
        int originX = (Mth.floor(eye.x) & ~31) - SIDE * STEP / 2 + 16;
        int originZ = (Mth.floor(eye.z) & ~31) - SIDE * STEP / 2 + 16;
        boolean changed = terrain == null || originX != x0 || originZ != z0;
        if (terrain == null) terrain = new HudBitmap(SIDE, SIDE);
        if (changed) {
            x0 = originX;
            z0 = originZ;
            row = 0;
            for (int j = 0; j < SIDE; j++)
                for (int i = 0; i < SIDE; i++) terrain.set(i, j, EMPTY);
        }
        // Limit CPU work while the camera crosses multiple chunk boundaries in one second.
        int lines = changed ? ROWS * 2 : ROWS;
        for (int i = 0; i < lines; i++, row = (row + 1) % SIDE) {
            int z = z0 + row * STEP;
            for (int col = 0; col < SIDE; col++) {
                int x = x0 + col * STEP;
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                int color = EMPTY;
                if (chunk != null) {
                    int h = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
                    if (h >= level.getMinBuildHeight()) {
                        var state = chunk.getBlockState(sample.set(x, h, z));
                        var base = state.getMapColor(level, sample);
                        if (base != MapColor.NONE) color = base.calculateRGBColor(MapColor.Brightness.NORMAL);
                    }
                }
                terrain.set(col, row, color);
            }
        }
    }

    boolean hit(double mx, double my) {
        return mx >= x && mx < x + SIZE + 8 && my >= y && my < y + SIZE + 8;
    }

    void locate(DeploymentViewport viewport, double mx, double my) {
        var level = Minecraft.getInstance().level;
        if (level == null || terrain == null || mx < x + 4 || my < y + 4
                || mx >= x + SIZE + 4 || my >= y + SIZE + 4) return;
        double xx = x0 + (mx - x - 4) * SIDE * STEP / SIZE;
        double zz = z0 + (my - y - 4) * SIDE * STEP / SIZE;
        viewport.locate(xx, zz); // The camera checks hasChunkAt and reports unavailable destinations.
    }

    private int u(double world) { return x + 4 + Mth.floor((world - x0) * SIZE / (SIDE * STEP)); }
    private int v(double world) { return y + 4 + Mth.floor((world - z0) * SIZE / (SIDE * STEP)); }

    void render(GuiGraphics g, Font font, DeploymentViewport viewport, DeploymentSnapshot data) {
        if (terrain == null) return;
        var ui = UiCanvas.of(g);
        ui.fill(x, y, x + SIZE + 8, y + SIZE + 8, BAR);
        terrain.draw(ui.canvas(), 0, 0, SIDE, SIDE, x + 4, y + 4, SIZE, SIZE, false, 1f);
        var level = Minecraft.getInstance().level;
        if (data != null && level != null && data.dimension().equals(level.dimension().location().toString())) {
            int ax = u(data.first().getX()), bx = u(data.second().getX());
            int az = v(data.first().getZ()), bz = v(data.second().getZ());
            int left = Math.max(x + 4, Math.min(ax, bx)), right = Math.min(x + 4 + SIZE, Math.max(ax, bx));
            int top = Math.max(y + 4, Math.min(az, bz)), bottom = Math.min(y + 4 + SIZE, Math.max(az, bz));
            if (right > left && bottom > top) ui.renderOutline(left, top, right - left, bottom - top, GOLD);
        }
        int px = u(viewport.position().x), pz = v(viewport.position().z);
        float yaw = (float) Math.toRadians(viewport.yaw());
        for (int i = 2; i <= 9; i++) {
            int dx = px - Math.round(Mth.sin(yaw) * i), dz = pz + Math.round(Mth.cos(yaw) * i);
            ui.fill(dx, dz, dx + 2, dz + 2, WHITE);
        }
        ui.fill(px - 3, pz - 3, px + 4, pz + 4, BAR);
        ui.fill(px - 2, pz - 2, px + 3, pz + 3, BLUE);
        ui.drawString(font, "N", x + 8, y + 8, WHITE, true);
    }

    @Override public void close() {
        if (terrain != null) terrain.close();
        terrain = null;
    }
}
