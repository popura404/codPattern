package com.cdp.codpattern.compat.tacz.client;

import com.cdp.codpattern.client.gui.BackNavigation;
import com.cdp.codpattern.client.gui.modern.CanvasButton;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackUi;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutFeedback;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutScale;
import com.cdp.codpattern.client.gui.screen.backpack.WeaponCatalog;
import com.cdp.codpattern.client.gui.screen.backpack.WeaponPreview;
import com.cdp.codpattern.config.backpack.BackpackSlot;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.animation.screen.RefitTransform;
import com.tacz.guns.client.gui.GunRefitScreen;
import com.tacz.guns.client.gui.components.FlatColorButton;
import com.tacz.guns.client.gui.components.refit.GunAttachmentSlot;
import com.tacz.guns.client.gui.components.refit.HSVSliderGroup;
import com.tacz.guns.client.gui.components.refit.InventoryAttachmentSlot;
import com.tacz.guns.client.gui.components.refit.RefitTurnPageButton;
import com.tacz.guns.client.gui.components.refit.RefitUnloadButton;
import net.minecraft.Util;
import net.minecraft.client.InputType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

@OnlyIn(Dist.CLIENT)
public class CodGunRefitScreen extends GunRefitScreen {
    private static final Component TITLE = Component.translatable("screen.codpattern.loadout.refit");
    private static final Component EXPAND = Component.translatable("screen.codpattern.refit.expand_stats");
    private static final Component COLLAPSE = Component.translatable("screen.codpattern.refit.collapse_stats");
    private static final Component BACK_TO_SLOTS = Component.translatable("screen.codpattern.refit.back_to_slots");
    private static final int GAP = 2;

    private final Screen parentScreen;
    private final BackpackSlot weaponSlot;
    private final RefitPreviewCamera camera = new RefitPreviewCamera();
    private WeaponPreview.NativeView weaponPreview;
    private final RefitCandidateList candidateList =
            new RefitCandidateList(this::addWidget, this::removeWidget, this::setFocused, this::backToSlots);
    private final Map<AbstractWidget, Component> actions = new IdentityHashMap<>();
    private List<HSVSliderGroup.LaserColorSlider> sliders = List.of();
    private int margin, headerY, listWidth, listY, headingY, rowHeight;
    private int statsX, statsY, statsWidth, statsHeight, statsScroll;
    private Button statsToggle, fireModeButton;
    private float titleScale, fireModeTextScale;
    private boolean detailed;
    private long expandedAt;
    private int refreshTicks;
    private List<RefitStatsPanel.Row> statsRows = List.of();
    @Nullable private CandidatePreview preview;
    private boolean keyboardNavigation;

    /** The model and the comparison panel share one projection, never the live inventory stacks. */
    private record CandidatePreview(ItemStack candidate, ItemStack original, ItemStack model) {
        @Nullable
        static CandidatePreview create(ItemStack gun, AttachmentType type, @Nullable ItemStack candidate) {
            // A null candidate is outside the list. EMPTY is the explicit "no attachment" row.
            if (candidate == null || type == AttachmentType.NONE) return null;
            var item = IGun.getIGunOrNull(gun);
            if (item == null) return null;
            ItemStack original = gun.copy();
            if (ItemStack.isSameItemSameTags(item.getAttachment(original, type), candidate)) {
                return new CandidatePreview(candidate, original, original);
            }
            ItemStack model = original.copy();
            if (candidate.isEmpty()) item.unloadAttachment(model, type);
            else item.installAttachment(model, candidate.copy());
            return new CandidatePreview(candidate, original, model);
        }
    }

    public CodGunRefitScreen() {
        this(null);
    }

    public CodGunRefitScreen(Screen parentScreen) {
        this(parentScreen, BackpackSlot.PRIMARY);
    }

    public CodGunRefitScreen(Screen parentScreen, BackpackSlot slot) {
        this.parentScreen = parentScreen;
        weaponSlot = slot == BackpackSlot.SECONDARY ? slot : BackpackSlot.PRIMARY;
    }

    @Override
    public Component getTitle() {
        return TITLE;
    }

    @Override
    public void init() {
        weaponPreview = WeaponPreview.nativeView(weaponSlot, weaponPreview);
        AttachmentType type = RefitTransform.getCurrentTransformType();
        preview = null;
        candidateList.begin(type);
        // TaCZ supplies the installation callback and the exact session inventory it reads.
        super.init();
        actions.clear();
        var categories = widgets(GunAttachmentSlot.class);
        widgets(InventoryAttachmentSlot.class).forEach(this::removeWidget);
        widgets(RefitTurnPageButton.class).forEach(this::removeWidget);
        sliders = widgets(HSVSliderGroup.LaserColorSlider.class);
        var cardColumn = WeaponCatalog.NativeCardColumn.current();
        margin = cardColumn.left();
        headerY = BackpackUi.topMargin(height);
        boolean compact = height < 320;
        titleScale = compact ? 1.65f : 2.5f;
        listWidth = cardColumn.nativeButtonBounds(0, 1).right() - margin;
        headingY = headerY + BackpackUi.lineHeight(titleScale) + (compact ? 10 : 16);
        listY = headingY + (compact ? 16 : 19);
        var backBounds = BackNavigation.loadoutBounds(width, height);
        // Anchor the list to the new edges while retaining the original density and thumbnail sizes.
        int densityHeaderY = Mth.clamp(height / 27, 8, 20);
        int available = BackNavigation.bounds(width, height).top() - densityHeaderY - (listY - headerY);
        int baseHeight = Mth.clamp((available - 20) / Math.max(8, categories.size()) - GAP, 10, 25);
        int maxSlotHeight = (available + GAP) / Math.max(1, categories.size()) - GAP;
        rowHeight = Math.max(1, Math.min(maxSlotHeight, Math.round(baseHeight * (compact ? 1.14f : 1.24f))));
        boolean selectingSlot = type == AttachmentType.NONE;
        for (int i = 0; i < categories.size(); i++) {
            var tab = categories.get(i);
            tab.visible = selectingSlot;
            tab.setMessage(RefitSlotPainter.categoryName(tab.getType()));
            var bounds = cardColumn.nativeButtonBounds(listY + i * (rowHeight + GAP), rowHeight);
            position(tab, bounds.left(), bounds.top(), bounds.width(), bounds.height());
        }
        if (!selectingSlot) {
            var header = cardColumn.nativeButtonBounds(headingY - 2, listY - headingY);
            addRenderableWidget(BackpackUi.button(header.left(), header.top(), header.width(), header.height(),
                    BACK_TO_SLOTS, this::backToSlots, (g, b) -> paintSlotHeader(g, b, type)));
        }

        var nativeUnloads = widgets(RefitUnloadButton.class);
        var unload = nativeUnloads.stream().filter(button -> button.active && button.visible).findFirst().orElse(null);
        nativeUnloads.forEach(this::removeWidget);
        candidateList.layout(cardColumn, listY, backBounds.top() - GAP, rowHeight, currentGun(), unload);
        for (var button : widgets(FlatColorButton.class)) {
            if (button.getMessage().equals(Component.translatable("gui.tacz.gun_refit.property_diagrams.show"))
                    || button.getMessage().equals(Component.translatable("gui.tacz.gun_refit.property_diagrams.hide"))
                    || "S".equals(button.getMessage().getString())) button.visible = false;
        }

        statsToggle = addRenderableWidget(BackpackUi.button(0, 0, 1, 1, EXPAND, () -> {
            detailed = !detailed;
            if (detailed) expandedAt = Util.getMillis();
            statsScroll = 0;
            layoutStats();
            refreshStats();
        }, this::paintStatsToggle));
        Component mode = Component.translatable("gui.tacz.gun_refit.property_diagrams.fire_mode.switch");
        fireModeButton = addRenderableWidget(CanvasButton.create(mode, b -> {
            if (minecraft.player != null && !minecraft.player.isSpectator()) {
                IClientPlayerGunOperator.fromLocalPlayer(minecraft.player).fireSelect();
                refreshStats();
            }
        }, 0, 0, 1, 1));
        actions.put(fireModeButton, mode);
        layoutStats();
        refreshStats();
        for (int i = 0; i < sliders.size(); i++) {
            int w = Math.min(120, width / 4);
            position(sliders.get(i), width - margin - w, headerY + i * 18, w, 16);
        }
        addRenderableWidget(BackNavigation.loadoutButton(backBounds, this::onClose));
    }

    private void backToSlots() {
        // TaCZ rejects camera changes mid-animation. A quick selection or Escape still returns immediately.
        if (!RefitTransform.changeRefitScreenView(AttachmentType.NONE)) RefitTransform.init();
        setFocused(null);
        init();
    }

    public void captureCandidateInstaller(Inventory inventory, Button.OnPress install) {
        candidateList.captureInstaller(inventory, install);
    }

    private float equipmentScale() {
        return Math.min(width / 960f, height / 540f);
    }

    private void layoutStats() {
        var caption = weaponPreview.captionBounds();
        var model = weaponPreview.modelBounds();
        float scale = equipmentScale();
        int gap = Math.max(2, Math.round(8 * scale));
        int buttonHeight = Math.max(9, Math.round(16 * scale));
        int buttonWidth = Math.max(36, Math.round((Math.max(BackpackUi.textWidth(EXPAND, .9f),
                BackpackUi.textWidth(COLLAPSE, .9f)) + 24) * scale));
        int right = width - margin;
        statsX = Math.max(caption.right() + 3 * gap, right - Math.round(340 * scale));
        int bottom = caption.bottom();
        int toggleY = bottom - buttonHeight;
        int toggleWidth = Math.min(buttonWidth, width - margin - statsX);
        int fireX = statsX + toggleWidth + gap;
        positionButton(statsToggle, statsX, toggleY, toggleWidth, buttonHeight);
        statsToggle.setMessage(detailed ? COLLAPSE : EXPAND);
        int bodyBottom = toggleY - GAP;
        int modelClearY = model.bottom() + gap;
        statsWidth = Math.max(1, right - statsX);
        statsHeight = detailed ? Math.max(1, Math.min(Math.round(height * .39f), bodyBottom - headerY - gap))
                : Math.max(1, Math.min(Math.round(62 * scale), bodyBottom - modelClearY));
        statsY = bodyBottom - statsHeight;
        fireModeButton.visible = detailed;
        int fireWidth = Math.max(1, Math.min(right - fireX, Math.round(120 * scale)));
        fireModeTextScale = Math.min(.85f, Math.min((fireWidth - 2f) / Math.max(1, BackpackUi.textWidth(fireModeButton.getMessage(), 1f)),
                (buttonHeight - 2f) / BackpackUi.lineHeight(1f)));
        positionButton(fireModeButton, fireX, toggleY, fireWidth, buttonHeight);
    }

    private void paintStatsToggle(GuiGraphics g, Button button) {
        int x = button.getX(), y = button.getY(), w = button.getWidth(), h = button.getHeight();
        float light = BackpackUi.actionFace(g, button, highlighted(button));
        float scale = equipmentScale();
        float textScale = .9f * scale;
        int step = Math.max(1, Math.round(scale));
        int iconWidth = 5 * step;
        int spare = w - iconWidth - BackpackUi.textWidth(button.getMessage(), textScale);
        int gap = Mth.clamp(spare / 3, 1, 4 * step);
        int iconX = x + Math.max(1, (spare - gap) / 2);
        int ink = LoadoutFeedback.mix(light, BackpackUi.INFO, BackpackUi.INK);
        for (int i = -2; i <= 2; i++) {
            int dy = (detailed ? 1 - Math.abs(i) : Math.abs(i) - 1) * step;
            int dx = (i + 2) * step;
            UiCanvas.of(g).fill(iconX + dx, y + h / 2 + dy, iconX + dx + step, y + h / 2 + dy + step, ink);
        }
        int textX = iconX + iconWidth + gap;
        BackpackUi.text(g, button.getMessage(), textX, y + (h - BackpackUi.lineHeight(textScale) + 1) / 2,
                x + w - textX - 1, textScale, BackpackUi.INK);
    }

    private void paintSlotHeader(GuiGraphics g, Button b, AttachmentType type) {
        int x = b.getX(), y = b.getY(), w = b.getWidth(), h = b.getHeight();
        int ink = highlighted(b) ? BackpackUi.INFO : BackpackUi.MUTED;
        int mid = y + h / 2;
        for (int i = 0; i < 4; i++) {
            UiCanvas.of(g).fill(x + i, mid - i, x + i + 1, mid - i + 1, ink);
            UiCanvas.of(g).fill(x + i, mid + i, x + i + 1, mid + i + 1, ink);
        }
        Component name = RefitSlotPainter.categoryName(type);
        int nameWidth = Math.min(w / 2, BackpackUi.textWidth(name, .90f));
        BackpackUi.text(g, BACK_TO_SLOTS, x + 9, mid - 5, w - nameWidth - 13, .9f, ink);
        BackpackUi.text(g, name, x + w - nameWidth, mid - 5, nameWidth, .9f, BackpackUi.INK);
        if (highlighted(b)) BackpackUi.horizontalGradient(g, x, y + h - 1, w, 1, ink, ink & 0xFFFFFF);
    }

    private boolean highlighted(AbstractWidget widget) {
        return LoadoutFeedback.hot(widget);
    }

    @Override
    public void tick() {
        super.tick();
        if (++refreshTicks % 5 == 0 && (preview == null || !ItemStack.matches(preview.original(), currentGun()))) {
            refreshPreview(preview == null ? null : preview.candidate());
        }
    }

    private ItemStack currentGun() {
        return minecraft.player == null ? ItemStack.EMPTY : minecraft.player.getMainHandItem();
    }

    private void refreshPreview(@Nullable ItemStack candidate) {
        preview = CandidatePreview.create(currentGun(), RefitTransform.getCurrentTransformType(), candidate);
        refreshStats();
    }

    private void refreshStats() {
        if (preview != null) {
            statsRows = RefitStatsPanel.rows(preview.original(), detailed, preview.model());
        } else {
            statsRows = RefitStatsPanel.rows(currentGun(), detailed, null);
            statsScroll = Math.min(statsScroll, RefitStatsPanel.maxScroll(statsRows, statsWidth, statsHeight));
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double delta) {
        keyboardNavigation = false;
        x = LoadoutScale.fromWindow(x, width);
        y = LoadoutScale.fromWindow(y, height);
        if (candidateList.wheel(x, y, delta)) return true;
        if (detailed && x >= statsX && x < statsX + statsWidth && y >= statsY && y < statsY + statsHeight) {
            int max = RefitStatsPanel.maxScroll(statsRows, statsWidth, statsHeight);
            statsScroll = Mth.clamp(statsScroll - (int) Math.round(delta * 22), 0, max);
            return max > 0;
        }
        return super.mouseScrolled(x, y, delta);
    }

    @Override
    public void mouseMoved(double x, double y) {
        minecraft.setLastInputType(InputType.MOUSE);
        keyboardNavigation = false;
        super.mouseMoved(LoadoutScale.fromWindow(x, width), LoadoutScale.fromWindow(y, height));
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        keyboardNavigation = false;
        boolean handled = super.mouseClicked(LoadoutScale.fromWindow(x, width), LoadoutScale.fromWindow(y, height), button);
        // Vanilla assigns focus after the press callback, even when it rebuilt the list.
        if (getFocused() != null && !children().contains(getFocused())) {
            setFocused(null);
            setDragging(false);
        }
        return handled;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        return super.mouseReleased(LoadoutScale.fromWindow(x, width), LoadoutScale.fromWindow(y, height), button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        return super.mouseDragged(LoadoutScale.fromWindow(x, width), LoadoutScale.fromWindow(y, height), button,
                dx / LoadoutScale.FACTOR, dy / LoadoutScale.FACTOR);
    }

    private <T> List<T> widgets(Class<T> type) {
        return children().stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static void position(AbstractWidget widget, int x, int y, int w, int h) {
        widget.setX(x);
        widget.setY(y);
        widget.setWidth(w);
        widget.setHeight(h);
    }

    private static void positionButton(AbstractWidget widget, int x, int y, int width, int height) {
        var bounds = LoadoutScale.buttonBounds(x, y, width, height);
        position(widget, bounds.left(), bounds.top(), bounds.width(), bounds.height());
    }

    @Override
    public void render(@NotNull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        BackpackUi.background(g, width, height);
        g.pose().pushPose();
        try {
            LoadoutScale.apply(g, width, height);
            renderContent(g, Mth.floor(LoadoutScale.fromWindow(mouseX, width)),
                    Mth.floor(LoadoutScale.fromWindow(mouseY, height)), partialTick);
        } finally {
            g.pose().popPose();
        }
    }

    private ItemStack modelForFrame(int mouseX, int mouseY) {
        ItemStack hovered = candidateList.hoveredCandidate(mouseX, mouseY);
        if (keyboardNavigation && children().contains(getFocused())) {
            hovered = null;
            if (getFocused() instanceof RefitCandidateList.Row row) hovered = row.stack;
            else if (getFocused() instanceof RefitCandidateList.NoAttachmentRow) hovered = ItemStack.EMPTY;
        }
        // Rows keep stable stack references until the screen rebuilds, even while scrolling.
        if (hovered != (preview == null ? null : preview.candidate())) refreshPreview(hovered);
        return preview == null ? currentGun() : preview.model();
    }

    private void renderContent(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        ItemStack model = modelForFrame(mouseX, mouseY);
        weaponPreview.render(g, model, camera.sample(model));
        BackpackUi.title(g, margin, headerY, listWidth, TITLE, titleScale);
        if (RefitTransform.getCurrentTransformType() == AttachmentType.NONE) {
            BackpackUi.heading(g, Component.translatable("screen.codpattern.refit.slots"), margin, headingY, listWidth);
        }
        drawStats(g);
        for (int i = 0; i < sliders.size(); i++) {
            var slider = sliders.get(i);
            var label = Component.translatable(i == 0 ? "screen.codpattern.refit.hue" : "screen.codpattern.refit.saturation");
            int w = Math.min(slider.getX() - margin, BackpackUi.textWidth(label, .85f) + 5);
            UiCanvas.of(g).fill(slider.getX() - w - 3, slider.getY(), slider.getX(), slider.getY() + slider.getHeight(), 0xEB232C39);
            BackpackUi.text(g, label, slider.getX() - w, slider.getY() + 4, w, .85f, BackpackUi.INK);
        }

        candidateList.render(g, mouseX, mouseY, partialTick);
        for (Renderable child : renderables) {
            if (child instanceof AbstractWidget w && !w.visible) continue;
            if (child instanceof HSVSliderGroup.LaserColorSlider slider) {
                paintLaserSlider(g, slider, mouseX, mouseY);
            } else if (child instanceof GunAttachmentSlot slot) {
                RefitSlotPainter.category(g, slot, model, rowHeight, slot.isMouseOver(mouseX, mouseY));
            } else if (child instanceof FlatColorButton button) {
                boolean hot = LoadoutFeedback.hot(button, button.isMouseOver(mouseX, mouseY));
                BackpackUi.actionFace(g, button, hot);
                UiCanvas.of(g).drawCenteredString(font, button.getMessage(), button.getX() + button.getWidth() / 2,
                        button.getY() + (button.getHeight() - font.lineHeight) / 2, hot ? BackpackUi.MINT : BackpackUi.INK);
            } else if (child instanceof AbstractWidget w && actions.containsKey(w)) {
                paintAction(g, w, mouseX, mouseY);
            } else {
                child.render(g, mouseX, mouseY, partialTick);
            }
        }
    }

    // Keep TaCZ's actual sliders for dragging, keyboard input and the equipment update callback.
    private void paintLaserSlider(GuiGraphics g, HSVSliderGroup.LaserColorSlider slider, int mouseX, int mouseY) {
        int x = slider.getX(), y = slider.getY(), w = slider.getWidth(), h = slider.getHeight();
        boolean hot = LoadoutFeedback.hot(slider, slider.isMouseOver(mouseX, mouseY));
        var ui = UiCanvas.of(g);
        ui.fill(x, y, x + w, y + h, 0xEB232C39);
        int left = x + 4, right = x + w - 4;
        int track = y + h - 4;
        if (slider == sliders.get(0)) {
            for (int i = 0; i < 6; i++) {
                int start = left + i * (right - left) / 6;
                int end = left + (i + 1) * (right - left) / 6;
                BackpackUi.horizontalGradient(g, start, track, end - start, 2,
                        java.awt.Color.HSBtoRGB(i / 6f, 1f, 1f), java.awt.Color.HSBtoRGB((i + 1) / 6f, 1f, 1f));
            }
        } else {
            BackpackUi.horizontalGradient(g, left, track, right - left, 2, 0xFFFFFFFF,
                    java.awt.Color.HSBtoRGB((float) sliders.get(0).getValue(), 1f, 1f));
        }
        int thumb = left + Math.round((right - left) * (float) slider.getValue());
        int color = hot ? BackpackUi.MINT : BackpackUi.INK;
        ui.fill(thumb - 2, track - 2, thumb + 2, track + 4, 0xFF101A24);
        ui.fill(thumb - 1, track - 1, thumb + 1, track + 3, color);
        ui.drawCenteredString(font, slider.getMessage(), x + w / 2, y + 1, color);
        if (hot) LoadoutFeedback.focusRing(g, x, y, w, h);
    }

    private void drawStats(GuiGraphics g) {
        if (!detailed) {
            RefitStatsPanel.renderSummary(g, statsRows, statsX, statsY, statsWidth, statsHeight, equipmentScale());
            return;
        }
        // Open from the toggle without changing its hit area or the list's scroll range.
        float remaining = Mth.clamp(1f - (Util.getMillis() - expandedAt) / 180f, 0f, 1f);
        int offset = Math.round(statsHeight * .7f * remaining * remaining * remaining);
        if (offset > 0) LoadoutScale.scissor(g, statsX, statsY, statsX + statsWidth, statsY + statsHeight);
        try {
            RefitStatsPanel.render(g, statsRows, statsX, statsY + offset, statsWidth, statsHeight,
                    preview == null ? statsScroll : 0);
        } finally {
            if (offset > 0) UiCanvas.of(g).disableScissor();
        }
    }

    private void paintAction(GuiGraphics g, AbstractWidget w, int mouseX, int mouseY) {
        int x = w.getX(), y = w.getY(), width = w.getWidth(), height = w.getHeight();
        boolean hot = LoadoutFeedback.hot(w, w.isMouseOver(mouseX, mouseY));
        BackpackUi.actionFace(g, w, hot);
        if (width <= 2 || fireModeTextScale <= 0) return;
        Component label = actions.get(w);
        float scale = fireModeTextScale;
        int textWidth = Math.min(width - 2, BackpackUi.textWidth(label, scale));
        BackpackUi.text(g, label, x + (width - textWidth) / 2, y + (height - BackpackUi.lineHeight(scale) + 1) / 2,
                textWidth, scale, BackpackUi.INK);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        keyboardNavigation = true;
        if (getFocused() instanceof AbstractWidget focus && candidateList.key(keyCode, focus)) return true;
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            minecraft.setLastInputType(InputType.KEYBOARD_TAB);
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        if (RefitTransform.getCurrentTransformType() != AttachmentType.NONE) {
            backToSlots();
            return;
        }
        // Leaving the slots screen queues the backpack save via ScreenEvent.Closing.
        minecraft.setScreen(parentScreen);
    }
}
