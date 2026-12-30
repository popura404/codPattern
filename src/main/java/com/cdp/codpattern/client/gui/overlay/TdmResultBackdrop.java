package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.client.gui.modern.UiCanvas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

final class TdmResultBackdrop {
    private static final ResourceLocation STUDIO = new ResourceLocation("codpattern", "textures/gui/backpack/studio_wash.png");
    private static final ResourceLocation RIM = new ResourceLocation("codpattern", "textures/gui/settlement/rim.png");
    private static TdmResultBackdrop cached;

    private final TdmSculkField.Geometry geometry;
    private final TdmSculkField.Tile[] tiles;
    private final HudBitmap mask;
    private int lastStep = -1;

    private TdmResultBackdrop(TdmSculkField.Geometry geometry) {
        this.geometry = geometry;
        tiles = TdmSculkField.build(geometry);
        mask = new HudBitmap(geometry.columns(), geometry.rows());
    }

    static void clear() {
        if (cached == null) return;
        cached.mask.close();
        cached = null;
    }

    static void draw(GuiGraphics g, int w, int h, float washOpacity, float growth, String outcome,
                     int titleX, int titleY, int titleWidth, int titleHeight, boolean builtIn) {
        if (w <= 0 || h <= 0 || washOpacity <= 0f) return;
        float alpha = Math.min(washOpacity, 1f);
        TdmSculkField.Outcome theme = TdmSculkField.Outcome.from(outcome);
        UiCanvas.of(g).blitTinted(STUDIO, 0, 0, w, h, TdmSettlementRenderer.argb(0xFFFFFF, alpha * .955f));
        UiCanvas.of(g).blitTinted(RIM, 0, 0, w, h, TdmSettlementRenderer.argb(theme.rimColor, alpha));
        if (growth < 0 || titleWidth <= 0 || titleHeight <= 0) return;

        // Resolve the fine seams while keeping each fleck at least two display pixels across.
        double displayScale = Minecraft.getInstance().getWindow().getWidth() / (double) w;
        double gridUnit = builtIn ? Math.min(w / 400.0, h / 225.0) : Math.min(w / 290.0, h / 160.0);
        double unit = Math.max(2.1 / Math.max(displayScale, .01), gridUnit);
        unit = Math.max(unit, Math.max(w, h) / 768.0);
        int cols = Math.max(1, (int) Math.round(w / unit));
        int rows = Math.max(1, (int) Math.round(h / unit));
        var next = new TdmSculkField.Geometry(w, h, cols, rows, titleX, titleY, titleWidth, titleHeight, theme, builtIn);
        if (cached == null || !cached.geometry.equals(next)) {
            clear();
            cached = new TdmResultBackdrop(next);
        }
        cached.update(Math.round(600 * Mth.clamp(growth, 0f, 1f)));
        cached.mask.draw(UiCanvas.of(g).canvas(), 0, 0, cols, rows, 0, 0, w, h, builtIn, alpha);
    }

    private void update(int step) {
        if (step == lastStep) return;
        double progress = step / 600.0;
        for (TdmSculkField.Tile tile : tiles) {
            int alpha = tile.alphaAt(progress);
            if (tile.previousAlpha == alpha) continue;
            mask.set(tile.x, tile.y, tile.rgba(alpha));
            tile.previousAlpha = alpha;
        }
        lastStep = step;
    }
}
