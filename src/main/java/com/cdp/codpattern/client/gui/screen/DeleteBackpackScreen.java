package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackUi;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutFeedback;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutPlate;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/** Keep the vanilla confirmation flow, including its button bounds, delay and Escape handling. */
final class DeleteBackpackScreen extends ConfirmScreen {
    private static final int PADDING = 12;
    private final Component prompt;
    private List<FormattedCharSequence> lines = List.of();
    private int panelWidth, panelTop, panelBottom;

    DeleteBackpackScreen(BooleanConsumer callback, Component title, Component message) {
        super(callback, title, message);
        prompt = message;
    }

    @Override
    protected void addExitButton(Button original) {
        boolean destructive = original.getMessage().equals(yesButton);
        if (destructive) {
            // Measure the same wrapped prompt as ConfirmScreen once per layout.
            lines = font.split(prompt, Math.max(1, width - 50));
            int textWidth = lines.stream().mapToInt(font::width).max().orElse(0);
            int contentWidth = Math.max(width - 2 * original.getX(), Math.max(font.width(title), textWidth));
            panelWidth = Math.min(width, contentWidth + 2 * PADDING);
            panelTop = Math.max(0, original.getY() - PADDING - 20 - lines.size() * font.lineHeight - 14);
            panelBottom = Math.min(height, original.getY() + original.getHeight() + PADDING);
        }
        super.addExitButton(BackpackUi.button(original.getX(), original.getY(), original.getWidth(),
                original.getHeight(), original.getMessage(), original::onPress,
                (g, button) -> drawAction(g, button, destructive)));
    }

    private void drawAction(GuiGraphics g, Button button, boolean destructive) {
        int x = button.getX(), y = button.getY(), w = button.getWidth(), h = button.getHeight();
        float light = BackpackUi.actionFace(g, button, LoadoutFeedback.hot(button),
                destructive ? LoadoutPlate.Tone.DANGER : LoadoutPlate.Tone.STANDARD);
        int ink = destructive ? LoadoutFeedback.mix(light, 0xFFFFA39A, 0xFFFFD4CC)
                : LoadoutFeedback.mix(light, BackpackUi.INK, BackpackUi.INFO);
        GuiTextHelper.drawReferenceCenteredEllipsizedString(g, font, button.getMessage(), x + w / 2,
                y + (h - GuiTextHelper.referenceLineHeight(font)) / 2, w - 12,
                button.active ? ink : BackpackUi.MUTED, false);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        BackpackUi.background(graphics, width, height);
        BackpackUi.dialogPanel(graphics, (width - panelWidth) / 2, panelTop, panelWidth, panelBottom - panelTop);
        UiCanvas.of(graphics).drawCenteredString(font, title, width / 2, panelTop + PADDING, BackpackUi.INK);
        int y = panelTop + PADDING + 20;
        for (var line : lines) {
            UiCanvas.of(graphics).drawString(font, line, width / 2 - font.width(line) / 2, y, BackpackUi.MUTED, true);
            y += font.lineHeight;
        }
        for (var child : renderables) child.render(graphics, mouseX, mouseY, partialTick);
    }
}
