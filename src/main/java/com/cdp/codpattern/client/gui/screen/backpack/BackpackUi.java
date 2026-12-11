package com.cdp.codpattern.client.gui.screen.backpack;

import com.cdp.codpattern.app.tdm.model.TdmClientModePresentations;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.KeycapRenderer;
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
    public static final int INK = 0xFFF1F3EE;
    public static final int MUTED = 0xFFB3BEB8;
    public static final int ACCENT = TdmClientModePresentations.TEAM_DEATHMATCH_ACCENT_COLOR;
    public static final int JOINED_MINT = 0xFF96D8B8;
    public static final int JOINED_INK = 0xFF111414;
    public static final int JOINED_MUTED = 0xFF25302D;
    public static final int PRIMARY_INK = 0xFF111B19;
    public static final int AMBER = 0xFFFFD89B;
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
    private static final int LINE = 0xFF3B4946;

    private BackpackUi() {}

    public static Component slotLabel(BackpackSlot slot) {
        return Component.translatable("screen.codpattern.loadout.slot." + slot.key());
    }

    public static void background(GuiGraphics g, int width, int height) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, .97f);
        g.blit(STUDIO_WASH, 0, 0, width, height, 0f, 0f, 192, 108, 192, 108);
        RenderSystem.setShaderColor(1f, 1f, 1f, .9f);
        // Anchor the contour sheet to the preview side at its printed aspect ratio.
        int printWidth = Math.min(width, Math.round(height * 1.6f));
        int printHeight = Math.round(printWidth / 1.6f);
        g.blit(CONTOURS, width - printWidth, 0, printWidth, printHeight, 0f, 0f, 960, 600, 960, 600);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    public static void dialogPanel(GuiGraphics g, int x, int y, int w, int h) {
        horizontalGradient(g, x, y, w, h, 0xF4122025, 0xF11C2C31);
        horizontalGradient(g, x, y, w, 1, 0xFFA3CEBD, 0x405F847E);
        cutPlate(g, x, y, Math.min(26, w), 3, 0, 2, JOINED_MINT);
    }

    public static void bagFace(GuiGraphics g, Button b, boolean joined, boolean engaged) {
        int x = b.getX(), y = b.getY(), w = b.getWidth(), h = b.getHeight();
        var feedback = LoadoutFeedback.update(b, engaged || LoadoutFeedback.keyboardFocus(b), b.isHovered());
        float light = feedback.highlight();
        int left = joined ? LoadoutFeedback.mix(light, 0xFF31584F, 0xFF3B695D)
                : LoadoutFeedback.mix(light, 0xD4142127, 0xFF304F4E);
        int right = joined ? 0x8C1D3736 : 0x6A1C2F33;
        int dots = LoadoutFeedback.mix(light, joined ? 0x989FE8C8 : 0x46799C92, 0xFFBEF5DE);
        LoadoutPlate.row(g, x, y, w, h, feedback, left, right, dots);
        if (joined || light > 0f) {
            int length = Math.min(w, Math.round(h * .6f + (w - h * .6f) * light));
            int ink = joined ? JOINED_MINT : LoadoutFeedback.mix(light, 0x0094C2B7, 0xFF94C2B7);
            horizontalGradient(g, x, y + h - 1, length, 1, ink, ink & 0x00FFFFFF);
        }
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
        int artHeight = seam - y, stripHeight = y + h - seam;
        // Overview slots share a quiet backing and have no button, focus or name plate.
        if (!button.active) {
            horizontalGradient(g, x, y, w, h, 0x55101D22, 0x20132028);
            horizontalGradient(g, x, y, w, 1, 0x477A9A95, 0x097A9A95);
            return;
        }
        var feedback = LoadoutFeedback.update(button, previewed, button.isHovered());
        float light = feedback.highlight();
        LoadoutPlate.row(g, x, y, w, artHeight, feedback,
                LoadoutFeedback.mix(light, 0xEE132229, 0xFF40695D),
                LoadoutFeedback.mix(light, 0xAC24373C, 0xE821383A),
                LoadoutFeedback.mix(light, 0x497D9A97, 0xDDB7DFD0));
        if (light > 0f) {
            slotInlay(g, x, y, w / 2, artHeight, slot, variation, .22f * light, catalog);
            horizontalGradient(g, x, y, Math.round(w * light), 1, 0xC6C6F5DF, 0x00C6F5DF);
        }

        // Size the printed name strip to its text, leaving the trailing status area on the dark face.
        horizontalGradient(g, x, seam, w, stripHeight, 0xFF1B2A31, 0xCE101E23);
        int printed = Mth.clamp(textEnd - x + 2, 0, w);
        int bevel = Math.min(stripHeight / 2, w - printed);
        int band = Math.min(w, printed + bevel + 3);
        if (previewed) {
            cutPlate(g, x, seam, band, stripHeight, 0, bevel,
                    LoadoutFeedback.mix(light, 0xFF94C7B7, 0xFFBCEAD2));
            horizontalGradient(g, x, seam, band, 1, 0xDDFFFFFF, 0x33FFFFFF);
            int tail = Math.min(w - band - 2, Math.round(light * (bevel + 3)));
            if (!catalog && tail > bevel) cutPlate(g, x + band - bevel + 2, seam, tail + bevel, stripHeight,
                    bevel, bevel, 0x9284C8AD);
        } else {
            cutPlate(g, x, seam, band, stripHeight, 0, bevel, 0xC5304346);
        }
        if (LoadoutFeedback.keyboardFocus(button)) LoadoutFeedback.focusRing(g, x, y, w, h);
    }

    public static void actionFace(GuiGraphics g, AbstractWidget button, boolean hot) {
        int x = button.getX(), y = button.getY(), w = button.getWidth(), h = button.getHeight();
        var feedback = LoadoutFeedback.update(button, hot, hot);
        float light = feedback.highlight();
        LoadoutPlate.control(g, x, y, w, h, feedback.pointer(), LoadoutFeedback.mix(light, 0xFF24363B, 0xFF3C6059),
                LoadoutFeedback.mix(light, 0x8B233337, 0xC02E4443), 0x8FA8CABD);
        controlRule(g, x, y, w, h, light);
        if (LoadoutFeedback.keyboardFocus(button)) LoadoutFeedback.focusRing(g, x, y, w, h);
    }

    /** A latched selection stays legible while its separate hover highlight fades. */
    public static void choiceFace(GuiGraphics g, AbstractWidget button, int x, int y, int w, int h,
                                  boolean enabled, boolean selected, boolean hot) {
        var feedback = LoadoutFeedback.update(button, enabled && hot, enabled && hot);
        float light = feedback.highlight();
        if (enabled && selected) {
            LoadoutPlate.selected(g, x, y, w, h, light);
        } else if (enabled) {
            LoadoutPlate.control(g, x, y, w, h, feedback.pointer(),
                    LoadoutFeedback.mix(light, 0xE318292F, 0xFF33514F), 0x94213035, 0x7396B6A8);
            if (light > 0f) controlRule(g, x, y, w, h, light);
        } else {
            LoadoutPlate.control(g, x, y, w, h, 0f, 0xA91A2528, 0x53232F31, 0);
        }
        if (enabled && LoadoutFeedback.keyboardFocus(button)) {
            LoadoutFeedback.focusRing(g, x, y, w, h, selected ? PRIMARY_INK : 0xFFCEF2E9);
        }
    }

    private static void controlRule(GuiGraphics g, int x, int y, int w, int h, float light) {
        int bottom = y + h;
        int reach = Math.round(w * (.14f + .86f * light));
        int ink = LoadoutFeedback.mix(light, 0x98647E78, 0xFFB1D9C9);
        g.fill(x, bottom - 1, x + reach, bottom, ink);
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
        title(g, x, y, width, label, TITLE_SCALE);
    }

    public static void title(GuiGraphics g, int x, int y, int width, Component label, float scale) {
        int h = lineHeight(scale);
        int cut = Math.min(5, Math.min(h / 4, x / 4));
        if (cut > 0) {
            cutPlate(g, x - 3 * cut, y + 1, cut + 3, h - 3, cut, cut, JOINED_MINT);
            cutPlate(g, x - 4 * cut, y + 1, cut + 2, h - 3, cut, cut, 0x7775BFA9);
        }
        text(g, label, x, y, width, scale, INK);
    }

    public static void heading(GuiGraphics g, Component label, int x, int y, int width) {
        text(g, label, x, y, width, 1f, MUTED);
        int ruleY = y + lineHeight(1f) + px(4);
        headingRule(g, x, ruleY, width);
    }

    public static void headingRule(GuiGraphics g, int x, int y, int width) {
        horizontalGradient(g, x, y, width, 1, 0xFF71908B, LINE);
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
            g.fill(start, seam, end, seam + 1, 0x9966817D);
            cutPlate(g, leftAligned ? end - 10 : start, seam - 1, 10, 3, 0, 2, ACCENT);
        }
        caption.category.render(g, x, y, w, JOINED_MINT, leftAligned);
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
            lines.get(i).render(g, x, bottom - (lines.size() - i) * step, w, 0xFFCDD9D5, leftAligned);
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
