package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.Vec3;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;

/** A private north-up heightmap. Never requests terrain or borrows the match map's texture. */
final class DeploymentNavigator implements AutoCloseable {
    private static final ResourceLocation IMAGE = ResourceLocation.fromNamespaceAndPath("codpattern", "deploy/navigation");
    private static final int SIDE = 96, ROWS = 4, STEP = 2;
    static final int SIZE = 116;
    private final BlockPos.MutableBlockPos sample = new BlockPos.MutableBlockPos();
    private DynamicTexture texture;
    private int x0, z0, row, x, y;

    void anchor(int right, int top) {
        x = right - SIZE - 14;
        y = top + 7;
    }

    void tick(ClientLevel level, Vec3 eye) {
        if (level == null) return;
        int originX = (Mth.floor(eye.x) & ~31) - SIDE * STEP / 2 + 16;
        int originZ = (Mth.floor(eye.z) & ~31) - SIDE * STEP / 2 + 16;
        boolean changed = texture == null || originX != x0 || originZ != z0;
        if (texture == null) {
            texture = new DynamicTexture(SIDE, SIDE, false);
            texture.setFilter(false, false);
            Minecraft.getInstance().getTextureManager().register(IMAGE, texture);
        }
        var pixels = texture.getPixels();
        if (pixels == null) return;
        if (changed) {
            x0 = originX;
            z0 = originZ;
            row = 0;
            pixels.fillRect(0, 0, SIDE, SIDE, 0xFF211911);
        }
        // Limit CPU work while the camera crosses multiple chunk boundaries in one second.
        int lines = changed ? ROWS * 2 : ROWS;
        for (int i = 0; i < lines; i++, row = (row + 1) % SIDE) {
            int z = z0 + row * STEP;
            for (int col = 0; col < SIDE; col++) {
                int x = x0 + col * STEP;
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                int color = 0xFF211911;
                if (chunk != null) {
                    int h = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
                    if (h >= level.getMinBuildHeight()) {
                        var state = chunk.getBlockState(sample.set(x, h, z));
                        var base = state.getMapColor(level, sample);
                        if (base != MapColor.NONE) color = base.calculateRGBColor(MapColor.Brightness.NORMAL);
                    }
                }
                pixels.setPixelRGBA(col, row, color);
            }
        }
        texture.upload();
    }

    boolean hit(double mx, double my) {
        return mx >= x && mx < x + SIZE + 8 && my >= y && my < y + SIZE + 8;
    }

    void locate(DeploymentViewport viewport, double mx, double my) {
        var level = Minecraft.getInstance().level;
        if (level == null || texture == null || mx < x + 4 || my < y + 4
                || mx >= x + SIZE + 4 || my >= y + SIZE + 4) return;
        double xx = x0 + (mx - x - 4) * SIDE * STEP / SIZE;
        double zz = z0 + (my - y - 4) * SIDE * STEP / SIZE;
        viewport.locate(xx, zz); // The camera checks hasChunkAt and reports unavailable destinations.
    }

    private int u(double world) { return x + 4 + Mth.floor((world - x0) * SIZE / (SIDE * STEP)); }
    private int v(double world) { return y + 4 + Mth.floor((world - z0) * SIZE / (SIDE * STEP)); }

    void render(GuiGraphics g, Font font, DeploymentViewport viewport, DeploymentSnapshot data) {
        if (texture == null) return;
        g.fill(x, y, x + SIZE + 8, y + SIZE + 8, BAR);
        g.blit(IMAGE, x + 4, y + 4, SIZE, SIZE, 0, 0, SIDE, SIDE, SIDE, SIDE);
        var level = Minecraft.getInstance().level;
        if (data != null && level != null && data.dimension().equals(level.dimension().location().toString())) {
            int ax = u(data.first().getX()), bx = u(data.second().getX());
            int az = v(data.first().getZ()), bz = v(data.second().getZ());
            int left = Math.max(x + 4, Math.min(ax, bx)), right = Math.min(x + 4 + SIZE, Math.max(ax, bx));
            int top = Math.max(y + 4, Math.min(az, bz)), bottom = Math.min(y + 4 + SIZE, Math.max(az, bz));
            if (right > left && bottom > top) g.renderOutline(left, top, right - left, bottom - top, GOLD);
        }
        int px = u(viewport.position().x), pz = v(viewport.position().z);
        float yaw = (float) Math.toRadians(viewport.yaw());
        for (int i = 2; i <= 9; i++) {
            int dx = px - Math.round(Mth.sin(yaw) * i), dz = pz + Math.round(Mth.cos(yaw) * i);
            g.fill(dx, dz, dx + 2, dz + 2, WHITE);
        }
        g.fill(px - 3, pz - 3, px + 4, pz + 4, BAR);
        g.fill(px - 2, pz - 2, px + 3, pz + 3, BLUE);
        g.drawString(font, "N", x + 8, y + 8, WHITE);
    }

    @Override public void close() {
        if (texture != null) Minecraft.getInstance().getTextureManager().release(IMAGE);
        texture = null;
    }
}
