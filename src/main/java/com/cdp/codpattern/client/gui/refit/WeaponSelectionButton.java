package com.cdp.codpattern.client.gui.refit;

import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackEquipmentRenderer;
import com.cdp.codpattern.compat.lrtactical.LrTacticalClientApi;
import com.cdp.codpattern.compat.tacz.client.TaczClientApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

public class WeaponSelectionButton extends Button {

    private final ItemStack weapon;
    private final ResourceLocation texture;
    private final int UNIT_LENGTH;

    public WeaponSelectionButton(int x, int y, int width, int height, ItemStack weapon, ResourceLocation texture, OnPress onPress, int UNIT_LENGTH) {
        super(x, y, width, height, weapon.getHoverName(), onPress, DEFAULT_NARRATION);
        this.weapon = weapon;
        this.texture = texture;
        this.UNIT_LENGTH = UNIT_LENGTH;
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        UiCanvas.of(graphics).fillGradient(this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height, 0xDA5C565C, 0xED292729);

        UiCanvas.of(graphics).fillGradient(this.getX(), this.getY(), this.getX() - 3, this.getY() + this.height, 0xC019181A, 0xC019181A);

        if (isHoveredOrFocused()) {
            UiCanvas.of(graphics).fillGradient(this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height, 0xD0141A14, 0xD02A2F2A);

            UiCanvas.of(graphics).fillGradient(this.getX(), this.getY(), this.getX() + this.width, this.getY() + 1, 0xD0145200, 0xD0145200);
        }

        if (texture != null) {
            int textureWidth = this.width / 4 * 3;
            int textureHeight = textureWidth / 3;
            int textureX = this.getX() + (this.width / 8);
            int textureY = this.getY() + (this.height / 4);
            UiCanvas.of(graphics).blitTinted(texture, textureX, textureY, textureWidth, textureHeight,
                    isHoveredOrFocused() ? 0xffffffff : 0xffd9d9d9);
        } else {
            // 近战武器等无 HUD 贴图的物品 - 放大渲染以匹配枪械贴图的视觉大小
            float scale = 3f;
            int itemSize = (int) (16 * scale);
            int x = this.getX() + (this.width - itemSize) / 2;
            int y = this.getY() + (this.height / 4);
            graphics.pose().pushPose();
            graphics.pose().translate(x, y, 0);
            graphics.pose().scale(scale, scale, 1);
            BackpackEquipmentRenderer.renderItemIcon(graphics, weapon);
            graphics.pose().popPose();
        }

        if (isHoveredOrFocused() && Minecraft.getInstance().screen != null) {
            UiCanvas.of(graphics).renderTooltip(Minecraft.getInstance().font, weapon.getHoverName(), mouseX, mouseY);
        }

        Minecraft minecraft = Minecraft.getInstance();
        int textMaxWidth = Math.max(16, this.width - 4);
        int referenceLineHeight = GuiTextHelper.referenceLineHeight(minecraft.font);

        //显示枪名
        GuiTextHelper.drawReferenceEllipsizedString(
                graphics,
                minecraft.font,
                weapon.getHoverName(),
                this.getX() + 2,
                this.getY() + this.height - referenceLineHeight - 1,
                textMaxWidth,
                0xDDFFFFFF,
                false
        );

        //显示枪包名 / LR Tactical 包名
        Component packName = TaczClientApi.getGunPackName(weapon);
        if (packName == null) {
            packName = LrTacticalClientApi.getLrItemPackName(weapon);
        }
        if (packName != null && this.height >= referenceLineHeight * 2 + 4) {
            GuiTextHelper.drawReferenceEllipsizedString(
                    graphics,
                    minecraft.font,
                    packName,
                    this.getX() + 2,
                    this.getY() + 2,
                    textMaxWidth,
                    0xDDFFFFFF,
                    false
            );
        }
    }
}
