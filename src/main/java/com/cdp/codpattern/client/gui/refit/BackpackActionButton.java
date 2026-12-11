package com.cdp.codpattern.client.gui.refit;

import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackUi;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutFeedback;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutPlate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.jetbrains.annotations.NotNull;

/** Dialog actions use the same focus and hover treatment as the loadout tabs. */
public class BackpackActionButton extends Button {
    private final int normalColor;
    private final int hoverColor;
    private final boolean primary;
    private boolean wasHot;

    public BackpackActionButton(int x, int y, int width, int height, Component label, OnPress onPress,
                                int normalColor, int hoverColor) {
        this(x, y, width, height, label, onPress, normalColor, hoverColor, false);
    }

    public BackpackActionButton(int x, int y, int width, int height, Component label, OnPress onPress,
                                int normalColor, int hoverColor, boolean primary) {
        super(x, y, width, height, label, onPress, DEFAULT_NARRATION);
        this.normalColor = normalColor;
        this.hoverColor = hoverColor;
        this.primary = primary;
    }

    @Override
    public void renderWidget(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean hot = active && LoadoutFeedback.hot(this);
        if (hot && !wasHot && minecraft.player != null) {
            minecraft.player.playNotifySound(SoundEvents.BAMBOO_WOOD_BUTTON_CLICK_ON, SoundSource.PLAYERS, 0.5f, 1.2f);
        }
        wasHot = hot;
        float light = BackpackUi.actionFace(graphics, this, hot,
                primary ? LoadoutPlate.Tone.SELECTED : LoadoutPlate.Tone.STANDARD);
        int ink = active ? LoadoutFeedback.mix(light, normalColor, hoverColor) : BackpackUi.MUTED;
        int textY = getY() + (height - GuiTextHelper.referenceLineHeight(minecraft.font)) / 2;
        GuiTextHelper.drawReferenceCenteredEllipsizedString(graphics, minecraft.font, getMessage(),
                getX() + width / 2, textY, width - 12, ink, false);
    }
}
