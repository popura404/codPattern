package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.backpack.service.BackpackNamespaceFilter;
import com.cdp.codpattern.client.gui.BackNavigation;
import com.cdp.codpattern.client.gui.refit.AttachmentConfigButton;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackCanvasScreen;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackContextMenuCoordinator;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackEquipmentRenderer;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackUi;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutFeedback;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutPlate;
import com.cdp.codpattern.client.gui.screen.backpack.LoadoutScale;
import com.cdp.codpattern.compat.tacz.TaczGatewayProvider;
import com.cdp.codpattern.config.backpack.BackpackClientCache;
import com.cdp.codpattern.config.backpack.BackpackConfig;
import com.cdp.codpattern.config.backpack.BackpackItemStackFactory;
import com.cdp.codpattern.config.backpack.BackpackNameHelper;
import com.cdp.codpattern.config.backpack.BackpackSlot;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterClientCache;
import com.cdp.codpattern.network.AddBackpackPacket;
import com.cdp.codpattern.network.DeleteBackpackPacket;
import com.cdp.codpattern.network.RequestBackpackConfigPacket;
import com.cdp.codpattern.network.RequestWeaponFilterPacket;
import com.cdp.codpattern.network.SelectBackpackPacket;
import net.minecraft.Util;
import net.minecraft.client.InputType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static com.cdp.codpattern.client.gui.screen.backpack.BackpackUi.*;

public class BackpackMenuScreen extends BackpackCanvasScreen {
    private static final Component CREATE_MARK = Component.literal("+");
    private static final Component REFIT_KEY = Component.literal("R");
    private static final int REFIT_PADDING = 6;
    private static final int REFIT_ICON_WIDTH = 12;
    private static final int REFIT_GAP = 6;
    private static final int REFIT_HEIGHT = 27;
    private static final int TRANSITION_MS = 200;
    private static final float READ_ONLY_OPACITY = 0.64f;
    private static final int READ_ONLY_INK = 0xFFC2CCC7;
    private static final int READ_ONLY_CURRENT_INK = 0xFFBAE3CD;
    private record Columns(int width, int top, int rowHeight) {}
    private record PreviewStage(BackpackSlot slot, int x, int y, int width, int height, int caption) {}
    private record Transition(long start, Columns from, Columns to, PreviewStage preview) {}
    private Transition transition;
    private BackpackConfig.PlayerBackpackData data;
    private boolean editing;
    private int bagId;
    private BackpackSlot previewSlot = BackpackSlot.PRIMARY;
    private final Map<Integer, Button> bagButtons = new LinkedHashMap<>();
    private final EnumMap<BackpackSlot, Button> slotButtons = new EnumMap<>(BackpackSlot.class);
    private final EnumMap<BackpackSlot, ItemStack> equipment = new EnumMap<>(BackpackSlot.class);
    private final BackpackContextMenuCoordinator context = new BackpackContextMenuCoordinator();
    private boolean overGunCard;
    private int editOwner;
    private Button editButton;
    private Button createButton;
    private Button refitButton;
    private int refitSlotWidth;
    private Button backButton;
    private double lastX, lastY;
    private boolean keyboardFocus;
    private boolean requestedData;
    private int pendingNewId;
    private int scrollOffset, pageHeight, footerTop;
    private int margin, gap, titleY, headingY, rowsY, bagWidth, gearX, gearWidth, editWidth;
    private int stageX, stageY, stageWidth, stageHeight, captionY;

    public BackpackMenuScreen() {
        super(label("overview"));
    }

    private static Component label(String key) {
        return Component.translatable("screen.codpattern.loadout." + key);
    }

    @Override
    protected void init() {
        super.init();
        transition = null;
        // A child screen may return with the pointer over an entirely different row.
        lastX = pointerCanvasX();
        lastY = pointerCanvasY();
        resetHover();
        reloadFromPlayerData();
        if (!requestedData) {
            requestedData = true;
            ModNetworkChannel.sendToServer(new RequestWeaponFilterPacket());
            ModNetworkChannel.sendToServer(new RequestBackpackConfigPacket());
        }
    }

    public void reloadFromPlayerData() {
        data = BackpackClientCache.get();
        if (data == null) transition = null;
        boolean created = false;
        if (data != null) {
            var bags = data.getBackpacks_MAP();
            if (pendingNewId != 0 && bags.containsKey(pendingNewId)) {
                transition = null;
                bagId = pendingNewId;
                pendingNewId = 0;
                created = true;
                previewSlot = BackpackSlot.PRIMARY;
                resetHover();
            } else if (!bags.containsKey(bagId)) {
                transition = null;
                bagId = bags.containsKey(data.getSelectedBackpack()) ? data.getSelectedBackpack()
                        : bags.keySet().stream().min(Integer::compare).orElse(0);
                editing = false;
                previewSlot = BackpackSlot.PRIMARY;
                resetHover();
            }
        }
        buildControls();
        if (created) reveal(bagButtons.get(bagId));
        if (transition != null) {
            // A server update can clamp the destination scroll while the columns are moving.
            transition = new Transition(transition.start, transition.from, columns(),
                    editing ? previewStage() : transition.preview);
        }
    }

    private void resetHover() {
        keyboardFocus = minecraft.getLastInputType().isKeyboard();
        overGunCard = false;
        editOwner = 0;
        context.hide();
    }

    private void buildControls() {
        int previousScroll = scrollOffset;
        scrollOffset = 0;
        setFocused(null);
        clearWidgets();
        bagButtons.clear();
        slotButtons.clear();
        equipment.clear();
        editButton = null;
        createButton = null;
        refitButton = null;
        backButton = null;

        margin = BackpackUi.sideMargin(canvasWidth);
        gap = LOADOUT_COLUMN_GAP;
        titleY = BackpackUi.topMargin(canvasHeight);
        headingY = titleY + titleHeight() + 13;
        rowsY = headingY + lineHeight(1f) + 10;
        int columns = canvasWidth - 2 * (LOADOUT_MARGIN + gap);
        bagWidth = editing ? Math.round(columns * .31f / 3.81f) : Math.round(columns * .8f / 4.17f);
        gearWidth = loadoutColumnWidth(canvasWidth);
        gearX = margin + bagWidth + gap;
        editWidth = Mth.clamp(Math.round(bagWidth * .23f), px(22), px(32));
        var backBounds = BackNavigation.loadoutBounds(canvasWidth, canvasHeight);
        footerTop = backBounds.top();
        int footerSpace = editing ? canvasHeight - footerTop + px(4) : 9;
        int bottom = rowsY;
        if (data != null) {
            int bagBottom = addBags();
            int gearBottom = addSlots();
            bottom = Math.max(bagBottom, gearBottom);
        }
        pageHeight = Math.max(canvasHeight, bottom + footerSpace);
        // Keep the model's original projection as the content moves towards the outer corners.
        int designHeadingY = 19 + titleHeight() + 13;
        int designFooter = editing ? canvasHeight - BackNavigation.bounds(canvasWidth, canvasHeight).top() + px(4) : 9;
        int stageArea = Math.max(canvasHeight - designFooter - designHeadingY, bottom - headingY);
        int stageAreaWidth = columns - bagWidth - gearWidth;
        stageX = canvasWidth - margin - stageAreaWidth + stageAreaWidth / 25;
        stageWidth = stageAreaWidth * 92 / 100;
        stageY = headingY + stageArea * 8 / 100;
        stageHeight = stageArea * 60 / 100;
        captionY = pageHeight - footerSpace - px(4) - captionHeight();

        if (editing && !slotButtons.isEmpty()) {
            backButton = addWidget(BackNavigation.loadoutButton(backBounds, this::onClose));
            refitSlotWidth = refitWidth();
            refitButton = addRenderableWidget(insetButton(0, 0, refitSlotWidth, REFIT_HEIGHT,
                    label("refit"), this::openRefit, this::drawRefit));
        }
        scrollTo(previousScroll);
        if (minecraft.getLastInputType().isKeyboard()) {
            setFocused(editing ? slotButtons.get(previewSlot) : bagButtons.get(bagId));
        }
        positionActions();
    }

    private int refitWidth() {
        return 2 * REFIT_PADDING + REFIT_ICON_WIDTH + 2 * REFIT_GAP
                + textWidth(label("refit"), 1f) + refitKeyWidth();
    }

    private int refitKeyWidth() {
        return Math.max(lineHeight(1f) + 6, textWidth(REFIT_KEY, 1f) + 8);
    }

    private static void placeButton(Button button, ScreenRectangle frame) {
        button.setPosition(frame.left(), frame.top());
        button.setWidth(frame.width());
        button.setHeight(frame.height());
    }

    private int addBags() {
        int h = bagRowHeight();
        int y = rowsY;
        for (int id : data.getBackpacks_MAP().keySet().stream().sorted().toList()) {
            Component name = BackpackNameHelper.displayNameComponent(data.getBackpacks_MAP().get(id), id);
            Component number = Component.literal(String.format(Locale.ROOT, "%02d", id));
            Button button = BackpackUi.cardButton(margin, y, bagWidth, h, name, () -> selectAndClose(id),
                    (g, b) -> drawBag(g, b, id, number));
            button.active = !editing;
            bagButtons.put(id, addRenderableWidget(button));
            y += h + px(2);
        }
        if (!editing) {
            editButton = addRenderableWidget(insetButton(margin + bagWidth - editWidth, rowsY, editWidth,
                    h, label("edit"), () -> edit(editOwner), (g, b) -> {
                        boolean hot = highlighted(b);
                        choiceFace(g, b, b.getX(), b.getY(), b.getWidth(), b.getHeight(), true, hot, hot);
                        centered(g, b.getMessage(), b, editWidth, hot ? PRIMARY_INK : INK);
                    }));
        }
        if (data.getBackpackCount() < BackpackConfig.MAX_BACKPACKS) {
            var create = label("create");
            createButton = addRenderableWidget(BackpackUi.cardButton(margin, y + px(3), bagWidth, px(21), create, this::createBag,
                    (g, b) -> {
                        int top = b.getY();
                        boolean hot = b.active && highlighted(b);
                        int markInk = b.active ? (hot ? INK : JOINED_MINT) : readOnly(READ_ONLY_INK);
                        if (b.active) actionFace(g, b, hot);
                        int line = 0x3BACBBB0;
                        horizontalGradient(g, b.getX(), top, b.getWidth() / 2, 1,
                                b.active ? line : readOnly(line), line & 0xFFFFFF);
                        if (compactBags()) centered(g, CREATE_MARK, b, b.getWidth(), markInk);
                        else {
                            int textY = top + (b.getHeight() - lineHeight(1f)) / 2;
                            int nameInset = bagWidth > px(110) ? px(27) : px(19);
                            int mid = top + b.getHeight() / 2;
                            int cx = margin + px(11);
                            g.fill(cx - 3, mid, cx + 4, mid + 1, markInk);
                            g.fill(cx, mid - 3, cx + 1, mid + 4, markInk);
                            int nameX = margin + nameInset;
                            text(g, create, nameX, textY, b.getX() + b.getWidth() - px(3) - nameX, 1f,
                                    b.active ? (hot ? INK : MUTED) : readOnly(READ_ONLY_INK));
                        }
                    }));
            createButton.active = !editing;
            y += px(24);
        }
        return y;
    }

    private int addSlots() {
        if (!data.getBackpacks_MAP().containsKey(bagId)) return rowsY;
        int y = rowsY;
        for (BackpackSlot slot : BackpackSlot.values()) {
            int h = loadoutCardHeight(slot);
            var row = LoadoutScale.cardBounds(gearX, y, gearWidth, h);
            int w = loadoutCardWidth(row.width(), slot);
            int x = slot == BackpackSlot.ITEM2 ? row.right() - w : row.left();
            Button b = BackpackUi.button(x, row.top(), w, row.height(), slotLabel(slot), () -> pick(slot),
                    (g, widget) -> drawSlot(g, widget, slot));
            b.active = editing;
            slotButtons.put(slot, addRenderableWidget(b));
            if (slot != BackpackSlot.ITEM1) y += h + LOADOUT_CARD_GAP;
        }
        refreshEquipment();
        return y - LOADOUT_CARD_GAP;
    }

    private void refreshEquipment() {
        var bag = data.getBackpacks_MAP().get(bagId);
        slotButtons.forEach((slot, button) -> {
            ItemStack item = stack(bag, slot);
            equipment.put(slot, item);
            button.setMessage(slotLabel(slot).copy().append(" ").append(BackpackEquipmentRenderer.displayName(item)));
        });
    }

    private void previewBag(int id) {
        if (bagId != id) {
            bagId = id;
            refreshEquipment();
        }
        editOwner = id;
        positionActions();
    }

    private void selectAndClose(int id) {
        ModNetworkChannel.sendToServer(new SelectBackpackPacket(id));
        ModNetworkChannel.sendToServer(new RequestBackpackConfigPacket());
        onClose();
    }

    private ItemStack stack(BackpackConfig.Backpack bag, BackpackSlot slot) {
        ItemStack stack = BackpackItemStackFactory.create(bag.getItem(slot));
        return BackpackNamespaceFilter.isBlocked(WeaponFilterClientCache.get(), stack, null) ? ItemStack.EMPTY : stack;
    }

    private void edit(int id) {
        switchView(true, id);
    }

    private Columns columns() {
        return new Columns(bagWidth, rowsY, bagRowHeight());
    }

    private int bagRowHeight() {
        return editing ? 24 : 36;
    }

    private PreviewStage previewStage() {
        return new PreviewStage(previewSlot, stageX, stageY, stageWidth, stageHeight, captionY);
    }

    private void switchView(boolean openEditor, int id) {
        Columns from = columns();
        PreviewStage previous = previewStage();
        boolean changeView = editing != openEditor;
        scrollOffset = 0;
        bagId = id;
        editing = openEditor;
        // A late create acknowledgement must not switch away from the bag being edited.
        if (openEditor) pendingNewId = 0;
        previewSlot = BackpackSlot.PRIMARY;
        resetHover();
        buildControls();
        if (!editing) reveal(bagButtons.get(bagId));
        if (changeView) {
            transition = new Transition(Util.getMillis(), from, columns(), editing ? previewStage() : previous);
            positionActions();
        }
    }

    @Override
    protected boolean isTransitioning() {
        return transition != null;
    }

    private boolean compactBags() {
        return transition == null ? editing : 2 * bagWidth < transition.from.width + transition.to.width;
    }

    private void positionColumns(int width, int top, int rowHeight) {
        int dx = width - bagWidth, dy = top - rowsY;
        bagWidth = width;
        gearX += dx;
        titleY += dy;
        headingY += dy;
        rowsY = top;
        int y = top;
        for (Button button : bagButtons.values()) {
            placeButton(button, LoadoutScale.cardBounds(margin, y, width, rowHeight));
            y += rowHeight + px(2);
        }
        if (createButton != null) {
            placeButton(createButton, LoadoutScale.cardBounds(margin, y + px(3), width, px(21)));
        }
        for (Button button : slotButtons.values()) {
            button.setPosition(button.getX() + dx, button.getY() + dy);
        }
    }

    private void animateColumns(GuiGraphics g) {
        var slide = transition;
        float t = Mth.clamp((Util.getMillis() - slide.start) / (float) TRANSITION_MS, 0f, 1f);
        float eased = t * t * (3f - 2f * t);
        positionColumns(Math.round(Mth.lerp(eased, (float) slide.from.width, slide.to.width)),
                Math.round(Mth.lerp(eased, (float) slide.from.top, slide.to.top)),
                Math.round(Mth.lerp(eased, (float) slide.from.rowHeight, slide.to.rowHeight)));
        if (t >= 1f) {
            transition = null;
            setDragging(false);
            if (!keyboardFocus) {
                lastX = pointerCanvasX();
                lastY = pointerCanvasY();
                updatePointer(lastX, lastY);
            } else if (!editing) {
                previewBag(bagId);
            } else {
                positionActions();
            }
            return;
        }
        if (editing) return;
        // The outgoing editor still closes with the cards. Its return animation consumes no input.
        int left = gearX + gearWidth + gap;
        int right = Math.round(Mth.lerp(1f - eased, (float) left, canvasWidth));
        if (right > left && equipment.containsKey(slide.preview.slot)) {
            renderCanvasClipped(g, left, 0, right, contentBottom(), () -> drawPreview(g, slide.preview));
        }
    }

    private void drawPreview(GuiGraphics g, PreviewStage stage) {
        var stack = equipment.get(stage.slot);
        BackpackEquipmentRenderer.renderModel(g, stack, stage.x, stage.y, stage.width, stage.height);
        loadoutCaption(g, stage.slot, stack, stage.x, stage.caption, canvasWidth - margin - stage.x);
    }

    /** The server can finish opening a refit after the pointer has crossed into another slot. */
    public void restoreRefitTarget(int id, BackpackSlot slot) {
        editing = true;
        bagId = id;
        previewSlot = slot;
    }

    private void createBag() {
        pendingNewId = data.getNextAvailableId();
        ModNetworkChannel.sendToServer(new AddBackpackPacket());
    }

    private void pick(BackpackSlot slot) {
        previewSlot = slot;
        minecraft.setScreen(new WeaponScreen(this, data.getBackpacks_MAP().get(bagId), bagId, slot));
    }

    private void openRefit() {
        ItemStack stack = equipment.get(previewSlot);
        TaczGatewayProvider.gateway().resolveGunId(stack).ifPresent(id ->
                AttachmentConfigButton.open(bagId, previewSlot.key(), id, this));
    }

    private void centered(GuiGraphics g, Component name, Button b, int slotWidth, int color) {
        int left = b.getX() - (slotWidth - b.getWidth()) / 2;
        int x = left + Math.max(0, (slotWidth - textWidth(name, 1f)) / 2);
        int y = b.getY() + (b.getHeight() - lineHeight(1f)) / 2;
        text(g, name, x, y, left + slotWidth - x, 1f, color);
    }

    private boolean highlighted(Button b) {
        return keyboardFocus ? b.isFocused() : b.isHovered();
    }

    private static int readOnly(int color) {
        return (Math.round((color >>> 24) * READ_ONLY_OPACITY) << 24) | (color & 0xFFFFFF);
    }

    private void drawBag(GuiGraphics g, Button b, int id, Component number) {
        int x = b.getX(), y = b.getY(), h = b.getHeight();
        boolean deployed = id == data.getSelectedBackpack();
        boolean joined = compactBags() ? bagId == id : deployed;
        int ink = joined ? 0xFFE0F2E9 : INK;
        int secondaryInk = joined ? JOINED_MINT : MUTED;
        if (b.active) {
            bagFace(g, b, joined, !context.isVisible() && bagId == id);
            if (keyboardFocus && b.isFocused()) LoadoutFeedback.focusRing(g, x, y, b.getWidth(), h);
        } else {
            boolean current = bagId == id;
            if (current) {
                horizontalGradient(g, x, y, b.getWidth(), h, readOnly(0xB0374F47), 0x00374F47);
                g.fill(x, y, x + px(2), y + h, readOnly(0xC86EAE94));
            }
            ink = readOnly(current ? READ_ONLY_CURRENT_INK : READ_ONLY_INK);
            secondaryInk = readOnly(READ_ONLY_INK);
        }
        if (compactBags()) {
            centered(g, number, b, b.getWidth(), ink);
            return;
        }
        int left = margin + px(8);
        float nameScale = 1.12f;
        if (bagWidth > px(110)) {
            int numberInk = secondaryInk;
            if (b.active) {
                int tabHeight = Math.min(h, lineHeight(1f) + 6);
                int tabWidth = margin + px(26) - x;
                cutPlate(g, x + 1, y + (h - tabHeight) / 2, tabWidth - 1, tabHeight, 0, 3,
                        joined ? JOINED_MINT : 0x873C565B);
                numberInk = joined ? JOINED_INK : id == bagId ? INK : MUTED;
            }
            text(g, number, left, y + (h - lineHeight(1f)) / 2, px(17), 1f, numberInk);
            left = margin + px(27);
        }
        int remaining = b.getX() + b.getWidth() - editWidth - px(3) - left;
        int nameHeight = lineHeight(nameScale);
        int statusHeight = deployed ? lineHeight(1f) + px(1) : 0;
        int top = y + (h - nameHeight - statusHeight) / 2;
        text(g, b.getMessage(), left, top, remaining, nameScale, ink);
        if (deployed) text(g, label("deployed"), left, top + nameHeight + px(1), remaining, 1f, secondaryInk);
    }

    private void drawSlot(GuiGraphics g, Button b, BackpackSlot slot) {
        var frame = b.getRectangle();
        int w = loadoutCardWidth(gearWidth, slot), h = loadoutCardHeight(slot);
        // Keep the old artwork size and center it in the shorter frame. Text fits the new edges.
        int artX = frame.left() - (w - frame.width()) / 2;
        int y = frame.top() - (h - frame.height()) / 2;
        ItemStack stack = equipment.get(slot);
        Component name = BackpackEquipmentRenderer.displayName(stack);
        boolean current = editing && previewSlot == slot;
        int designPadding = 8;
        int artPadding = 5;
        int padY = slot == BackpackSlot.MELEE ? artPadding : 3;
        int left = frame.left() + px(4), right = frame.right() - px(4);
        int baselineBottom = y + h - padY;
        float nameScale = w < px(75) ? 1f : 1.12f;
        Component role = slotLabel(slot);
        int roleY = Math.max(frame.top() + 3, y + padY);
        int roleInk = current ? 0xFFE0FAED : MUTED;
        if (slot.isEquipmentSlot()) {
            boolean compact = w <= px(60);
            int iconW = compact ? Math.min(px(9), h / 3) : w / 4;
            int iconH = compact ? iconW : h * 65 / 100;
            int lineW = right - left;
            // The item renderer centers a square inside the icon area.
            int iconInset = (iconW - Math.min(iconW, iconH)) / 2;
            int nameWidth = compact ? lineW : lineW - iconW + iconInset;
            int designNameWidth = w - 2 * designPadding - (compact ? 0 : iconW - iconInset);
            if (textWidth(name, nameScale) > designNameWidth) nameScale = 1f;
            int nameY = baselineBottom - lineHeight(nameScale);
            equipmentFace(g, b, slot, 0, current, false, nameY, left + Math.min(textWidth(name, nameScale), nameWidth));
            if (stack.isEmpty()) drawEmptySlot(g, right - iconW / 2, y + h / 2, current);
            BackpackEquipmentRenderer.renderIcon(g, stack, right - iconW,
                    compact ? y + padY : y + (h - iconH) / 2, iconW, iconH);
            text(g, role, left, roleY, lineW - iconW, 1f, roleInk);
            itemName(g, name, left, nameY, nameWidth, nameScale, current);
            return;
        }
        int nameY = baselineBottom - lineHeight(nameScale);
        int labelBand = artPadding + lineHeight(nameScale) + px(1);
        if (slot == BackpackSlot.MELEE) {
            // A square item icon can extend beside short labels without covering them.
            int marginY = Math.round(h * .16f);
            int sideSpace = (w - (h - 2 * marginY)) / 2 - designPadding;
            if (sideSpace >= Math.max(textWidth(role, 1f), textWidth(name, nameScale)) + px(2)) {
                labelBand = Math.min(labelBand, marginY);
            }
        }
        int artHeight = slot.isGunSlot() ? WEAPON_ART_CELL_HEIGHT : h;
        int artTop = y + (h - artHeight) / 2;
        Component type = slot.isGunSlot() ? BackpackEquipmentRenderer.category(stack) : Component.empty();
        Component prefix = type.getString().isBlank() ? Component.empty()
                : Component.translatable("screen.codpattern.loadout.type_prefix", type);
        int typeW = Math.min(textWidth(prefix, 1f), (right - left) / 2);
        int nameX = left + typeW;
        equipmentFace(g, b, slot, 0, current, false, nameY,
                nameX + Math.min(textWidth(name, nameScale), right - nameX));
        if (stack.isEmpty()) drawEmptySlot(g, artX + w / 2, y + h / 2, current);
        BackpackEquipmentRenderer.renderCardIcon(g, stack, artX, artTop, w, artHeight, 68, labelBand);
        text(g, role, left, roleY, right - left, 1f, roleInk);
        if (typeW > 0) {
            text(g, prefix, left, baselineBottom - lineHeight(1f), typeW, 1f, current ? JOINED_MUTED : MUTED);
        }
        itemName(g, name, nameX, nameY, right - nameX, nameScale, current);
    }

    private void drawEmptySlot(GuiGraphics g, int x, int y, boolean current) {
        int ink = current ? JOINED_MINT : 0x987C9996;
        g.fill(x - 4, y, x + 5, y + 1, ink);
        if (editing) g.fill(x, y - 4, x + 1, y + 5, ink);
    }

    private void drawRefit(GuiGraphics g, Button b) {
        int x = b.getX(), y = b.getY(), w = b.getWidth(), h = b.getHeight();
        boolean hot = highlighted(b);
        var feedback = LoadoutFeedback.update(b, hot, b.isHovered());
        float light = feedback.highlight();
        LoadoutPlate.control(g, x, y, w, h, feedback.pointer(), LoadoutFeedback.mix(light, 0xFF363733, 0xFF4D4435),
                LoadoutFeedback.mix(light, 0xBA253236, 0xDA373A34),
                LoadoutFeedback.mix(light, 0x397D745E, 0x8AC9AF84));
        int amber = LoadoutFeedback.mix(light, 0xFFB49B76, 0xFFFFD89B);
        int slotLeft = x - (refitSlotWidth - w) / 2;
        int iconX = slotLeft + REFIT_PADDING, midY = y + h / 2;
        int labelX = iconX + REFIT_ICON_WIDTH + REFIT_GAP;
        int iconRight = iconX + REFIT_ICON_WIDTH + 2;
        cutPlate(g, x, midY - 8, iconRight - x, 16, 0, 2,
                LoadoutFeedback.mix(light, 0xFFD5B280, 0xFFFFD89B));
        if (keyboardFocus && b.isFocused()) LoadoutFeedback.focusRing(g, x, y, w, h);
        int iconInk = 0xFF33291D;
        // Two adjustment sliders on the canvas pixel grid.
        g.fill(iconX, midY - 3, iconX + REFIT_ICON_WIDTH, midY - 2, iconInk);
        int slide = Math.round(4 * light);
        g.fill(iconX + 3 + slide, midY - 5, iconX + 5 + slide, midY, iconInk);
        g.fill(iconX, midY + 3, iconX + REFIT_ICON_WIDTH, midY + 4, iconInk);
        g.fill(iconX + 8 - slide, midY + 1, iconX + 10 - slide, midY + 6, iconInk);

        int keyW = refitKeyWidth(), keyH = lineHeight(1f) + 6;
        int keyX = slotLeft + refitSlotWidth - REFIT_PADDING - keyW;
        int ruleEnd = Math.round(Mth.lerp(light, (float) iconRight, keyX - REFIT_GAP));
        g.fill(x, y + h - 1, ruleEnd, y + h, amber);
        text(g, b.getMessage(), labelX, y + (h - lineHeight(1f)) / 2,
                keyX - REFIT_GAP - labelX, 1f, INK);
        keycap(g, REFIT_KEY, keyX, y + (h - keyH) / 2, keyW, keyH,
                0xFFFFD89B, amber);
    }

    @Override
    protected void renderCanvas(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (isTransitioning()) animateColumns(g);
        boolean blocked = isTransitioning() || context.isVisible();
        int x = blocked ? -1 : mouseX, y = blocked ? -1 : mouseY;
        if (backButton != null && pageHeight > canvasHeight) {
            int bottom = contentBottom();
            renderCanvasClipped(g, 0, 0, canvasWidth, bottom, () ->
                    drawPage(g, x, y < bottom ? y : -1, partialTick));
        } else {
            drawPage(g, x, y, partialTick);
        }
        if (backButton != null && compactBags()) backButton.render(g, x, y, partialTick);
        context.render(g, mouseX, mouseY, partialTick);
    }

    private void drawPage(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        boolean compact = compactBags();
        if (editing && equipment.containsKey(previewSlot)) {
            drawPreview(g, isTransitioning() ? transition.preview : previewStage());
        }
        title(g, margin, titleY, canvasWidth - margin * 2, label(compact ? "editor" : "overview"));
        if (data == null) {
            text(g, Component.translatable("screen.codpattern.backpack_menu.loading"), margin, rowsY, canvasWidth / 2, 1f, MUTED);
            return;
        }
        int bagRight = LoadoutScale.cardBounds(margin, 0, bagWidth, bagRowHeight()).right();
        heading(g, label(compact ? "bags_short" : "bags"), margin, headingY, bagRight - margin);
        if (!compact) {
            Component count = Component.literal(String.format(Locale.ROOT, "%02d / %d",
                    data.getBackpackCount(), BackpackConfig.MAX_BACKPACKS));
            int w = textWidth(count, 1f);
            text(g, count, bagRight - w, headingY, w, 1f, MUTED);
            int ruleY = headingY + lineHeight(1f) + px(4);
            int capacity = Math.round((bagRight - margin) * data.getBackpackCount() / (float) BackpackConfig.MAX_BACKPACKS);
            if (capacity > 0) cutPlate(g, margin, ruleY - 1, capacity, 2, 0, 1, JOINED_MINT);
        }
        var bag = data.getBackpacks_MAP().get(bagId);
        if (bag != null) {
            int right = slotButtons.get(BackpackSlot.PRIMARY).getRectangle().right();
            heading(g, BackpackNameHelper.displayNameComponent(bag, bagId), gearX, headingY, right - gearX);
        }
        renderCanvasWidgets(g, mouseX, mouseY, partialTick);
    }

    private boolean canRefit(BackpackSlot slot) {
        return editing && slot.isGunSlot() && TaczGatewayProvider.gateway().isGun(equipment.get(slot));
    }

    private boolean inRefitHoverArea(BackpackSlot slot, Button card, double x, double y) {
        if (!canRefit(slot)) return false;
        var action = refitBounds(slot, card);
        // Keep the path from the gun to its action traversable without activating the adjacent margins.
        return x >= card.getX() + card.getWidth() && x < action.right()
                && y >= action.top() && y < action.bottom();
    }

    private ScreenRectangle refitBounds(BackpackSlot slot, Button card) {
        int top = card.getY() - (loadoutCardHeight(slot) - card.getHeight()) / 2;
        return LoadoutScale.buttonBounds(card.getX() + card.getWidth() + gap, top, refitSlotWidth, REFIT_HEIGHT);
    }

    private void positionActions() {
        if (editButton != null) {
            Button owner = bagButtons.get(editOwner);
            editButton.visible = owner != null;
            if (owner != null) {
                editButton.setPosition(owner.getX() + owner.getWidth() - editButton.getWidth(), owner.getY());
            }
        }
        if (refitButton != null) {
            boolean focused = keyboardFocus && (getFocused() == slotButtons.get(previewSlot) || getFocused() == refitButton);
            refitButton.visible = !isTransitioning() && (overGunCard || focused) && canRefit(previewSlot);
            if (refitButton.visible) {
                Button owner = slotButtons.get(previewSlot);
                placeButton(refitButton, refitBounds(previewSlot, owner));
            }
        }
    }

    @Override
    protected void canvasMouseMoved(double x, double y) {
        if (x == lastX && y == lastY) return;
        lastX = x;
        lastY = y;
        minecraft.setLastInputType(InputType.MOUSE);
        keyboardFocus = false;
        updatePointer(x, y);
    }

    private void updatePointer(double x, double y) {
        if (context.isVisible()) return;
        if (backButton != null && y >= contentBottom()) {
            overGunCard = false;
            positionActions();
            return;
        }
        if (!editing) {
            for (var entry : bagButtons.entrySet()) {
                if (entry.getValue().isMouseOver(x, y)) {
                    previewBag(entry.getKey());
                    return;
                }
            }
            editOwner = 0;
        } else if (refitButton != null) {
            overGunCard = false;
            for (var entry : slotButtons.entrySet()) {
                if (entry.getValue().isMouseOver(x, y) || inRefitHoverArea(entry.getKey(), entry.getValue(), x, y)) {
                    previewSlot = entry.getKey();
                    overGunCard = previewSlot.isGunSlot();
                    break;
                }
            }
        }
        positionActions();
    }

    @Override
    protected boolean canvasMouseClicked(double x, double y, int button) {
        lastX = x;
        lastY = y;
        keyboardFocus = false;
        if (context.handleMenuClick(x, y, button)) return true;
        if (backButton != null && y >= contentBottom()) return backButton.mouseClicked(x, y, button);
        if (!editing && button == 1) {
            for (var entry : bagButtons.entrySet()) {
                if (entry.getValue().isMouseOver(x, y)) {
                    int id = entry.getKey();
                    context.show(this, id, data.getBackpacks_MAP().get(id).getName(), (int) x, (int) y,
                            canvasWidth, canvasHeight, this::hideActions, this::confirmDelete);
                    return true;
                }
            }
        }
        // The edit control is drawn on top of the right-hand edge of the bag button.
        if (editButton != null && editButton.mouseClicked(x, y, button)) return true;
        boolean handled = super.canvasMouseClicked(x, y, button);
        if (getFocused() != null && !children().contains(getFocused())) setFocused(null);
        return handled;
    }

    private void hideActions() {
        editOwner = 0;
        overGunCard = false;
        positionActions();
    }

    private void confirmDelete(int id) {
        minecraft.setScreen(new DeleteBackpackScreen(confirmed -> {
            minecraft.setScreen(this);
            if (confirmed) ModNetworkChannel.sendToServer(new DeleteBackpackPacket(id));
        }, Component.translatable("screen.codpattern.backpack.delete.title"),
                Component.translatable("screen.codpattern.backpack.delete.message", id)));
    }

    private void scrollTo(int requestedOffset) {
        // Both columns belong to one page, including the create button after the final bag.
        int next = Mth.clamp(requestedOffset, 0, Math.max(0, pageHeight - canvasHeight));
        int delta = scrollOffset - next;
        if (delta == 0) return;
        scrollOffset = next;
        titleY += delta;
        headingY += delta;
        rowsY += delta;
        stageY += delta;
        captionY += delta;
        for (var child : children()) {
            if (child != backButton && child instanceof AbstractWidget widget) widget.setY(widget.getY() + delta);
        }
    }

    private int contentBottom() {
        return backButton == null ? canvasHeight : footerTop - px(4);
    }

    private void reveal(AbstractWidget b) {
        if (b == null || b == backButton) return;
        if (b.getY() < 0) scrollTo(scrollOffset + b.getY() - px(3));
        else if (b.getY() + b.getHeight() > contentBottom())
            scrollTo(scrollOffset + b.getY() + b.getHeight() - contentBottom() + px(3));
    }

    @Override
    protected boolean canvasMouseScrolled(double x, double y, double delta) {
        if (pageHeight > canvasHeight && !context.isVisible()) {
            scrollTo(scrollOffset - (int) Math.round(delta * px(24)));
            if (!keyboardFocus) updatePointer(x, y);
            return true;
        }
        return super.canvasMouseScrolled(x, y, delta);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (isTransitioning()) return true;
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (context.isVisible()) context.hide();
            else onClose();
            return true;
        }
        if (context.isVisible()) return true;
        boolean enterEditor = key == GLFW.GLFW_KEY_D && !editing && bagButtons.containsKey(bagId);
        boolean leaveEditor = key == GLFW.GLFW_KEY_A && editing;
        if (modifiers == 0 && (enterEditor || leaveEditor)) {
            minecraft.setLastInputType(InputType.KEYBOARD_ARROW);
            switchView(enterEditor, bagId);
            return true;
        }
        if (key == GLFW.GLFW_KEY_R && modifiers == 0 && refitButton != null && canRefit(previewSlot)
                && (refitButton.visible || (keyboardFocus && getFocused() == slotButtons.get(previewSlot)))) {
            openRefit();
            return true;
        }
        boolean navigate = key == GLFW.GLFW_KEY_TAB || (key >= GLFW.GLFW_KEY_RIGHT && key <= GLFW.GLFW_KEY_UP);
        if (navigate) keyboardFocus = true;
        if (editing && navigateSlots(key)) return true;
        if (!editing && navigate && editButton != null) {
            boolean forwardTab = key == GLFW.GLFW_KEY_TAB && !hasShiftDown();
            if (getFocused() == editButton) {
                setFocused(bagButtons.get(editOwner));
                if (key == GLFW.GLFW_KEY_LEFT || (key == GLFW.GLFW_KEY_TAB && !forwardTab)) return true;
                hideActions();
            } else if (forwardTab || key == GLFW.GLFW_KEY_RIGHT) {
                for (var entry : bagButtons.entrySet()) {
                    if (getFocused() == entry.getValue()) {
                        previewBag(entry.getKey());
                        setFocused(editButton);
                        reveal(editButton);
                        return true;
                    }
                }
            }
        }
        var previousFocus = getFocused();
        boolean handled = super.keyPressed(key, scanCode, modifiers);
        if (navigate && getFocused() instanceof AbstractWidget focused) {
            reveal(focused);
            if (focused == editButton || focused == refitButton) return true;
            hideActions();
            if (!editing) {
                bagButtons.forEach((id, b) -> { if (focused == b) previewBag(id); });
            } else {
                slotButtons.forEach((slot, b) -> {
                    if (focused == b) {
                        previewSlot = slot;
                        overGunCard = slot.isGunSlot();
                        positionActions();
                    }
                });
            }
        }
        return handled || (navigate && getFocused() != previousFocus);
    }

    private boolean navigateSlots(int key) {
        // Up/down follows all five slots in loadout order. The equipment pair also accepts left/right.
        for (var entry : slotButtons.entrySet()) {
            BackpackSlot current = entry.getKey();
            if (getFocused() != entry.getValue() && !(getFocused() == refitButton && current == previewSlot)) continue;
            BackpackSlot[] slots = BackpackSlot.values();
            BackpackSlot next = switch (key) {
                case GLFW.GLFW_KEY_UP -> slots[Math.max(0, current.ordinal() - 1)];
                case GLFW.GLFW_KEY_DOWN -> slots[Math.min(slots.length - 1, current.ordinal() + 1)];
                case GLFW.GLFW_KEY_LEFT -> current == BackpackSlot.ITEM2 ? BackpackSlot.ITEM1 : null;
                case GLFW.GLFW_KEY_RIGHT -> current == BackpackSlot.ITEM1 ? BackpackSlot.ITEM2 : null;
                default -> null;
            };
            if (next == null) return false;
            previewSlot = next;
            Button target = slotButtons.get(next);
            setFocused(target);
            reveal(target);
            overGunCard = next.isGunSlot();
            positionActions();
            return true;
        }
        return false;
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        return isTransitioning() || super.keyReleased(key, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        return isTransitioning() || super.charTyped(character, modifiers);
    }

    @Override
    public void onClose() {
        if (isTransitioning()) return;
        if (editing) {
            switchView(false, bagId);
        } else {
            super.onClose();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
