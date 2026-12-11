package com.cdp.codpattern.client.gui.refit;

import com.cdp.codpattern.client.gui.CodTheme;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackUi;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutFeedback;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutScale;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 右键上下文菜单
 * 用于背包卡片的 重命名/复制/删除 操作
 */
public class BackpackContextMenu implements Renderable, GuiEventListener, NarratableEntry {

    private int x;
    private int y;
    private int width;
    private int height;
    private boolean visible = false;
    private final List<MenuItem> items = new ArrayList<>();
    private int hoveredIndex = -1;
    private long hoverStartedAt;
    private Consumer<BackpackContextMenu> onClose;

    public static class MenuItem {
        public final net.minecraft.network.chat.Component label;
        public final Runnable action;
        public final int textColor;
        public final int hoverTextColor;

        public MenuItem(net.minecraft.network.chat.Component label, Runnable action) {
            this(label, action, BackpackUi.INK, BackpackUi.JOINED_MINT);
        }

        public MenuItem(net.minecraft.network.chat.Component label, Runnable action, int textColor, int hoverTextColor) {
            this.label = label;
            this.action = action;
            this.textColor = textColor;
            this.hoverTextColor = hoverTextColor;
        }
    }

    public BackpackContextMenu() {
        this.width = menuWidth();
    }

    /**
     * 添加菜单项
     */
    public void addItem(net.minecraft.network.chat.Component label, Runnable action) {
        items.add(new MenuItem(label, action));
        recalculateHeight();
    }

    /**
     * 添加带自定义颜色的菜单项
     */
    public void addItem(net.minecraft.network.chat.Component label, Runnable action, int textColor, int hoverTextColor) {
        items.add(new MenuItem(label, action, textColor, hoverTextColor));
        recalculateHeight();
    }

    /**
     * 清空所有菜单项
     */
    public void clearItems() {
        items.clear();
        recalculateHeight();
    }

    private void recalculateHeight() {
        this.width = menuWidth();
        this.height = items.size() * menuItemHeight() + menuPadding() * 2;
    }

    /**
     * 显示菜单在指定位置
     */
    public void show(int x, int y, int screenWidth, int screenHeight) {
        // 确保菜单不超出屏幕边界
        if (x + width > screenWidth) {
            x = screenWidth - width - 5;
        }
        if (y + height > screenHeight) {
            y = screenHeight - height - 5;
        }
        if (x < 5) x = 5;
        if (y < 5) y = 5;

        this.x = x;
        this.y = y;
        this.visible = true;
        this.hoveredIndex = -1;
    }

    /**
     * 隐藏菜单
     */
    public void hide() {
        this.visible = false;
        this.hoveredIndex = -1;
        if (onClose != null) {
            onClose.accept(this);
        }
    }

    public boolean isVisible() {
        return visible;
    }

    public void setOnClose(Consumer<BackpackContextMenu> onClose) {
        this.onClose = onClose;
    }

    @Override
    public void render(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!visible || items.isEmpty()) return;

        var font = Minecraft.getInstance().font;
        int itemHeight = menuItemHeight();
        int padding = menuPadding();

        updateHoveredIndex(mouseX, mouseY);
        BackpackUi.dialogPanel(graphics, x, y, width, height);
        int itemY = y + padding;
        for (int i = 0; i < items.size(); i++) {
            MenuItem item = items.get(i);
            boolean danger = item.textColor == CodTheme.TEXT_DANGER;
            int ink = danger ? 0xFFFF988E : item.textColor;
            int textX = x + 10;
            int iconX = x + width - 20;
            var label = GuiTextHelper.ellipsizeFormatted(font, item.label, iconX - textX - 6);
            if (i == hoveredIndex) {
                var bounds = itemBounds(i);
                float remaining = 1f - Mth.clamp((Util.getMillis() - hoverStartedAt) / 110f, 0f, 1f);
                float light = 1f - remaining * remaining * remaining;
                int face = danger ? 0xFF503236 : 0xFF294B46;
                ink = LoadoutFeedback.mix(light, ink, danger ? 0xFFFFB5AA : item.hoverTextColor);
                BackpackUi.cutPlate(graphics, bounds.left(), bounds.top(), bounds.width(), bounds.height(),
                        0, 5, face);
                int reach = Math.round(font.width(label) * (.25f + .75f * light));
                graphics.fill(textX, bounds.bottom() - 2, textX + reach, bounds.bottom() - 1, ink);
            }
            if (i < items.size() - 1) {
                graphics.fill(x + 8, itemY + itemHeight - 1, x + width - 8, itemY + itemHeight, 0x553F6260);
            }
            graphics.drawString(font, label, textX, itemY + (itemHeight - font.lineHeight) / 2, ink, false);
            drawIcon(graphics, item, iconX, itemY + (itemHeight - 9) / 2,
                    danger || i == hoveredIndex ? ink : BackpackUi.MUTED);
            itemY += itemHeight;
        }
    }

    private static void drawIcon(GuiGraphics g, MenuItem item, int x, int y, int ink) {
        if (!(item.label.getContents() instanceof TranslatableContents key)) return;
        switch (key.getKey()) {
            case "screen.codpattern.backpack.context.rename" -> {
                BackpackUi.cutPlate(g, x + 1, y, 7, 7, 5, 5, ink);
                g.fill(x, y + 8, x + 9, y + 9, ink);
            }
            case "screen.codpattern.backpack.context.clone" -> {
                g.renderOutline(x + 2, y + 2, 7, 7, ink);
                g.fill(x, y, x + 7, y + 1, ink);
                g.fill(x, y + 1, x + 1, y + 7, ink);
            }
            case "screen.codpattern.backpack.context.delete" -> {
                g.fill(x + 3, y, x + 6, y + 1, ink);
                g.fill(x, y + 1, x + 9, y + 2, ink);
                g.renderOutline(x + 1, y + 3, 7, 6, ink);
                g.fill(x + 4, y + 4, x + 5, y + 8, ink);
            }
        }
    }

    private void updateHoveredIndex(int mouseX, int mouseY) {
        int index = itemAt(mouseX, mouseY);
        if (index == hoveredIndex) return;
        if (index >= 0 && hoveredIndex >= 0) playHoverSound();
        hoverStartedAt = Util.getMillis();
        hoveredIndex = index;
    }

    private ScreenRectangle itemBounds(int index) {
        int padding = menuPadding();
        return LoadoutScale.buttonBounds(x + padding, y + padding + index * menuItemHeight(),
                width - 2 * padding, menuItemHeight());
    }

    private int itemAt(double mouseX, double mouseY) {
        int index = (int) Math.floor((mouseY - y - menuPadding()) / menuItemHeight());
        if (index < 0 || index >= items.size()) return -1;
        var bounds = itemBounds(index);
        return mouseX >= bounds.left() && mouseX < bounds.right()
                && mouseY >= bounds.top() && mouseY < bounds.bottom() ? index : -1;
    }

    private void playHoverSound() {
        Minecraft.getInstance().execute(() -> {
            if (Minecraft.getInstance().player != null) {
                Minecraft.getInstance().player.playNotifySound(
                        SoundEvents.BAMBOO_WOOD_BUTTON_CLICK_ON,
                        SoundSource.PLAYERS, 0.3f, 1.5f);
            }
        });
    }

    private void playClickSound() {
        Minecraft.getInstance().execute(() -> {
            if (Minecraft.getInstance().player != null) {
                Minecraft.getInstance().player.playNotifySound(
                        SoundEvents.AMETHYST_BLOCK_PLACE,
                        SoundSource.PLAYERS, 0.5f, 1.2f);
            }
        });
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!visible) return false;

        // 检查是否点击在菜单内
        boolean isInsideMenu = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;

        if (!isInsideMenu) {
            // 点击在菜单外部，关闭菜单
            hide();
            return true; // 消费事件，防止穿透
        }

        // 左键点击菜单项
        int index = itemAt(mouseX, mouseY);
        if (button == 0 && index >= 0) {
            playClickSound();
            MenuItem item = items.get(index);
            hide();
            if (item.action != null) {
                item.action.run();
            }
            return true;
        }

        // 右键点击菜单内也消费事件
        return true;
    }

    @Override
    public boolean isMouseOver(double mouseX, double mouseY) {
        return visible && mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
    }

    private static int menuItemHeight() {
        return CodTheme.MENU_ITEM_HEIGHT;
    }

    private static int menuWidth() {
        return CodTheme.MENU_WIDTH;
    }

    private static int menuPadding() {
        return 2;
    }

    @Override
    public void setFocused(boolean focused) {
        // 不需要实现
    }

    @Override
    public boolean isFocused() {
        return visible;
    }

    @Override
    public @NotNull NarrationPriority narrationPriority() {
        return NarrationPriority.NONE;
    }

    @Override
    public void updateNarration(@NotNull NarrationElementOutput output) {
        // 无障碍功能暂不实现
    }

    // Getters
    public int getX() { return x; }
    public int getY() { return y; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
}
