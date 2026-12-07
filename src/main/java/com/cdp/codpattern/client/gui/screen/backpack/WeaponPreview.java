package com.cdp.codpattern.client.gui.screen.backpack;

import com.cdp.codpattern.client.gui.BackNavigation;
import com.cdp.codpattern.compat.tacz.client.RefitPreviewCamera;
import com.cdp.codpattern.config.backpack.BackpackSlot;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterClientCache;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.locale.Language;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

/** Shared weapon model stage and caption in the backpack canvas coordinate space. */
public final class WeaponPreview {
    private final ScreenRectangle model;
    private final int captionX, captionY, captionWidth;

    private WeaponPreview(ScreenRectangle model, int captionX, int captionY, int captionWidth) {
        this.model = model;
        this.captionX = captionX;
        this.captionY = captionY;
        this.captionWidth = captionWidth;
    }

    public void render(GuiGraphics g, BackpackSlot slot, ItemStack stack) {
        BackpackEquipmentRenderer.renderModel(g, stack, model.left(), model.top(), model.width(), model.height());
        drawCaption(g, slot, stack);
    }

    private void drawCaption(GuiGraphics g, BackpackSlot slot, ItemStack stack) {
        BackpackUi.caption(g, slot, stack, captionX, captionY, captionWidth);
    }

    public static NativeView nativeView(BackpackSlot slot, NativeView previous) {
        var view = BackpackCanvasScreen.Viewport.current();
        var filter = WeaponFilterClientCache.get();
        var language = Language.getInstance();
        // TaCZ rebuilds widgets on each install ACK and category change. Those do not move the preview.
        if (previous != null && previous.slot == slot && previous.viewport.equals(view)
                && previous.filter == filter && previous.language == language) return previous;
        int categoryCount = WeaponCatalog.load(slot, filter).size();
        var header = WeaponCatalog.header(view.width(), view.height(), categoryCount, filter);
        return new NativeView(view, layout(view.width(), view.height(), header), slot, filter, language);
    }

    /** The refit screen keeps native input coordinates and uses this cached canvas for presentation. */
    public static final class NativeView {
        private final BackpackCanvasScreen.Viewport viewport;
        private final WeaponPreview preview;
        private final BackpackSlot slot;
        private final WeaponFilterConfig filter;
        private final Language language;

        private NativeView(BackpackCanvasScreen.Viewport viewport, WeaponPreview preview, BackpackSlot slot,
                           WeaponFilterConfig filter, Language language) {
            this.viewport = viewport;
            this.preview = preview;
            this.slot = slot;
            this.filter = filter;
            this.language = language;
        }

        public void render(GuiGraphics g, ItemStack stack, RefitPreviewCamera.Pose camera) {
            var pose = g.pose();
            pose.pushPose();
            try {
                pose.last().pose().scale(viewport.scale(), viewport.scale(), 1f);
                if (stack.isEmpty()) return;
                var model = preview.model;
                BackpackEquipmentRenderer.renderRefitModel(g, stack, model.left(), model.top(),
                        model.width(), model.height(), camera);
                preview.drawCaption(g, slot, stack);
            } finally {
                g.flush();
                pose.popPose();
            }
        }

        public ScreenRectangle captionBounds(ItemStack stack) {
            int width = BackpackUi.captionTextWidth(slot, stack, preview.captionWidth);
            var caption = new ScreenRectangle(preview.captionX + preview.captionWidth - width, preview.captionY,
                    width, BackpackUi.captionHeight());
            return toNative(caption, viewport.scale());
        }

        public ScreenRectangle modelBounds() {
            return toNative(preview.model, viewport.scale());
        }
    }

    private static ScreenRectangle toNative(ScreenRectangle rect, float scale) {
        int left = Mth.floor(rect.left() * scale), top = Mth.floor(rect.top() * scale);
        return new ScreenRectangle(left, top, Mth.ceil(rect.right() * scale) - left, Mth.ceil(rect.bottom() * scale) - top);
    }

    public static WeaponPreview layout(int width, int height, WeaponCatalog.Header header) {
        int margin = header.margin();
        // Keep the camera framing independent of the tighter margins around the visible UI.
        int framingMargin = Math.round(width * .038f);
        int stageWidth = width - 2 * framingMargin - BackpackUi.loadoutColumnWidth(width)
                - Math.max(8, Math.round(width * .0125f));
        int x = width - margin - stageWidth;
        int referenceTop = Math.round(height * .035f) + header.headingY() - header.titleY();
        int stageHeight = BackNavigation.bounds(width, height).top() - referenceTop;
        int footer = BackNavigation.loadoutBounds(width, height).top();
        int captionY = footer - BackpackUi.captionHeight();
        int modelInset = Math.max(2, Math.round(stageWidth * .016f));
        int stageTop = (header.headingY() + footer - stageHeight) / 2;
        int modelY = stageTop + Math.round(stageHeight * .04f);
        int modelBottom = stageTop + stageHeight - BackpackUi.captionHeight() - Math.max(6, Math.round(stageHeight * .045f));
        var model = new ScreenRectangle(x + modelInset, modelY, stageWidth - 2 * modelInset, modelBottom - modelY);
        return new WeaponPreview(model, x, captionY, stageWidth);
    }
}
