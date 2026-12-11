package com.cdp.codpattern.client.gui.screen.backpack;

import com.cdp.codpattern.app.tdm.model.TdmClientModePresentations;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.KeycapRenderer;
import com.cdp.codpattern.client.gui.screen.match.LobbyModeEffects;
import com.cdp.codpattern.config.backpack.BackpackSlot;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

/** Shared typography, row surfaces and equipment stage for the loadout screens. */
public final class BackpackUi {
    public static final int LOADOUT_MARGIN = 35;
    public static final int LOADOUT_COLUMN_GAP = 12;
    public static final int LOADOUT_CARD_GAP = 3;
    /** Reference height for equipment artwork, independent of the surrounding button. */
    public static final int WEAPON_ART_CELL_HEIGHT = 90;
    public static final int INK = 0xFFF1F3EE;
    public static final int MUTED = 0xFFB3BEB8;
    public static final int ACCENT = TdmClientModePresentations.TEAM_DEATHMATCH_ACCENT_COLOR;
    public static final int JOINED_MINT = 0xFF96D8B8;
    public static final int JOINED_INK = 0xFF111414;
    public static final int JOINED_MUTED = 0xFF25302D;
    public static final int PRIMARY_INK = 0xFF111B19;
    private static final ResourceLocation STUDIO_WASH =
            new ResourceLocation("codpattern", "textures/gui/backpack/studio_wash.png");
    private static final ResourceLocation CONTOURS =
            new ResourceLocation("codpattern", "textures/gui/backpack/contours.png");
    private static final ResourceLocation SCULK_CORNER =
            new ResourceLocation("codpattern", "textures/gui/backpack/sculk_corner.png");
    private static final ResourceLocation SCULK_INLAY =
            new ResourceLocation("codpattern", "textures/gui/backpack/sculk_inlay.png");
    private static final ResourceLocation PRIMARY_CATALOG_INLAY =
            new ResourceLocation("codpattern", "textures/gui/backpack/primary_catalog_inlay.png");
    private static final ResourceLocation MISC_SLOT_INLAYS =
            new ResourceLocation("codpattern", "textures/gui/backpack/misc_catalog_inlays.png");
    private static final int MISC_INLAY_WIDTH = 260;
    private static final int MISC_INLAY_HEIGHT = 54;
    // The first five 256 x 128 atlas cells follow BackpackSlot's loadout order; the sixth is neutral.
    private static final int INLAY_CELL_WIDTH = 256;
    private static final int INLAY_CELL_HEIGHT = 128;
    private static final int NEUTRAL_CELL = 5;
    private static final int LINE = 0xFF3B4946;

    private BackpackUi() {}

    public static Component slotLabel(BackpackSlot slot) {
        return Component.translatable("screen.codpattern.loadout.slot." + slot.key());
    }

    public static void background(GuiGraphics g, int width, int height) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, .9f);
        g.blit(STUDIO_WASH, 0, 0, width, height, 0f, 0f, 192, 108, 192, 108);
        // Anchor the contour sheet to the preview side at its printed aspect ratio.
        int printWidth = Math.min(width, Math.round(height * 1.6f));
        int printHeight = Math.round(printWidth / 1.6f);
        g.blit(CONTOURS, width - printWidth, 0, printWidth, printHeight, 0f, 0f, 960, 600, 960, 600);
        // The baked corner lives in the lower-left quarter; sample it right-to-left at the screen edge.
        int cornerWidth = Math.round(width * .31f * .5f);
        int cornerHeight = cornerWidth / 2;
        // Add the corner highlight without obscuring a second share of the world behind it.
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE);
        g.blit(SCULK_CORNER, width - cornerWidth, height - cornerHeight, cornerWidth, cornerHeight,
                256f, 128f, -256, 128, 512, 256);
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    /** The mode/room list owns the artwork; the bag widget owns its animation clock. */
    public static void bagFace(GuiGraphics g, Button b, int bagId, boolean joined, boolean engaged) {
        PaintedButton bag = (PaintedButton) b;
        if (bag.motion == null) bag.motion = new LobbyModeEffects.Motion();
        bag.motion.update(engaged, Util.getMillis());
        LobbyModeEffects.drawBagFace(g, b.getRectangle(), joined ? JOINED_MINT : ACCENT,
                joined, bag.motion, px(2));
        buttonInlay(g, b.getX(), b.getY(), b.getWidth(), b.getHeight(), bagId - 1,
                joined ? .48f : engaged ? .65f : .54f);
    }

    public static void buttonInlay(GuiGraphics g, int x, int y, int w, int h, int index, float opacity) {
        inlay(g, x, y, w, h, 3 + index % 3, index / 3, opacity);
    }

    private static void inlay(GuiGraphics g, int x, int y, int w, int h, int cell, int variation, float opacity) {
        int variant = variation % 4;
        boolean mirror = (variant & 1) != 0;
        int artHeight = Math.round((h - 2) * (variant >= 2 ? .88f : 1f));
        int artWidth = Math.min(w - 2, Math.round(artHeight * 2.8f));
        if (artWidth < 1 || artHeight < 1) return;

        // Keep left-side melee and fiber artwork on the left even in a wide card.
        float anchor = switch (cell) {
            case 2, 4 -> .08f;
            case 1, 3 -> .88f;
            default -> .50f;
        };
        int left = x + 1 + Math.round((w - 2 - artWidth) * (mirror ? 1f - anchor : anchor));
        int top = y + 1 + (h - 2 - artHeight) / 2;
        // Stay within one atlas cell under bilinear filtering. Adjacent candidates also vary crop and handedness.
        int crop = 2 + variant * 5;
        int sampleWidth = INLAY_CELL_WIDTH - 2 * crop;
        int sampleHeight = INLAY_CELL_HEIGHT - 2 * crop;
        int u = cell % 3 * INLAY_CELL_WIDTH + crop + (mirror ? sampleWidth : 0);
        int v = cell / 3 * INLAY_CELL_HEIGHT + crop;
        blitInlay(g, SCULK_INLAY, left, top, artWidth, artHeight, u, v, mirror ? -sampleWidth : sampleWidth,
                sampleHeight, 3 * INLAY_CELL_WIDTH, 2 * INLAY_CELL_HEIGHT, opacity);
    }

    private static void blitInlay(GuiGraphics g, ResourceLocation texture, int x, int y, int w, int h,
                                  int u, int v, int sampleW, int sampleH, int textureW, int textureH, float opacity) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, opacity);
        g.blit(texture, x, y, w, h, (float) u, (float) v, sampleW, sampleH, textureW, textureH);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    private static void slotInlay(GuiGraphics g, int x, int y, int w, int h, BackpackSlot slot, int variation,
                                  float opacity, boolean catalog) {
        if (!slot.isGunSlot()) {
            // Center the narrow strip on loadout tiles so short brush marks keep their proportions.
            int artHeight = Math.min(h, Math.max(1, Math.round(w * MISC_INLAY_HEIGHT / (float) MISC_INLAY_WIDTH)));
            int top = y + (h - artHeight) / 2;
            int v = slot == BackpackSlot.MELEE ? 0 : MISC_INLAY_HEIGHT;
            blitInlay(g, MISC_SLOT_INLAYS, x, top, w, artHeight, 0, v, MISC_INLAY_WIDTH, MISC_INLAY_HEIGHT,
                    MISC_INLAY_WIDTH, 2 * MISC_INLAY_HEIGHT, opacity);
        } else if (catalog && slot == BackpackSlot.PRIMARY) {
            blitInlay(g, PRIMARY_CATALOG_INLAY, x, y, w, h, 0, 0, 1, 1, 1, 1, opacity);
        } else {
            inlay(g, x, y, w, h, slot.ordinal(), variation, opacity);
        }
    }

    public static void horizontalGradient(GuiGraphics g, int x, int y, int w, int h, int left, int right) {
        var pose = g.pose();
        pose.pushPose();
        pose.translate(x, y, 0);
        pose.mulPose(Axis.ZN.rotationDegrees(90));
        g.fillGradient(-h, 0, 0, w, left, right);
        pose.popPose();
    }

    /** A printed plate with a raked leading or trailing edge. All four corners stay inside the widget. */
    public static void cutPlate(GuiGraphics g, int x, int y, int w, int h,
                                int topLeftInset, int bottomRightInset, int color) {
        if (w <= 0 || h <= 0) return;
        var pose = g.pose().last().pose();
        var vertices = g.bufferSource().getBuffer(RenderType.gui());
        vertices.vertex(pose, x + Mth.clamp(topLeftInset, 0, w), y, 0).color(color).endVertex();
        vertices.vertex(pose, x, y + h, 0).color(color).endVertex();
        vertices.vertex(pose, x + w - Mth.clamp(bottomRightInset, 0, w), y + h, 0).color(color).endVertex();
        vertices.vertex(pose, x + w, y, 0).color(color).endVertex();
        g.flush();
    }

    public static void equipmentFace(GuiGraphics g, Button button, BackpackSlot slot, int variation,
                                     boolean previewed, boolean catalog, int nameTop) {
        int x = button.getX(), y = button.getY(), w = button.getWidth(), h = button.getHeight();
        if (w <= 0 || h <= 0) return;
        int seam = Mth.clamp(nameTop - 3, y, y + h - 1);
        int artHeight = seam - y, stripHeight = y + h - seam;
        float light = button.active ? LoadoutFeedback.highlight(button, previewed) : 0f;

        horizontalGradient(g, x, y, w, h,
                button.active ? LoadoutFeedback.mix(light, 0xE1152328, 0xFF213B3D) : 0x951D282D,
                button.active ? LoadoutFeedback.mix(light, 0xED233438, 0xFF395754) : 0xAB283A3D);
        // The enamel fold opens into the artwork on focus. Neither the icon nor the type moves.
        int fold = Math.min(w, Math.round(artHeight * (1.12f + .75f * light)));
        cutPlate(g, x + w - fold, y, fold, artHeight, artHeight / 2, 0,
                LoadoutFeedback.mix(light, 0x344D706D, 0x8174A399));
        slotInlay(g, x, y, w, artHeight, slot, variation, button.active ? .50f + .17f * light : .36f, catalog);

        // Switch ink and paper together so rapid keyboard navigation never puts pale text on pale paper.
        int paper = previewed ? 0xFFB9E1D1 : button.active ? 0xF02A3C3F : 0xD4223034;
        g.fill(x, seam, x + w, y + h, paper);
        int tail = Math.min(w / 3, stripHeight * 2);
        cutPlate(g, x + w - tail, seam, tail, stripHeight, stripHeight / 2, 0,
                previewed ? 0xFF99C9BC : 0x35597B74);
        g.fill(x, seam, x + w, seam + 1, previewed ? 0xFFDBF0E5 : 0x574E6968);
        if (LoadoutFeedback.keyboardFocus(button)) LoadoutFeedback.focusRing(g, x, y, w, h, false);
    }

    public static void actionFace(GuiGraphics g, AbstractWidget button, boolean hot) {
        int x = button.getX(), y = button.getY(), w = button.getWidth(), h = button.getHeight();
        float light = LoadoutFeedback.highlight(button, hot);
        horizontalGradient(g, x, y, w, h, LoadoutFeedback.mix(light, 0xEF243337, 0xFF354F50),
                LoadoutFeedback.mix(light, 0xE91E292C, 0xFF2A3D40));
        inlay(g, x, y, w, h, NEUTRAL_CELL, 0, .32f + .14f * light);
        int tab = Math.min(w / 3, h);
        cutPlate(g, x + w - tab, y, tab, h, tab / 2, 0,
                LoadoutFeedback.mix(light, 0x354E706D, 0x80648C80));
        g.fill(x, y + h - 1, x + w, y + h, LoadoutFeedback.mix(light, 0xFF536A6A, 0xFFABD8CC));
        if (LoadoutFeedback.keyboardFocus(button)) LoadoutFeedback.focusRing(g, x, y, w, h, false);
    }

    /** A latched selection stays legible while its separate hover highlight fades. */
    public static void choiceFace(GuiGraphics g, AbstractWidget button, int x, int y, int w, int h,
                                  boolean enabled, boolean selected, boolean hot) {
        float light = LoadoutFeedback.highlight(button, enabled && hot);
        if (selected) {
            horizontalGradient(g, x, y, w, h, LoadoutFeedback.mix(light, 0xFFA8D6CB, 0xFFBCE7DB), 0xFF80B5AF);
        } else if (enabled) {
            horizontalGradient(g, x, y, w, h, LoadoutFeedback.mix(light, 0xFF26363A, 0xFF365354),
                    LoadoutFeedback.mix(light, 0xFF1F2C2F, 0xFF2B4043));
        } else {
            horizontalGradient(g, x, y, w, h, 0xFF192326, 0xFF232F31);
        }
        if (enabled) {
            int tab = Math.min(w / 3, h);
            cutPlate(g, x + w - tab, y, tab, h, tab / 2, 0, selected ? 0x5082B2A7 : 0x304E706D);
        }
        int edge = selected ? 0xFF527D77 : enabled ? LoadoutFeedback.mix(light, 0xFF43585A, 0xFFA2C9C2) : LINE;
        g.fill(x, y + h - 1, x + w, y + h, edge);
        if (LoadoutFeedback.keyboardFocus(button)) LoadoutFeedback.focusRing(g, x, y, w, h, selected);
    }

    // 1920x1080 at GUI scale 2 uses an 18-pixel body glyph and a 2.5-em title.
    public static final float BODY_SCALE = 18f / 16f;
    private static final float TITLE_SCALE = 2.5f;

    public static int px(int referenceSize) {
        return referenceSize;
    }

    public static int sideMargin(int width) {
        return Math.round(width * .019f);
    }

    public static int topMargin(int height) {
        return Math.round(height * .017f);
    }

    /** Allow equal whole-pixel margins on both sides of a centered bitmap. */
    public static int centeredExtent(int target, int outer) {
        return target % 2 == outer % 2 ? target : target - 1;
    }

    public static int loadoutColumnWidth(int canvasWidth) {
        int columns = canvasWidth - 2 * (LOADOUT_MARGIN + LOADOUT_COLUMN_GAP);
        int gearColumnWidth = Math.round(columns * 1.05f / 3.81f);
        // Match the gap's parity so the two equipment cards fill the row at equal widths.
        return centeredExtent(Math.round(gearColumnWidth * .88f), LOADOUT_CARD_GAP);
    }

    public static int loadoutCardWidth(int columnWidth, BackpackSlot slot) {
        return slot.isEquipmentSlot() ? (columnWidth - LOADOUT_CARD_GAP) / 2 : columnWidth;
    }

    public static int loadoutCardHeight(BackpackSlot slot) {
        return switch (slot) {
            case PRIMARY, SECONDARY -> 74;
            case MELEE -> 71;
            case ITEM1, ITEM2 -> 48;
        };
    }

    public static int textWidth(Component label, float scale) {
        return Mth.ceil(Minecraft.getInstance().font.width(label) * (BODY_SCALE * scale));
    }

    public static int lineHeight(float scale) {
        return Math.max(1, Math.round(Minecraft.getInstance().font.lineHeight * (BODY_SCALE * scale)));
    }

    public static int titleHeight() {
        return lineHeight(TITLE_SCALE);
    }

    private static float weaponNameScale() {
        return TITLE_SCALE * 1.30f;
    }

    public static int captionHeight() {
        return lineHeight(weaponNameScale()) + lineHeight(1f) * 2 + px(6) + px(3);
    }

    public static void text(GuiGraphics g, Component label, int x, int y, int width, float scale, int color) {
        drawText(g, label, x, y, width, scale, color, false);
    }

    public static void itemName(GuiGraphics g, Component label, int x, int y, int width, float scale, boolean onPaper) {
        drawText(g, label, x, y, width, scale, onPaper ? PRIMARY_INK : INK, onPaper);
    }

    private static void drawText(GuiGraphics g, Component label, int x, int y, int width, float scale, int color,
                                 boolean onPaper) {
        if (width <= 0) return;
        var font = Minecraft.getInstance().font;
        float glyphScale = BODY_SCALE * scale;
        var fitted = GuiTextHelper.ellipsizeFormatted(font, label, Math.max(1, (int) (width / glyphScale)));
        // Pack-authored names may supply per-glyph colors that override the draw call's ink.
        FormattedCharSequence glyphs = onPaper ? sink -> fitted.accept((index, style, point) -> {
            if (style.getColor() != null) {
                int rgb = style.getColor().getValue();
                style = style.withColor(LoadoutFeedback.mix(.8f, rgb, PRIMARY_INK) & 0xFFFFFF);
            }
            return sink.accept(index, style, point);
        }) : fitted;
        GuiTextHelper.drawScaledString(g, font, glyphs, x, y, glyphScale, color, false);
    }

    public static void title(GuiGraphics g, int x, int y, int width, Component label) {
        text(g, label, x, y, width, TITLE_SCALE, INK);
    }

    public static void heading(GuiGraphics g, Component label, int x, int y, int width) {
        text(g, label, x, y, width, 1f, MUTED);
        int ruleY = y + lineHeight(1f) + px(4);
        g.fill(x, ruleY, x + width, ruleY + 1, LINE);
    }

    public static void loadoutCaption(GuiGraphics g, BackpackSlot slot, ItemStack stack, int x, int y, int w) {
        var label = slotLabel(slot).copy();
        var category = BackpackEquipmentRenderer.category(stack);
        if (!category.getString().isBlank()) label.append("  /  ").append(category);
        drawCaption(g, label, stack, x, y, w);
    }

    public static void caption(GuiGraphics g, BackpackSlot slot, ItemStack stack, int x, int y, int w) {
        drawCaption(g, captionCategory(slot, stack), stack, x, y, w);
    }

    static int captionTextWidth(BackpackSlot slot, ItemStack stack, int width) {
        var caption = captionText(captionCategory(slot, stack), stack, width);
        return Mth.ceil(Math.max(caption.category.width, Math.max(caption.name.width, caption.origin.width)));
    }

    private static Component captionCategory(BackpackSlot slot, ItemStack stack) {
        Component category = BackpackEquipmentRenderer.category(stack);
        return category.getString().isBlank() ? slotLabel(slot) : category;
    }

    private record CaptionText(CaptionLine category, CaptionLine name, CaptionLine origin, float nameScale) {}

    private record CaptionLine(FormattedCharSequence glyphs, float width, float glyphScale) {
        void render(GuiGraphics g, int right, int y, int color) {
            GuiTextHelper.drawScaledString(g, Minecraft.getInstance().font, glyphs, right - width, y, glyphScale, color, false);
        }
    }

    private static CaptionText captionText(Component category, ItemStack stack, int width) {
        var name = BackpackEquipmentRenderer.displayName(stack).copy().withStyle(ChatFormatting.BOLD);
        float nameScale = Math.min(weaponNameScale(), Math.max(1.25f, width / (float) Math.max(1, textWidth(name, 1f))));
        return new CaptionText(captionLine(category, width, 1f), captionLine(name, width, nameScale),
                captionLine(BackpackEquipmentRenderer.origin(stack), width, 1f), nameScale);
    }

    private static void drawCaption(GuiGraphics g, Component category, ItemStack stack, int x, int y, int w) {
        var caption = captionText(category, stack, w);
        int right = x + w;
        int nameBottom = y + lineHeight(1f) + px(6) + lineHeight(weaponNameScale());
        int start = right - Mth.ceil(caption.name.width);
        int end = right - Mth.ceil(caption.category.width) - 6;
        if (end - start >= 12) {
            int seam = y + lineHeight(1f) / 2;
            g.fill(start, seam, end, seam + 1, 0x9966817D);
            cutPlate(g, start, seam - 1, 10, 3, 0, 2, ACCENT);
        }
        caption.category.render(g, right, y, 0xFFA9C8C8);
        caption.name.render(g, right, nameBottom - lineHeight(caption.nameScale), INK);
        caption.origin.render(g, right, nameBottom + px(3), MUTED);
    }

    private static CaptionLine captionLine(Component label, int width, float scale) {
        var font = Minecraft.getInstance().font;
        float glyphScale = BODY_SCALE * scale;
        var fitted = GuiTextHelper.ellipsizeFormatted(font, label, (int) (width / glyphScale));
        return new CaptionLine(fitted, font.width(fitted) * glyphScale, glyphScale);
    }

    public static void keycap(GuiGraphics g, Component key, int x, int y, int w, int h, int ink, int border) {
        KeycapRenderer.draw(g, Minecraft.getInstance().font, key, x, y, w, h, BODY_SCALE, ink, border);
    }

    @FunctionalInterface
    public interface Painter {
        void draw(GuiGraphics graphics, Button button);
    }

    public static Button button(int x, int y, int w, int h, Component label, Runnable action, Painter painter) {
        return new PaintedButton(x, y, w, h, label, action, painter);
    }

    public static Button insetButton(int x, int y, int w, int h, Component label, Runnable action, Painter painter) {
        var bounds = LoadoutScale.buttonBounds(x, y, w, h);
        return button(bounds.left(), bounds.top(), bounds.width(), bounds.height(), label, action, painter);
    }

    public static Button cardButton(int x, int y, int w, int h, Component label, Runnable action, Painter painter) {
        var bounds = LoadoutScale.cardBounds(x, y, w, h);
        return button(bounds.left(), bounds.top(), bounds.width(), bounds.height(), label, action, painter);
    }

    private static final class PaintedButton extends Button {
        private final Painter painter;
        private LobbyModeEffects.Motion motion;

        PaintedButton(int x, int y, int w, int h, Component label, Runnable action, Painter painter) {
            super(x, y, w, h, label, b -> action.run(), DEFAULT_NARRATION);
            this.painter = painter;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float tick) {
            painter.draw(graphics, this);
            LoadoutFeedback.drawPress(graphics, this);
        }

        @Override
        public void onPress() {
            LoadoutFeedback.pressed(this);
            super.onPress();
        }
    }
}
