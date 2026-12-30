package com.cdp.codpattern.client.gui.minimap;

import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.gui.overlay.HudBitmap;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;

final class MinimapTerrain {
    // A 112-pixel square reaches 80 blocks diagonally. Leave one more chunk for movement between ticks.
    private static final int MARGIN = 6 * 16;
    private static final int SIZE = MARGIN * 2 + 16;
    private static final int ROWS_PER_TICK = 8;
    private static final int WALL = 0xFFD8D8D8, OBSTACLE = 0xFF989898;
    private static final int FLOOR = 0xFF424242;
    static final int BELOW = 0xFF202020;
    private final BlockPos.MutableBlockPos column = new BlockPos.MutableBlockPos();
    private final MinimapHeight height = new MinimapHeight();
    private HudBitmap terrain;
    private ClientLevel level;
    private MinimapData.Arena sampledArena;
    private int originX, originZ, minX, minZ, maxX, maxZ;
    private int headY, floorY, nextZ;
    private long tick = Long.MIN_VALUE;

    boolean readyFor(MinimapData.Arena arena) {
        return terrain != null && arena.equals(sampledArena);
    }

    void tick(ClientLevel current, MinimapData.Arena arena) {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        boolean newLevel = level != current;
        if (newLevel) {
            close();
            level = current;
            terrain = new HudBitmap(SIZE, SIZE);
        }

        sampledArena = arena;
        int x = (player.getBlockX() & ~15) - MARGIN, z = (player.getBlockZ() & ~15) - MARGIN;
        int left = Math.max(x, arena.minX()), top = Math.max(z, arena.minZ());
        int right = Math.min(x + SIZE, arena.maxX());
        int bottom = Math.min(z + SIZE, arena.maxZ());
        double eyeY = player.getPose() == Pose.CROUCHING
                ? player.getY() + player.getEyeHeight(Pose.STANDING) : player.getEyeY();
        var slice = height.sample(Mth.floor(eyeY), Mth.floor(Math.nextDown(player.getY())), Util.getMillis());
        int head = slice.head(), floor = slice.floor();
        boolean rebuild = newLevel || originX != x || originZ != z || minX != left || minZ != top
                || maxX != right || maxZ != bottom || headY != head || floorY != floor;
        long now = current.getGameTime();
        if (!rebuild && tick == now) return;
        tick = now;
        originX = x;
        originZ = z;
        minX = left;
        minZ = top;
        maxX = right;
        maxZ = bottom;
        headY = head;
        floorY = floor;
        if (minX >= maxX || minZ >= maxZ) return;

        // A floor or chunk change replaces the whole slice at once; block edits are refreshed in strips.
        if (rebuild || nextZ >= maxZ) nextZ = minZ;
        int end = rebuild ? maxZ : Math.min(maxZ, nextZ + ROWS_PER_TICK);
        updateRows(nextZ, end);
        nextZ = end;
    }

    private void updateRows(int start, int end) {
        for (int cz = start >> 4; cz <= (end - 1) >> 4; cz++) {
            int z0 = Math.max(start, cz << 4), z1 = Math.min(end, (cz + 1) << 4);
            for (int cx = minX >> 4; cx <= (maxX - 1) >> 4; cx++) {
                int x0 = Math.max(minX, cx << 4), x1 = Math.min(maxX, (cx + 1) << 4);
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                for (int z = z0; z < z1; z++) {
                    for (int x = x0; x < x1; x++) {
                        terrain.set(x - originX, z - originZ, chunk == null ? BELOW : sample(chunk, x, z));
                    }
                }
            }
        }
    }

    private int sample(LevelChunk chunk, int x, int z) {
        if (headY > floorY && occupied(chunk, x, headY, z)) {
            return occupied(chunk, x, headY - 1, z) ? WALL : OBSTACLE;
        }
        if (headY - 1 > floorY && occupied(chunk, x, headY - 1, z)) return OBSTACLE;
        // Nothing lower than the player's floor can change this column's shade.
        return occupied(chunk, x, floorY, z) ? FLOOR : BELOW;
    }

    private boolean occupied(LevelChunk chunk, int x, int y, int z) {
        var state = chunk.getBlockState(column.set(x, y, z));
        return !state.isAir() && !state.is(Blocks.WATER) && !state.is(Blocks.BUBBLE_COLUMN);
    }

    void draw(GuiGraphics graphics, int anchorX, int anchorZ) {
        if (terrain == null || minX >= maxX || minZ >= maxZ) return;
        int w = maxX - minX, h = maxZ - minZ;
        terrain.draw(UiCanvas.of(graphics).canvas(), minX - originX, minZ - originZ, w, h,
                minX - anchorX, minZ - anchorZ, w, h, false, 1f);
    }

    void close() {
        if (terrain != null) terrain.close();
        terrain = null;
        height.reset();
        sampledArena = null;
        level = null;
        tick = Long.MIN_VALUE;
    }
}
