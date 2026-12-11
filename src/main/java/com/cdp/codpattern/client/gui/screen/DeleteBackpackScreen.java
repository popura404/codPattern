package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.client.gui.screen.backpack.BackpackUi;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutFeedback;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutPlate;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineLabel;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;

/** Keep the vanilla confirmation flow, including its button bounds, delay and Escape handling. */
final class DeleteBackpackScreen extends ConfirmScreen {
    private static final int PADDING = 12;
    private final Component prompt;
    private MultiLineLabel lines;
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
            lines = MultiLineLabel.create(font, prompt, width - 50);
            int contentWidth = Math.max(width - 2 * original.getX(), Math.max(font.width(title), lines.getWidth()));
            panelWidth = Math.min(width, contentWidth + 2 * PADDING);
            panelTop = Math.max(0, original.getY() - PADDING - 20 - lines.getLineCount() * font.lineHeight - 14);
            panelBottom = Math.min(height, original.getY() + original.getHeight() + PADDING);
        }
        super.addExitButton(BackpackUi.button(original.getX(), original.getY(), original.getWidth(),
                original.getHeight(), original.getMessage(), original::onPress,
                (g, button) -> drawAction(g, button, destructive)));
    }

    private void drawAction(GuiGraphics g, Button button, boolean destructive) {
        int x = button.getX(), y = button.getY(), w = button.getWidth(), h = button.getHeight();
        boolean hot = LoadoutFeedback.hot(button);
        int ink = button.active ? BackpackUi.INK : BackpackUi.MUTED;
        if (destructive && button.active) {
            var feedback = LoadoutFeedback.update(button, hot, button.isHovered());
            float light = feedback.highlight();
            ink = LoadoutFeedback.mix(light, 0xFFFF988E, 0xFFFFD4CC);
            LoadoutPlate.control(g, x, y, w, h, feedback.pointer(),
                    LoadoutFeedback.mix(light, 0xFF3E2D30, 0xFF71393A), 0xAD422C30, 0x73FF988E);
            g.fill(x, y + h - 1, x + Math.round(w * (.18f + .82f * light)), y + h, ink);
            if (LoadoutFeedback.keyboardFocus(button)) LoadoutFeedback.focusRing(g, x, y, w, h);
        } else {
            BackpackUi.choiceFace(g, button, x, y, w, h, button.active, false, hot);
        }
        g.drawCenteredString(font, button.getMessage(), x + w / 2, y + (h - font.lineHeight) / 2, ink);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        BackpackUi.background(graphics, width, height);
        BackpackUi.dialogPanel(graphics, (width - panelWidth) / 2, panelTop, panelWidth, panelBottom - panelTop);
        graphics.drawCenteredString(font, title, width / 2, panelTop + PADDING, BackpackUi.INK);
        lines.renderCentered(graphics, width / 2, panelTop + PADDING + 20, font.lineHeight, BackpackUi.MUTED);
        for (var child : renderables) child.render(graphics, mouseX, mouseY, partialTick);
    }
}
