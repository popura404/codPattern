package com.cdp.codpattern.client.gui.modern;

import com.cdp.codpattern.mixin.accessor.EditBoxAccessor;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Keep the input widget's native editing, scrolling, focus and narration behavior. */
public final class CanvasEditBox extends EditBox {
    private final Font font;

    public CanvasEditBox(Font font, int x, int y, int width, int height, Component label) {
        this(font, x, y, width, height, null, label);
    }

    public CanvasEditBox(Font font, int x, int y, int width, int height, EditBox previous, Component label) {
        super(font, x, y, width, height, previous, label);
        this.font = font;
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!isVisible() || width <= 0 || height <= 0) return;
        EditBoxAccessor state = (EditBoxAccessor) (Object) this;
        UiCanvas ui = UiCanvas.of(graphics);
        int x = getX(), y = getY();
        boolean bordered = state.codpattern$bordered();
        if (bordered) {
            ui.fill(x - 1, y - 1, x + width + 1, y + height + 1, isFocused() ? 0xFFFFFFFF : 0xFFA0A0A0);
            ui.fill(x, y, x + width, y + height, 0xFF000000);
        }
        if (getInnerWidth() <= 0) return;
        int left = bordered ? x + 4 : x;
        int top = bordered ? y + (height - 8) / 2 : y;
        int color = state.codpattern$editable() ? state.codpattern$textColor() : state.codpattern$textColorUneditable();
        if ((color >>> 24) == 0) color |= 0xFF000000;
        String value = getValue();
        int offset = Mth.clamp(state.codpattern$displayPos(), 0, value.length());
        String text = font.plainSubstrByWidth(value.substring(offset), getInnerWidth());
        int cursor = getCursorPosition() - offset;
        int anchor = Mth.clamp(state.codpattern$highlightPos() - offset, 0, text.length());
        int clipped = Mth.clamp(cursor, 0, text.length());
        int caretX = left + font.width(text.substring(0, clipped));
        boolean insert = getCursorPosition() < value.length() || value.length() >= state.codpattern$maxLength();
        ui.clipLocal(x, y, x + width, y + height);
        try {
            if (anchor != clipped) {
                int anchorX = left + font.width(text.substring(0, anchor));
                ui.fill(Math.min(caretX, anchorX) - 1, top - 1, Math.max(caretX, anchorX),
                        top + font.lineHeight + 1, 0xC03C65AB);
            }
            if (!text.isEmpty()) {
                ui.drawString(font, state.codpattern$formatter().apply(text, offset), left, top, color, true);
            } else if (!isFocused() && state.codpattern$hint() != null) {
                ui.drawString(font, state.codpattern$hint(), left, top, color, true);
            }
            if (!insert && state.codpattern$suggestion() != null)
                ui.drawString(font, state.codpattern$suggestion(), caretX, top, 0xFF808080, true);
            if (isFocused() && cursor == clipped && state.codpattern$frame() / 6 % 2 == 0) {
                if (insert) ui.fill(caretX, top - 1, caretX + 1, top + font.lineHeight + 1, 0xFFD0D0D0);
                else ui.drawString(font, "_", caretX, top, color, true);
            }
        } finally {
            ui.disableScissor();
        }
    }
}
