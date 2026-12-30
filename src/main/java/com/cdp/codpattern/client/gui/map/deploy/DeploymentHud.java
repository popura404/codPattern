package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.client.gui.modern.UiCanvas;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/** Draw and hit-test the same controls. Labels and actions are rebuilt only when their model changes. */
final class DeploymentHud {
    static final int BAR = 0xFF11191F, PANEL = 0xF41A242C, TILE = 0xFF2A3843;
    static final int INK = 0xFF111C23, WHITE = 0xFFF1F6FA, MUTED = 0xFFADC1CF;
    static final int GOLD = 0xFFFFC256, BLUE = 0xFF6CC3FF, WARNING = 0xFFFF9586;
    private final List<Cell> cells = new ArrayList<>();
    private final Font font;
    private int modalStart;
    private int tooltipWidth;
    private String tooltipText;
    private List<FormattedCharSequence> tooltipLines;

    private record Cell(int x, int y, int width, int height, int fill, int color,
                        String label, String full, Runnable action) {
        boolean hit(double mx, double my) {
            return mx >= x && mx < x + width && my >= y && my < y + height;
        }
    }

    DeploymentHud(Font font) { this.font = font; }
    void clear() { cells.clear(); modalStart = 0; }
    void beginOverlay() { modalStart = cells.size(); }
    static String t(String key, Object... args) { return I18n.get("screen.codpattern.deploy." + key, args); }
    static String admin(String key, Object... args) { return I18n.get("screen.codpattern.map_admin." + key, args); }

    void panel(int x, int y, int width, int height, int fill) {
        cells.add(new Cell(x, y, width, height, fill, 0, "", "", null));
    }

    void text(int x, int y, int width, String text, int color) {
        add(x, y, width, 13, 0, color, text, null);
    }

    void button(int x, int y, int width, String label, boolean chosen, Runnable action) {
        add(x, y, width, 20, chosen ? GOLD : TILE, chosen ? INK : WHITE, label, action);
    }

    void add(int x, int y, int width, int height, int fill, int color, String text, Runnable action) {
        int available = width - (action == null ? 0 : 12);
        String label = font.width(text) <= available ? text : font.plainSubstrByWidth(text, Math.max(1, available - 8)) + "…";
        cells.add(new Cell(x, y, width, height, fill, color, label, text, action));
    }

    boolean click(double x, double y) {
        for (int i = cells.size() - 1; i >= modalStart; i--) {
            var cell = cells.get(i);
            if (cell.hit(x, y)) {
                if (cell.action != null) cell.action.run();
                return true;
            }
        }
        return false;
    }

    void render(GuiGraphics g, int mx, int my, int width, int height) {
        var ui = UiCanvas.of(g);
        String tooltip = null;
        for (int i = 0; i < cells.size(); i++) {
            var c = cells.get(i);
            boolean hover = i >= modalStart && c.hit(mx, my);
            if (c.fill != 0) ui.fill(c.x, c.y, c.x + c.width, c.y + c.height, c.fill);
            if (c.action != null && hover) {
                ui.fill(c.x, c.y, c.x + c.width, c.y + c.height, 0x22FFFFFF);
                ui.fill(c.x, c.y, c.x + 2, c.y + c.height, WHITE);
            }
            if (!c.label.isEmpty()) ui.drawString(font, c.label, c.x + (c.action == null ? 0 : 6),
                    c.y + (c.height - font.lineHeight) / 2, c.color, false);
            if (hover) tooltip = c.full.equals(c.label) ? null : c.full;
        }
        if (tooltip != null) {
            int wrap = Math.max(1,Math.min(310,width-20));
            if (wrap != tooltipWidth || !tooltip.equals(tooltipText)) {
                tooltipText = tooltip;
                tooltipWidth = wrap;
                tooltipLines = font.split(Component.literal(tooltip), wrap);
            }
            var lines = tooltipLines;
            int count = Math.min(lines.size(), Math.max(1,(height-16)/12));
            int x = Mth.clamp(mx + 8, 3, width - wrap - 17);
            int y = Mth.clamp(my + 14, 3, height - count * 12 - 14);
            ui.fill(x, y, x + wrap + 14, y + count * 12 + 10, BAR);
            for (int i = 0; i < count; i++) {
                if (i == count - 1 && lines.size() > count) ui.drawString(font, "…", x + 7, y + 5, WHITE, false);
                else ui.drawString(font, lines.get(i), x + 7, y + 5, WHITE, false);
                y += 12;
            }
        }
    }
}
