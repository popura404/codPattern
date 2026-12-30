package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.client.gui.modern.CanvasButton;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import java.util.List;

/** Keep confirmation input handling, delay and narration. */
public final class VoteDialogScreen extends ConfirmScreen {
    private final Component body;
    private List<FormattedCharSequence> lines = List.of();

    public VoteDialogScreen(BooleanConsumer callback, Component title, Component body, Component yes, Component no) {
        super(callback, title, body, yes, no);
        this.body = body;
    }

    @Override protected void init() {
        super.init();
        lines = font.split(body, Math.max(1, width - 50));
    }

    @Override protected void addExitButton(Button b) {
        super.addExitButton(CanvasButton.create(b.getMessage(), ignored -> b.onPress(),
                b.getX(), b.getY(), b.getWidth(), b.getHeight()));
    }

    @Override public void render(GuiGraphics g, int x, int y, float partialTick) {
        UiCanvas ui = UiCanvas.of(g);
        ui.fillGradient(0, 0, width, height, 0xc0101010, 0xd0101010);
        int top = Mth.clamp((height - lines.size() * font.lineHeight) / 2 - 20 - font.lineHeight, 10, 80);
        ui.drawCenteredString(font, title, width / 2, top, 0xffffffff);
        top += 20;
        for (var line : lines) {
            ui.drawCenteredString(font, line, width / 2, top, 0xffffffff);
            top += font.lineHeight;
        }
        for (var child : renderables) child.render(g, x, y, partialTick);
    }
}
