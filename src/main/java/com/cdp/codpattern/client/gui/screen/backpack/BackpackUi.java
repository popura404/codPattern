package com.cdp.codpattern.client.gui.screen.backpack;

import com.cdp.codpattern.app.tdm.model.TdmClientModePresentations;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.KeycapRenderer;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutPlate.Tone;
import com.cdp.codpattern.compat.tacz.client.TaczClientApi;
import com.cdp.codpattern.config.backpack.BackpackSlot;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** Shared typography, row surfaces and equipment stage for the loadout screens. */
public final class BackpackUi {
    public static final int LOADOUT_MARGIN = 35;
    public static final int LOADOUT_COLUMN_GAP = 12;
    public static final int LOADOUT_CARD_GAP = 3;
    /** Reference height for equipment artwork, independent of the surrounding button. */
    public static final int WEAPON_ART_CELL_HEIGHT = 90;
    public static final int INK = 0xFFF3F4F2;
    public static final int MUTED = 0xFFADB7C2;
    public static final int ACCENT = TdmClientModePresentations.TEAM_DEATHMATCH_ACCENT_COLOR;
    // Mint follows the preview. Amber stays with the actual loadout. Blue labels information.
    public static final int MINT = 0xFF78E2BA;
    public static final int ACTIVE_INK = 0xFFA4FFDB;
    public static final int AMBER = 0xFFFFC16E;
    public static final int INFO = 0xFF97CAFF;
    private static final ResourceLocation STUDIO_WASH =
            new ResourceLocation("codpattern", "textures/gui/backpack/studio_wash.png");
    private static final ResourceLocation CONTOURS =
            new ResourceLocation("codpattern", "textures/gui/backpack/contours.png");
    private static final ResourceLocation SCULK_INLAY =
            new ResourceLocation("codpattern", "textures/gui/backpack/sculk_inlay.png");
    private static final ResourceLocation PRIMARY_CATALOG_INLAY =
            new ResourceLocation("codpattern", "textures/gui/backpack/primary_catalog_inlay.png");
    private static final ResourceLocation MISC_SLOT_INLAYS =
            new ResourceLocation("codpattern", "textures/gui/backpack/misc_catalog_inlays.png");
    private static final int MISC_INLAY_WIDTH = 260;
    private static final int MISC_INLAY_HEIGHT = 54;
    private static final int INLAY_CELL_WIDTH = 256;
    private static final int INLAY_CELL_HEIGHT = 128;

    private BackpackUi() {}

    public static Component slotLabel(BackpackSlot slot) {
        return Component.translatable("screen.codpattern.loadout.slot." + slot.key());
    }

    public static void background(GuiGraphics g, int width, int height) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        // Neutralise the green in the original wash without letting the game HUD bleed through.
        RenderSystem.setShaderColor(.94f, .75f, .78f, 1f);
        g.blit(STUDIO_WASH, 0, 0, width, height, 0f, 0f, 192, 108, 192, 108);
        RenderSystem.setShaderColor(.9f, .82f, 1f, .50f);
        // Anchor the contour sheet to the preview side at its printed aspect ratio.
        int printWidth = Math.min(width, Math.round(height * 1.6f));
        int printHeight = Math.round(printWidth / 1.6f);
        g.blit(CONTOURS, width - printWidth, 0, printWidth, printHeight, 0f, 0f, 960, 600, 960, 600);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    public static void dialogPanel(GuiGraphics g, int x, int y, int w, int h) {
        horizontalGradient(g, x, y, w, h, 0xF813171E, 0xF3202833);
    }

    public static void bagFace(GuiGraphics g, Button b, boolean deployed, boolean previewed, boolean hot) {
        int x = b.getX(), y = b.getY(), w = b.getWidth(), h = b.getHeight();
        var feedback = LoadoutFeedback.update(b, previewed, hot);
        int wash = deployed ? 0xB67D512C : 0x54445772;
        wash = LoadoutFeedback.mix(feedback.highlight(), wash, 0xDB24715F);
        LoadoutPlate.row(g, x, y, w, h, feedback, wash);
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
                                     boolean previewed, boolean catalog, int nameTop, int textEnd) {
        int x = button.getX(), y = button.getY(), w = button.getWidth(), h = button.getHeight();
        if (w <= 0 || h <= 0) return;
        int seam = Mth.clamp(nameTop - 3, y, y + h - 1);
        // The overview is read-only. Group each slot with a wash that vanishes behind the artwork.
        if (!button.active) {
            horizontalGradient(g, x, y, w, h, 0x32466389, 0x00466389);
            return;
        }
        var feedback = LoadoutFeedback.update(button, previewed, LoadoutFeedback.hot(button));
        int wash = LoadoutFeedback.mix(feedback.highlight(), 0x76445A78, 0xCC226851);
        LoadoutPlate.row(g, x, y, w, h, feedback, wash);
        float light = feedback.interaction();
        if (light > 0f) {
            slotInlay(g, x, y, w / 2, seam - y, slot, variation, .18f * light, catalog);
            int reach = Mth.clamp(textEnd - x + h / 2, 1, w);
            horizontalGradient(g, x, seam, reach, y + h - seam,
                    LoadoutFeedback.mix(light, 0x000C1923, 0xAD0C1923), 0x000C1923);
        }
        if (LoadoutFeedback.keyboardFocus(button)) LoadoutFeedback.focusRing(g, x, y, w, h);
    }

    public static float actionFace(GuiGraphics g, AbstractWidget button, boolean hot) {
        return actionFace(g, button, hot, Tone.STANDARD);
    }

    public static float actionFace(GuiGraphics g, AbstractWidget button, boolean hot, Tone tone) {
        return controlFace(g, button, button.getX(), button.getY(), button.getWidth(), button.getHeight(),
                button.active ? tone : Tone.DISABLED, hot);
    }

    /** The native picker draws its rows in a local coordinate system. */
    public static void choiceFace(GuiGraphics g, AbstractWidget button, int x, int y, int w, int h,
                                  boolean enabled, boolean selected, boolean hot) {
        controlFace(g, button, x, y, w, h, !enabled ? Tone.DISABLED : selected ? Tone.SELECTED : Tone.STANDARD, hot);
    }

    private static float controlFace(GuiGraphics g, AbstractWidget button, int x, int y, int w, int h,
                                     Tone tone, boolean hot) {
        boolean enabled = tone != Tone.DISABLED;
        float light = LoadoutFeedback.update(button, enabled && hot, enabled && hot).interaction();
        LoadoutPlate.control(g, x, y, w, h, tone, light);
        if (enabled && LoadoutFeedback.keyboardFocus(button)) {
            LoadoutFeedback.focusRing(g, x, y, w, h);
        }
        return light;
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

    public static void itemName(GuiGraphics g, Component label, int x, int y, int width, float scale, boolean current) {
        drawText(g, label, x, y, width, scale, current ? ACTIVE_INK : INK, current);
    }

    private static void drawText(GuiGraphics g, Component label, int x, int y, int width, float scale, int color,
                                 boolean highlight) {
        if (width <= 0) return;
        var font = Minecraft.getInstance().font;
        float glyphScale = BODY_SCALE * scale;
        var fitted = GuiTextHelper.ellipsizeFormatted(font, label, Math.max(1, (int) (width / glyphScale)));
        // Pack-authored names may supply per-glyph colors that override the draw call's ink.
        FormattedCharSequence glyphs = highlight ? sink -> fitted.accept((index, style, point) -> {
            if (style.getColor() != null) {
                int rgb = style.getColor().getValue();
                style = style.withColor(LoadoutFeedback.mix(.8f, rgb, ACTIVE_INK) & 0xFFFFFF);
            }
            return sink.accept(index, style, point);
        }) : fitted;
        GuiTextHelper.drawScaledString(g, font, glyphs, x, y, glyphScale, color, false);
    }

    public static void title(GuiGraphics g, int x, int y, int width, Component label) {
        title(g, x, y, width, label, TITLE_SCALE);
    }

    public static void title(GuiGraphics g, int x, int y, int width, Component label, float scale) {
        int h = lineHeight(scale);
        int cut = Math.min(5, Math.min(h / 4, x / 4));
        if (cut > 0) {
            cutPlate(g, x - 3 * cut, y + 1, cut + 3, h - 3, cut, cut, MINT);
            cutPlate(g, x - 4 * cut, y + 1, cut + 2, h - 3, cut, cut, AMBER);
        }
        text(g, label, x, y, width, scale, INK);
    }

    public static void heading(GuiGraphics g, Component label, int x, int y, int width) {
        text(g, label, x, y, width, 1f, MUTED);
        int ruleY = y + lineHeight(1f) + px(4);
        headingRule(g, x, ruleY, width);
    }

    public static void headingRule(GuiGraphics g, int x, int y, int width) {
        horizontalGradient(g, x, y, width, 1, 0x92869FBF, 0x00869FBF);
    }

    public static void checkedLabel(GuiGraphics g, Component label, int x, int y, int width) {
        if (width >= textWidth(label, 1f) + 9) {
            int checkY = y + lineHeight(1f) / 2;
            for (int i = 0; i < 6; i++) {
                int dy = i < 2 ? i : 4 - i;
                g.fill(x + i, checkY + dy, x + i + 1, checkY + dy + 2, AMBER);
            }
            x += 9;
            width -= 9;
        }
        text(g, label, x, y, width, 1f, AMBER);
    }

    public static void loadoutCaption(GuiGraphics g, BackpackSlot slot, ItemStack stack, int x, int y, int w) {
        var label = slotLabel(slot).copy();
        var category = BackpackEquipmentRenderer.category(stack);
        if (!category.getString().isBlank()) label.append("  /  ").append(category);
        drawCaption(g, label, stack, x, y, w, false);
    }

    static void caption(GuiGraphics g, BackpackSlot slot, ItemStack stack, int x, int y, int w, boolean leftAligned) {
        drawCaption(g, captionCategory(slot, stack), stack, x, y, w, leftAligned);
    }

    private static Component captionCategory(BackpackSlot slot, ItemStack stack) {
        Component category = BackpackEquipmentRenderer.category(stack);
        return category.getString().isBlank() ? slotLabel(slot) : category;
    }

    private record CaptionText(CaptionLine category, CaptionLine name, CaptionLine origin, float nameScale) {}

    private record CaptionLine(FormattedCharSequence glyphs, float width, float glyphScale) {
        void render(GuiGraphics g, int x, int y, int w, int color, boolean leftAligned) {
            float start = leftAligned ? x : x + w - width;
            GuiTextHelper.drawScaledString(g, Minecraft.getInstance().font, glyphs, start, y, glyphScale, color, false);
        }
    }

    private static CaptionText captionText(Component category, ItemStack stack, int width) {
        var name = BackpackEquipmentRenderer.displayName(stack).copy().withStyle(ChatFormatting.BOLD);
        float nameScale = Math.min(weaponNameScale(), Math.max(1.25f, width / (float) Math.max(1, textWidth(name, 1f))));
        return new CaptionText(captionLine(category, width, 1f), captionLine(name, width, nameScale),
                captionLine(BackpackEquipmentRenderer.origin(stack), width, 1f), nameScale);
    }

    private static void drawCaption(GuiGraphics g, Component category, ItemStack stack, int x, int y, int w,
                                    boolean leftAligned) {
        var caption = captionText(category, stack, w);
        // Grow upwards from the footer, without moving the model or reserving blank lines.
        int descriptionHeight = drawDescription(g, stack, x, y + captionHeight(), w, leftAligned);
        y -= descriptionHeight;
        int right = x + w;
        int nameBottom = y + lineHeight(1f) + px(6) + lineHeight(weaponNameScale());
        int nameWidth = Mth.ceil(caption.name.width);
        int categoryWidth = Mth.ceil(caption.category.width) + 6;
        int start = leftAligned ? x + categoryWidth : right - nameWidth;
        int end = leftAligned ? x + nameWidth : right - categoryWidth;
        if (end - start >= 12) {
            int seam = y + lineHeight(1f) / 2;
            g.fill(start, seam, end, seam + 1, 0x80839CB5);
            cutPlate(g, leftAligned ? end - 10 : start, seam - 1, 10, 3, 0, 2, MINT);
        }
        caption.category.render(g, x, y, w, INFO, leftAligned);
        caption.name.render(g, x, nameBottom - lineHeight(caption.nameScale), w, INK, leftAligned);
        caption.origin.render(g, x, nameBottom + px(3), w, MUTED, leftAligned);
    }

    // Only one description is on screen. Cache the wrapped glyphs, never the player's stack.
    private record Description(String key, Language language, int width, List<CaptionLine> lines) {}
    private static Description lastDescription;

    private static int drawDescription(GuiGraphics g, ItemStack stack, int x, int bottom, int w, boolean leftAligned) {
        String key = TaczClientApi.gunDescriptionKey(stack);
        if (key.isBlank()) return 0;
        int width = Math.min(w, 330);
        Language language = Language.getInstance();
        if (lastDescription == null || lastDescription.language != language
                || !lastDescription.key.equals(key) || lastDescription.width != width) {
            lastDescription = new Description(key, language, width, wrapDescription(key, width));
        }
        var lines = lastDescription.lines;
        int step = lineHeight(1f) + 2;
        for (int i = 0; i < lines.size(); i++) {
            lines.get(i).render(g, x, bottom - (lines.size() - i) * step, w, 0xFFD6DEE7, leftAligned);
        }
        return lines.isEmpty() ? 0 : lines.size() * step + 5;
    }

    private static List<CaptionLine> wrapDescription(String key, int width) {
        if (!Language.getInstance().has(key)) return List.of();
        String text = ChatFormatting.stripFormatting(Component.translatable(key).getString());
        if (text == null || text.isBlank()) return List.of();
        var font = Minecraft.getInstance().font;
        int max = (int) (width / BODY_SCALE);
        var lines = font.getSplitter().splitLines(Component.literal(text.strip()), max, Style.EMPTY);
        var result = new ArrayList<CaptionLine>(3);
        for (int i = 0; i < Math.min(lines.size(), 3); i++) {
            var line = lines.get(i);
            var glyphs = Language.getInstance().getVisualOrder(line);
            if (i == 2 && lines.size() > 3) {
                String prefix = font.plainSubstrByWidth(line.getString(), max - font.width("..."));
                glyphs = Component.literal(prefix.stripTrailing() + "...").getVisualOrderText();
            }
            result.add(new CaptionLine(glyphs, font.width(glyphs) * BODY_SCALE, BODY_SCALE));
        }
        return result;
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
