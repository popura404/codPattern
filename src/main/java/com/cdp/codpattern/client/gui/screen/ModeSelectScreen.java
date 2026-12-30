package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.client.gui.modern.ActionControl;
import com.cdp.codpattern.client.gui.modern.ActionScreen;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.ClientModePresentationRegistry;
import com.cdp.codpattern.app.match.model.ModeDescriptor;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.gui.CodTheme;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.gui.screen.match.LobbyBackButton;
import com.cdp.codpattern.client.gui.screen.match.LobbyCanvas;
import com.cdp.codpattern.client.gui.screen.match.LobbySounds;
import com.cdp.codpattern.client.gui.screen.match.ModeLobbyCaption;
import com.cdp.codpattern.client.gui.screen.match.ModePreviewPanel;
import com.cdp.codpattern.client.gui.screen.match.ModeSelectButton;
import net.minecraft.Util;
import net.minecraft.client.InputType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.NotNull;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class ModeSelectScreen extends ActionScreen {
    private static final int CROSS_FADE_MS = 220;
    private static final Component HEADER = Component.translatable("screen.codpattern.mode_select.header");

    private static final int ROW_HEIGHT = 46;
    private static final int ROW_GAP = 3;
    private static final int CONTENT_GAP = 2;
    private static final int SCROLL_HIT_WIDTH = 7;

    private final Screen previousScreen;
    private final List<ModeSelectButton> rows = new ArrayList<>();
    private final List<ModeLobbyCaption> captions = new ArrayList<>();

    private int canvasWidth, canvasHeight;
    private int menuX, menuWidth, headerY, listY;
    private int captionRight, captionBottom;
    private int firstVisible, visibleCount;
    private int previewIndex, previousIndex = -1;
    private long transitionStart;
    private long captionStart;
    private boolean previewHasPhoto;
    private boolean checkInitialHover;
    private String lastRoomContext;
    private ModeSelectButton pointedRow, pressedRow;
    private LobbyBackButton backButton;
    private long openRoomAt;

    public ModeSelectScreen(Screen previousScreen) {
        super(Component.translatable("screen.codpattern.mode_select.title"));
        this.previousScreen = previousScreen;
    }

    @Override
    protected void init() {
        super.init();
        clearControls();
        rows.clear();
        captions.clear();
        pointedRow = null;
        pressedRow = null;
        lastRoomContext = null;
        List<ModeDescriptor> modes = GameModeRegistry.orderedModes();
        canvasWidth = GuiTextHelper.referenceViewportSize(minecraft.getWindow().getWidth());
        canvasHeight = GuiTextHelper.referenceViewportSize(minecraft.getWindow().getHeight());
        boolean compact = canvasWidth <= 350 || canvasWidth < canvasHeight;
        int pageInset = Math.round(canvasWidth * 0.04f);
        menuX = Math.round(canvasWidth * 0.03f);
        headerY = Math.round(canvasHeight * (compact ? 0.01f : 0.03f));
        int idealWidth = compact ? Math.min(Math.round(canvasWidth * 0.47f), 135) : Math.round(canvasWidth * 0.26f);
        int baseMenuWidth = Math.min(canvasWidth - 2 * menuX, Math.max(108, idealWidth));
        menuWidth = Math.round(baseMenuWidth * 0.8f);
        listY = headerY + Math.round(font.lineHeight * ModeSelectButton.LABEL_SCALE) + CONTENT_GAP;

        ScreenRectangle backBounds = LobbyBackButton.bounds(canvasWidth, canvasHeight);
        captionRight = canvasWidth - pageInset;
        captionBottom = Math.round(canvasHeight * (compact ? 0.88f : 0.93f));
        if (compact) {
            captionBottom = Math.min(captionBottom, backBounds.top() - CONTENT_GAP);
        }
        int preferredWidth = Math.round(canvasWidth * (compact ? 0.90f : 0.61f));
        int maxWidth = canvasWidth - pageInset * 2;
        int menuRight = menuX + menuWidth + SCROLL_HIT_WIDTH;
        int firstRowBottom = listY + ROW_HEIGHT + CONTENT_GAP;
        int listBottom = backBounds.top() - CONTENT_GAP;
        for (ModeDescriptor mode : modes) {
            ModeLobbyCaption caption = ModeLobbyCaption.layout(font, mode, preferredWidth, maxWidth,
                    captionBottom - headerY);
            if (caption.firstLineOverlapping(menuRight, captionRight, captionBottom) < firstRowBottom) {
                caption = ModeLobbyCaption.layout(font, mode, preferredWidth, maxWidth,
                        Math.max(1, captionBottom - firstRowBottom));
            }
            listBottom = Math.min(listBottom,
                    caption.firstLineOverlapping(menuRight, captionRight, captionBottom) - CONTENT_GAP);
            captions.add(caption);
            rows.add(addControl(new ModeSelectButton(
                    new ScreenRectangle(menuX, listY, menuWidth, ROW_HEIGHT), mode,
                    ModePreviewPanel.accentColor(mode.gameType()),
                    button -> pressMode((ModeSelectButton) button))));
        }

        visibleCount = Math.min(rows.size(), Math.max(1, (listBottom - listY + ROW_GAP) / (ROW_HEIGHT + ROW_GAP)));
        previewIndex = Mth.clamp(previewIndex, 0, Math.max(0, rows.size() - 1));
        previousIndex = -1;
        moveWindowToPreview(previewIndex);
        if (rows.size() > visibleCount) {
            int track = menuX + menuWidth;
            addInput(new ActionControl(LobbyCanvas.toGui(track), LobbyCanvas.toGui(listY),
                    LobbyCanvas.toGui(SCROLL_HIT_WIDTH), LobbyCanvas.toGui(listHeight()), HEADER, b -> {}) {
                @Override public boolean focusable() { return false; }
                @Override public void onClick(double x, double y) {
                    int slot = (int) ((LobbyCanvas.toReference(y) - listY) * rows.size() / listHeight());
                    scrollTo(slot - visibleCount / 2, x, y);
                }
            });
        }
        backButton = addControl(new LobbyBackButton(backBounds, button -> onClose()));
        if (!rows.isEmpty()) {
            startCaption(Util.getMillis());
        }
        if (!rows.isEmpty() && minecraft.getLastInputType().isKeyboard()) {
            focusControl(rows.get(previewIndex));
        }
        checkInitialHover = true;
    }

    private void refreshJoinedMode() {
        String roomKey = ClientMatchState.roomContextName();
        if (Objects.equals(lastRoomContext, roomKey)) {
            return;
        }
        lastRoomContext = roomKey;
        String joinedMode = null;
        if (roomKey != null && !roomKey.isBlank()) {
            try {
                joinedMode = GameModeRegistry.canonicalize(RoomId.decode(roomKey).gameType());
            } catch (IllegalArgumentException ignored) {
                // A room key without a valid mode cannot identify a lobby row.
            }
        }
        for (ModeSelectButton row : rows) {
            row.setRoomJoined(joinedMode != null
                    && joinedMode.equals(GameModeRegistry.canonicalize(row.descriptor().gameType())));
        }
    }

    private void pressMode(ModeSelectButton row) {
        if (pressedRow == null) {
            pressedRow = row;
            openRoomAt = 0;
        }
    }

    private void moveWindowToPreview(int index) {
        if (visibleCount > 0) {
            positionRows(Mth.clamp(firstVisible, index - visibleCount + 1, index));
        } else {
            firstVisible = 0;
        }
    }

    private void positionRows(int offset) {
        firstVisible = Mth.clamp(offset, 0, rows.size() - visibleCount);
        for (int index = 0; index < rows.size(); index++) {
            ModeSelectButton row = rows.get(index);
            int slot = index - firstVisible;
            row.visible = slot >= 0 && slot < visibleCount;
            row.active = row.visible;
            if (row.visible) {
                row.setLobbyY(listY + slot * (ROW_HEIGHT + ROW_GAP));
            } else if (focusedControl() == row) {
                focusControl(null);
            }
        }
    }

    @Override
    public void render(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (checkInitialHover) {
            checkInitialHover = false;
            if (!minecraft.getLastInputType().isKeyboard()) {
                previewUnderPointer(mouseX, mouseY);
            }
        }

        refreshJoinedMode();
        ActionControl engaged = minecraft.getLastInputType().isKeyboard() ? focusedControl() : pointedRow;
        if (pressedRow != null) {
            engaged = pressedRow;
        }
        for (ModeSelectButton row : rows) {
            row.setEngaged(row.visible && row == engaged);
        }

        long now = Util.getMillis();
        ModePreviewPanel.renderFullscreenBase(graphics, width, height, 1.0f);
        if (!rows.isEmpty()) {
            float t = transitionProgress(now);
            float progress = t * t * (3f - 2f * t);
            if (progress < 1.0f) {
                // The incoming photo already attenuates the outgoing one. Only fade out to the
                // shared base when the next mode has no photo of its own.
                ModePreviewPanel.renderFullscreenModeLayer(graphics, width, height,
                        rows.get(previousIndex).descriptor(), previewHasPhoto ? 1.0f : 1.0f - progress);
            } else {
                previousIndex = -1;
            }
            ModePreviewPanel.renderFullscreenModeLayer(graphics, width, height,
                    rows.get(previewIndex).descriptor(), progress);
        }
        ModePreviewPanel.renderLobbyShade(graphics, width, height);
        LobbyCanvas.begin(graphics);
        GuiTextHelper.drawScaledString(graphics, font, HEADER.getVisualOrderText(), menuX, headerY,
                ModeSelectButton.LABEL_SCALE, CodTheme.TEXT_PRIMARY, true);
        if (rows.isEmpty()) {
            UiCanvas.of(graphics).drawCenteredString(font, Component.translatable("screen.codpattern.mode_select.empty"),
                    canvasWidth / 2, (canvasHeight - font.lineHeight) / 2, CodTheme.TEXT_PRIMARY);
        } else {
            captions.get(previewIndex).drawEntering(graphics, captionRight, captionBottom, now - captionStart);
        }
        if (rows.size() > visibleCount) {
            renderScrollbar(graphics);
        }
        graphics.pose().popPose();
        if (pressedRow != null && openRoomAt == 0) {
            // Start immediately before drawing the first pressed frame.
            pressedRow.beginPress();
            openRoomAt = Util.getMillis() + ModeSelectButton.PRESS_DURATION_MS;
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        if (pressedRow != null && Util.getMillis() >= openRoomAt && minecraft.screen == this) {
            minecraft.setScreen(new ModeRoomScreen(pressedRow.descriptor().gameType(), this));
        }
    }

    private void renderScrollbar(GuiGraphics graphics) {
        int x = menuX + menuWidth + CONTENT_GAP;
        int height = listHeight();
        int thumb = Math.max(5, height * visibleCount / rows.size());
        int y = listY + (height - thumb) * firstVisible / (rows.size() - visibleCount);
        var ui = UiCanvas.of(graphics);
        ui.fill(x, listY, x + 2, listY + height, 0x800B0F12);
        ui.fill(x, y, x + 2, y + thumb, 0xCCDEE4E4);
    }

    private int listHeight() {
        return visibleCount * (ROW_HEIGHT + ROW_GAP) - ROW_GAP;
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        if (pressedRow != null) {
            return;
        }
        minecraft.setLastInputType(InputType.MOUSE);
        super.mouseMoved(mouseX, mouseY);
        previewUnderPointer(mouseX, mouseY);
    }

    private void previewUnderPointer(double mouseX, double mouseY) {
        pointedRow = null;
        for (ModeSelectButton row : rows) {
            if (row.isMouseOver(mouseX, mouseY)) {
                pointedRow = row;
                if (focusedControl() != row) {
                    focusControl(row);
                }
                return;
            }
        }
    }

    private void scrollTo(int offset, double mouseX, double mouseY) {
        positionRows(offset);
        previewUnderPointer(mouseX, mouseY);
        if (!rows.get(previewIndex).visible) {
            focusControl(rows.get(Mth.clamp(previewIndex, firstVisible, firstVisible + visibleCount - 1)));
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (pressedRow != null) {
            return true;
        }
        double x = LobbyCanvas.toReference(mouseX);
        double y = LobbyCanvas.toReference(mouseY);
        if (rows.size() > visibleCount && delta != 0 && x >= menuX && x < menuX + menuWidth + SCROLL_HIT_WIDTH
                && y >= listY && y < listY + listHeight()) {
            minecraft.setLastInputType(InputType.MOUSE);
            scrollTo(firstVisible + (delta > 0 ? -1 : 1), mouseX, mouseY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    protected boolean acceptsInput(ActionControl control) {
        return pressedRow == null;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            LobbySounds.back();
            return super.keyPressed(key, scanCode, modifiers);
        }
        if (pressedRow != null) {
            return true;
        }
        if (!rows.isEmpty() && (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN)) {
            int index = focusedControl() instanceof ModeSelectButton
                    ? previewIndex + (key == GLFW.GLFW_KEY_DOWN ? 1 : -1) : previewIndex;
            index = Mth.clamp(index, 0, rows.size() - 1);
            moveWindowToPreview(index);
            focusControl(rows.get(index));
            return true;
        }
        if (!rows.isEmpty() && focusedControl() == null
                && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            focusControl(rows.get(previewIndex));
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void focusControl(ActionControl listener) {
        super.focusControl(listener);
        if (listener instanceof ModeSelectButton row) {
            int index = rows.indexOf(row);
            if (index >= 0 && index != previewIndex) {
                changePreview(index);
            }
        }
    }

    private void changePreview(int index) {
        long now = Util.getMillis();
        float progress = transitionProgress(now);
        int from = previewIndex;
        if (index == previousIndex) {
            // Reversing the same pair should continue from the current blend.
            transitionStart = now - Math.round((1.0f - progress) * CROSS_FADE_MS);
        } else {
            if (progress < 0.5f) {
                from = previousIndex;
            }
            transitionStart = now;
        }
        previousIndex = from;
        previewIndex = index;
        startCaption(now);
    }

    private void startCaption(long now) {
        captionStart = now;
        String gameType = rows.get(previewIndex).descriptor().gameType();
        backButton.setAccentColor(ModePreviewPanel.accentColor(gameType));
        previewHasPhoto = ClientModePresentationRegistry.find(gameType)
                .filter(presentation -> presentation.previewTexture() != null).isPresent();
    }

    private float transitionProgress(long now) {
        return previousIndex < 0 ? 1.0f
                : Mth.clamp((now - transitionStart) / (float) CROSS_FADE_MS, 0.0f, 1.0f);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(previousScreen);
        }
    }

    @Override
    public void removed() {
        pressedRow = null;
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

}
