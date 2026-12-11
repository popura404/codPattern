package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.refit.BackpackActionButton;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackUi;
import com.cdp.codpattern.network.RenameBackpackPacket;
import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

public class RenameBackpackScreen extends Screen {

    private static final int BOX_WIDTH = 200;
    private static final Component PROMPT = Component.translatable("screen.codpattern.rename_backpack.prompt");
    private final BackpackMenuScreen parent;
    private final int backpackId;
    private final String currentName;
    private final Component header;
    private EditBox nameBox;
    private BackpackActionButton confirmButton;

    public RenameBackpackScreen(BackpackMenuScreen parent, int backpackId, String currentName) {
        super(Component.translatable("screen.codpattern.rename_backpack.title"));
        this.parent = parent;
        this.backpackId = backpackId;
        this.currentName = currentName == null ? "" : currentName;
        this.header = Component.translatable("screen.codpattern.rename_backpack.header", backpackId);
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;
        int centerY = this.height / 2;
        int left = centerX - BOX_WIDTH / 2;

        nameBox = new EditBox(this.font, left, centerY - 20, BOX_WIDTH, 20,
                Component.translatable("screen.codpattern.rename_backpack.name_label"));
        nameBox.setMaxLength(32);
        nameBox.setTextColor(BackpackUi.INK);
        nameBox.setValue(currentName);
        nameBox.setFocused(true);
        nameBox.setResponder(value -> confirmButton.active = !value.trim().isEmpty());
        addRenderableWidget(nameBox);
        setInitialFocus(nameBox);

        confirmButton = new BackpackActionButton(
                left,
                centerY + 10,
                98,
                20,
                Component.translatable("screen.codpattern.common.confirm"),
                btn -> submit(),
                BackpackUi.PRIMARY_INK,
                BackpackUi.PRIMARY_INK,
                true
        );
        confirmButton.active = !currentName.trim().isEmpty();

        BackpackActionButton cancelButton = new BackpackActionButton(
                left + 102,
                centerY + 10,
                98,
                20,
                Component.translatable("screen.codpattern.common.cancel"),
                btn -> onClose(),
                BackpackUi.INK,
                BackpackUi.JOINED_MINT
        );

        addRenderableWidget(confirmButton);
        addRenderableWidget(cancelButton);

        nameBox.moveCursorToEnd();
        nameBox.setFocused(true);
        this.setInitialFocus(nameBox);
        this.setFocused(nameBox);
    }

    @Override
    public void tick() {
        if (nameBox != null) {
            nameBox.tick();
        }
    }

    @Override
    public void render(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int centerX = width / 2, centerY = height / 2;
        BackpackUi.background(graphics, width, height);
        BackpackUi.dialogPanel(graphics, centerX - BOX_WIDTH / 2 - 12, centerY - 62, BOX_WIDTH + 24, 104);
        drawLine(graphics, header, centerY - 50, BackpackUi.INK);
        drawLine(graphics, PROMPT, centerY - 35, BackpackUi.MUTED);
        super.render(graphics, mouseX, mouseY, partialTick);
        // Repaint the native border without changing EditBox text insets, selection or cursor placement.
        graphics.renderOutline(nameBox.getX() - 1, nameBox.getY() - 1, nameBox.getWidth() + 2, nameBox.getHeight() + 2,
                nameBox.isFocused() ? BackpackUi.JOINED_MINT : 0xFF526E6C);
    }

    private void drawLine(GuiGraphics graphics, Component line, int y, int ink) {
        // Keep the original 15 px line pitch at GUI scale 1 and fit long translations.
        int textWidth = font.width(line);
        float scale = Math.min(GuiTextHelper.referenceScale(),
                Math.min(13f / font.lineHeight, BOX_WIDTH / (float) Math.max(1, textWidth)));
        GuiTextHelper.drawScaledString(graphics, font, line.getVisualOrderText(), width / 2 - textWidth * scale / 2f,
                y, scale, ink, false);
    }

    private void submit() {
        String newName = nameBox.getValue().trim();
        if (newName.isEmpty()) {
            return;
        }
        ModNetworkChannel.sendToServer(new RenameBackpackPacket(backpackId, newName));
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) {
            onClose();
            return true;
        }
        if (getFocused() == nameBox && (keyCode == 257 || keyCode == 335)) {
            submit();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
