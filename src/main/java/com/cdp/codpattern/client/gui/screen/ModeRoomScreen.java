package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeDescriptor;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.client.extension.StartVotePresentationRule;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.gui.refit.ModeRoomActionButton;
import com.cdp.codpattern.client.gui.screen.match.LobbyBackButton;
import com.cdp.codpattern.client.gui.screen.match.LobbyCanvas;
import com.cdp.codpattern.client.gui.screen.match.LobbySounds;
import com.cdp.codpattern.client.gui.screen.match.ModeLobbyCaption;
import com.cdp.codpattern.client.gui.screen.match.ModePreviewPanel;
import com.cdp.codpattern.client.network.ModeRoomClientPackets;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomActionController;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomButtonStateBinder;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomData;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomInfoPanelRenderer;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomListRenderer;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomSessionState;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomStateEvaluator;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomTeamPage;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomTextFormatter;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomUiState;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FastColor;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.NotNull;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public class ModeRoomScreen extends Screen {
    private static final int BASE_ROOM_HEADER_HEIGHT = 38;
    private static final int BACKGROUND_SCRIM = 0x50000000;
    private static final long ENTER_ANIMATION_MS = 180L;
    private static final long INFO_CONTENT_FADE_MS = 180L;

    private final ModeRoomSessionState roomState;
    private final ModeRoomUiState uiState = new ModeRoomUiState();
    private final ModeRoomActionController actionController;
    private final String modeFilterGameType;
    private final Screen previousScreen;
    private ModeRoomListRenderer roomListRenderer = new ModeRoomListRenderer();
    private ModeRoomInfoPanelRenderer infoPanel = new ModeRoomInfoPanelRenderer();
    private ClientLevel subscribedLevel;
    private ClientPacketListener subscribedConnection;
    private ModeDescriptor backdropMode;
    private ModeLobbyCaption emptyCaption;
    private Component header;
    private Component roomCount = Component.empty();
    private List<FormattedCharSequence> tooltipLines;
    private ClientTooltipPositioner tooltipPositioner;
    private int headerY;
    private boolean compact;
    private boolean detailsOpen;

    // 房间列表区域
    private int roomListX;
    private int roomListY;
    private int roomListWidth;
    private int roomListHeight;
    private int roomListScrollOffset = 0;
    private int roomListMaxScrollOffset = 0;
    private ModeRoomListRenderer.RenderResult roomListRenderResult = ModeRoomListRenderer.RenderResult.empty();

    // 右侧信息面板区域
    private int rightPanelX;
    private int rightPanelY;
    private int rightPanelWidth;
    private int rightPanelHeight;
    private int infoScrollOffset;
    private int infoMaxScrollOffset;

    // 视觉状态
    private long openedAtMs = 0L;
    private final Map<String, Long> roomEnteredAtMs = new HashMap<>();
    private String infoContextKey = "";
    private long infoContentTransitionAtMs = 0L;

    // 房内操作按钮
    private RoomViewContext teamView;
    private final List<Button> teamActions = new ArrayList<>();
    private Button previousTeams;
    private Button nextTeams;
    private int teamPage;
    private int teamButtonWidth;
    private ModeRoomActionButton readyButton;
    private Button voteStartButton;
    private Button voteEndButton;
    private ModeRoomActionButton membershipButton;
    private Button listFocus;
    private Button cardLeaveButton;
    private List<Button> matchActions = List.of();
    private int actionTopY;

    public ModeRoomScreen() {
        this(null, null);
    }

    public ModeRoomScreen(String modeFilterGameType) {
        this(modeFilterGameType, null);
    }

    public ModeRoomScreen(String modeFilterGameType, Screen previousScreen) {
        super(Component.translatable("screen.codpattern.room.title"));
        this.modeFilterGameType = normalizeModeFilter(modeFilterGameType);
        this.roomState = new ModeRoomSessionState(this.modeFilterGameType == null ? null : this::matchesModeFilter);
        this.previousScreen = previousScreen;
        this.actionController = new ModeRoomActionController(roomState, uiState, this::updateButtonStates);
    }

    @Override
    protected void init() {
        super.init();

        compact = width < scaled(460);
        roomListX = Math.max(scaled(6), Math.round(width * 0.035f));
        headerY = Math.max(scaled(4), Math.round(height * 0.035f));
        roomListY = headerY + GuiTextHelper.referenceLineHeight(font, 1.5f) + scaled(7);
        ScreenRectangle backBounds = LobbyBackButton.bounds(
                GuiTextHelper.referenceViewportSize(minecraft.getWindow().getWidth()),
                GuiTextHelper.referenceViewportSize(minecraft.getWindow().getHeight()));
        int contentBottom = LobbyCanvas.toGui(backBounds.top()) - scaled(4);
        int contentWidth = width - 2 * roomListX;
        roomListHeight = Math.max(1, contentBottom - roomListY);
        roomListWidth = compact ? contentWidth : clamp(Math.round(width * 0.30f), scaled(164), scaled(300));
        rightPanelX = compact ? roomListX : roomListX + roomListWidth + scaled(14);
        rightPanelWidth = width - roomListX - rightPanelX;
        rightPanelY = roomListY;
        rightPanelHeight = compact ? roomListHeight : ModeRoomListRenderer.listViewportHeight(roomListHeight);

        backdropMode = modeFilterGameType == null ? null : GameModeRegistry.find(modeFilterGameType).orElse(null);
        header = Component.translatable(resolveRoomHeaderKey());
        emptyCaption = null;
        if (!compact && backdropMode != null) {
            int captionWidth = (int) LobbyCanvas.toReference(rightPanelWidth);
            emptyCaption = ModeLobbyCaption.layout(font, backdropMode, captionWidth, captionWidth,
                    (int) LobbyCanvas.toReference(rightPanelHeight));
        }
        roomListRenderResult = ModeRoomListRenderer.RenderResult.empty();
        openedAtMs = System.currentTimeMillis();
        subscribeLobby();
        addButtons();
        LobbyBackButton back = addRenderableWidget(new LobbyBackButton(backBounds, btn -> onClose()));
        if (backdropMode != null) back.setAccentColor(ModePreviewPanel.accentColor(backdropMode.gameType()));
        if (listFocus.visible && minecraft.getLastInputType().isKeyboard()) {
            setFocused(listFocus);
        }
    }

    /**
     * 添加 UI 按钮
     */
    private void addButtons() {
        listFocus = listControl(roomListX, roomListY, roomListWidth, roomListHeight, header, btn -> openSelectedRoom());
        cardLeaveButton = listControl(0, 0, 0, 0, Component.translatable("screen.codpattern.room.action.leave"),
                btn -> actionController.leaveRoom());
        cardLeaveButton.visible = false;
        teamView = null;
        teamActions.clear();
        previousTeams = pageButton("<", "previous_teams", -1);
        nextTeams = pageButton(">", "next_teams", 1);
        readyButton = actionButton("ready", btn -> actionController.toggleReady(), 0xFF98DDB7);
        voteStartButton = actionButton("vote_start", btn -> actionController.voteStart(), 0xFFEAC489);
        voteEndButton = actionButton("vote_end", btn -> actionController.voteEnd(), 0xFFE88279);
        membershipButton = actionButton("action.join", btn -> activateMembership(), 0xFFCEDDDB);
        membershipButton.setPrimaryStyle(true);
        matchActions = List.of(readyButton, voteStartButton, voteEndButton, membershipButton);
        updateButtonStates();
    }

    private Button listControl(int x, int y, int width, int height, Component label, Button.OnPress press) {
        return addRenderableWidget(new Button(x, y, width, height, label, press, narration -> narration.get()) {
            @Override
            public void playDownSound(@NotNull SoundManager manager) {
                // Mouse clicks use the clipped row hitboxes. This path is keyboard activation only.
                if (actionController.hasPendingAction()) return;
                String current = ClientRoomViews.currentRoomKey();
                if (this == cardLeaveButton || (!compact && current != null && current.equals(displayedRoomKey()))) {
                    playRoomActionSound(ModeRoomListRenderer.ActionType.LEAVE, current);
                } else if (compact || current != null) {
                    LobbySounds.select();
                } else {
                    LobbySounds.accept();
                }
            }

            @Override
            public boolean mouseClicked(double mouseX, double mouseY, int button) {
                return false; // Only the visible room rows accept pointer input.
            }

            @Override
            public void renderWidget(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
                if (isFocused() && minecraft.getLastInputType().isKeyboard()) {
                    UiCanvas.of(graphics).renderOutline(getX() - 1, getY() - 1, getWidth() + 2, getHeight() + 2, 0xBBFFFFFF);
                }
            }
        });
    }

    private ModeRoomActionButton actionButton(String key, Button.OnPress press, int accent) {
        return actionButton(Component.translatable("screen.codpattern.room." + key), press, accent);
    }

    private ModeRoomActionButton actionButton(Component label, Button.OnPress press, int accent) {
        int height = scaled(rightPanelHeight < scaled(175) ? 14 : 20);
        return addRenderableWidget(new ModeRoomActionButton(0, 0, 1, height, label, press, accent));
    }

    private Button pageButton(String glyph, String key, int direction) {
        ModeRoomActionButton button = actionButton(Component.literal(glyph), btn -> {
            teamPage += direction;
            updateButtonStates();
        }, 0xFFCEDDDB);
        button.setTooltipText(Component.translatable("screen.codpattern.room." + key));
        return button;
    }

    private void bindTeamActions(RoomViewContext view) {
        if (Objects.equals(teamView, view)) return;
        teamActions.forEach(this::removeWidget);
        teamActions.clear();
        teamView = view;
        teamPage = 0;
        teamButtonWidth = scaled(56);
        if (view == null) return;
        for (TeamDescriptor team : ModeRoomTextFormatter.roomTeams(view.room().gameType())) {
            Component label = Component.translatable("screen.codpattern.room.join_team",
                    ModeRoomTextFormatter.teamName(team));
            ModeRoomActionButton button = actionButton(label, btn -> {
                if (view.equals(roomState.joinedView()) && view.room().encode().equals(displayedRoomKey())) {
                    actionController.selectTeam(team.teamName());
                }
            }, team.accentColor() | 0xFF000000);
            button.setTooltipText(label);
            teamActions.add(button);
            teamButtonWidth = Math.max(teamButtonWidth, Math.min(scaled(108),
                    GuiTextHelper.referenceWidth(font, label) + scaled(12)));
        }
    }

    /**
     * 更新按钮状态
     */
    private void updateButtonStates() {
        if (membershipButton == null) {
            return;
        }
        String membershipRoom = ClientRoomViews.currentRoomKey();
        boolean hasJoinedRoom = membershipRoom != null;
        String target = displayedRoomKey();
        boolean viewingJoined = hasJoinedRoom && membershipRoom.equals(target);
        boolean showDetails = !compact || detailsOpen;
        boolean showCurrentRoomControls = showDetails && viewingJoined;
        boolean hasTeamSelection = actionController.joinedRoomHasCapability(ModeCapability.TEAM_SELECTION);
        boolean hasReadyState = actionController.joinedRoomHasCapability(ModeCapability.READY_STATE);
        boolean hasStartVote = actionController.joinedRoomHasCapability(ModeCapability.START_VOTE);
        boolean hasEndVote = actionController.joinedRoomHasCapability(ModeCapability.END_VOTE);
        boolean localPlayerReady = ModeRoomStateEvaluator.isLocalPlayerReady(
                Minecraft.getInstance().player == null ? null : Minecraft.getInstance().player.getUUID(),
                roomState.teamPlayers());
        boolean startAllowed = actionController.allows(ModeCapability.START_VOTE);
        var presentation = showCurrentRoomControls && hasStartVote
                ? actionController.startVotePresentation(startAllowed) : StartVotePresentationRule.Result.UNCHANGED;
        bindTeamActions(hasTeamSelection ? roomState.joinedView() : null);
        ModeRoomButtonStateBinder.apply(readyButton, voteStartButton, voteEndButton, teamActions,
                localPlayerReady, actionController.allows(ModeCapability.TEAM_SELECTION),
                actionController.allows(ModeCapability.READY_STATE), startAllowed && presentation.allows(),
                actionController.allows(ModeCapability.END_VOTE));
        readyButton.setConfirmed(localPlayerReady);
        readyButton.visible = showCurrentRoomControls && hasReadyState;
        voteStartButton.visible = showCurrentRoomControls && hasStartVote;
        voteEndButton.visible = showCurrentRoomControls && hasEndVote;
        membershipButton.visible = target != null && !viewingJoined && (compact ? detailsOpen : hasJoinedRoom);
        membershipButton.active = membershipButton.visible && !actionController.hasPendingAction();
        boolean cancel = target != null && target.equals(actionController.pendingSwitchTargetRoom());
        membershipButton.setCancelling(cancel);
        String actionKey = hasJoinedRoom ? "screen.codpattern.room.action.switch" : "screen.codpattern.room.action.join";
        membershipButton.setMessage(Component.translatable(cancel ? "gui.cancel" : actionKey));
        ModeRoomData selected = roomState.rooms().get(target);
        int modeAccent = selected == null ? 0xFFCEDDDB : ModePreviewPanel.accentColor(selected.gameType);
        membershipButton.setAccentColor(cancel ? 0xFFFFC68C
                : FastColor.ARGB32.lerp(0.25f, modeAccent | 0xFF000000, 0xFFFFFFFF));
        listFocus.visible = !compact || !detailsOpen;
        listFocus.active = !roomState.rooms().isEmpty();
        listFocus.setMessage(selected == null ? header : Component.literal(selected.mapName));
        if (!listFocus.visible || !hasJoinedRoom) cardLeaveButton.visible = false;
        cardLeaveButton.active = !actionController.hasPendingAction();
        cardLeaveButton.setMessage(Component.translatable(actionController.isLeavePending()
                ? "gui.cancel" : "screen.codpattern.room.action.leave"));
        layoutActions(showCurrentRoomControls && teamView != null && teamView.equals(ClientRoomViews.current()));
        if (getFocused() instanceof Button focused && (!focused.visible || !focused.active)) {
            if (listFocus.visible && listFocus.active) setFocused(listFocus);
            else focusDetailAction();
        }
        if (voteStartButton.visible) voteStartButton.setTooltip(presentation.replaceTooltip() ? presentation.tooltip() : null);
    }

    private String displayedRoomKey() {
        String selected = roomState.selectedRoom();
        return selected != null && (roomState.rooms().containsKey(selected)
                || selected.equals(actionController.pendingSwitchTargetRoom())) ? selected : roomState.joinedRoom();
    }

    private void activateMembership() {
        String target = displayedRoomKey();
        if (target == null || actionController.hasPendingAction()) {
            return;
        }
        actionController.switchToRoom(target);
    }

    private void layoutActions(boolean showTeamControls) {
        int bottom = rightPanelY + rightPanelHeight;
        boolean showTeams = showTeamControls && !teamActions.isEmpty();
        previousTeams.visible = nextTeams.visible = false;
        for (Button button : teamActions) button.visible = false;
        List<Button> lower = matchActions.stream().filter(button -> button.visible).toList();
        if (!showTeams && lower.isEmpty()) {
            actionTopY = bottom;
            return;
        }
        int padding = Math.min(scaled(8), rightPanelWidth / 6);
        int width = Math.max(3, rightPanelWidth - padding * 2);
        int gap = Math.min(scaled(3), (width - 3) / 2);
        int widestLabel = lower.stream().mapToInt(button -> GuiTextHelper.referenceWidth(font, button.getMessage()))
                .max().orElse(0);
        int maxColumns = clamp((width + gap) / (widestLabel + scaled(8) + gap), 1, 3);
        int rows = (showTeams ? 1 : 0) + (lower.size() + maxColumns - 1) / maxColumns;
        int height = membershipButton.getHeight();
        actionTopY = bottom - padding - rows * (height + gap) + gap;
        int y = actionTopY;
        if (showTeams) {
            int x = rightPanelX + padding;
            ModeRoomTeamPage page = ModeRoomTeamPage.layout(teamActions.size(), teamPage, width,
                    teamButtonWidth, scaled(22), gap);
            teamPage = page.index();
            if (page.gutter() > 0) {
                previousTeams.visible = nextTeams.visible = true;
                previousTeams.setX(x);
                previousTeams.setY(y);
                previousTeams.setWidth(page.gutter() - gap);
                nextTeams.setX(x + width - page.gutter() + gap);
                nextTeams.setY(y);
                nextTeams.setWidth(page.gutter() - gap);
            }
            List<Button> visible = teamActions.subList(page.start(), page.end());
            for (Button button : visible) button.visible = true;
            placeActionRow(visible, x + page.gutter(), y, width - 2 * page.gutter(), gap);
            y += height + gap;
        }
        for (int i = 0; i < lower.size(); i += maxColumns) {
            placeActionRow(lower.subList(i, Math.min(i + maxColumns, lower.size())), rightPanelX + padding, y, width, gap);
            y += height + gap;
        }
    }

    private static void placeActionRow(List<Button> buttons, int x, int y, int width, int gap) {
        for (int col = 0; col < buttons.size(); col++) {
            int left = x + col * (width + gap) / buttons.size();
            int right = x + (col + 1) * (width + gap) / buttons.size() - gap;
            Button button = buttons.get(col);
            button.setX(left);
            button.setY(y);
            button.setWidth(right - left);
        }
    }

    private void focusDetailAction() {
        for (Button team : teamActions) {
            if (team.visible && team.active) {
                setFocused(team);
                return;
            }
        }
        setFocused(matchActions.stream().filter(button -> button.visible && button.active).findFirst().orElse(null));
    }

    @Override
    public void render(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);

        Minecraft mc = Minecraft.getInstance();
        float enterProgress = enterProgress();
        float cancelProgress = uiState.confirmProgress(System.currentTimeMillis());
        membershipButton.setCancelProgress(uiState.confirmAction() == ModeRoomUiState.ConfirmAction.SWITCH_ROOM
                ? cancelProgress : -1f);
        int titleColor = withAlpha(0xFFFFFFFF, Math.max(85, (int) (255.0f * enterProgress)));

        int countWidth = GuiTextHelper.referenceWidth(font, roomCount);
        GuiTextHelper.drawReferenceScaledEllipsizedString(graphics, font, header, roomListX, headerY,
                roomListWidth - countWidth - scaled(6), 1.5f, titleColor, true);
        if (countWidth > 0) {
            GuiTextHelper.drawReferenceString(graphics, font, roomCount, roomListX + roomListWidth - countWidth,
                    headerY + scaled(4), withAlpha(0xFFD5DFDB, (int) (255 * enterProgress)), true);
        }

        if (listFocus.visible) {
            renderRoomListPanel(graphics, mc, mouseX, mouseY, enterProgress, cancelProgress);
        }
        refreshInfoContextTransition(false);
        if (!compact || detailsOpen) {
            if (displayedRoomKey() != null || actionController.hasRoomNotice() || actionController.hasConfirmPending()
                    || emptyCaption == null) {
                renderInfoPanel(graphics, mc, enterProgress);
            } else {
                LobbyCanvas.begin(graphics);
                emptyCaption.draw(graphics, (int) LobbyCanvas.toReference(rightPanelX + rightPanelWidth),
                        (int) LobbyCanvas.toReference(rightPanelY + rightPanelHeight));
                graphics.pose().popPose();
            }
        }

        super.render(graphics, mouseX, mouseY, partialTick);
        if (tooltipLines != null) {
            UiCanvas.of(graphics).renderTooltip(font, tooltipLines, tooltipPositioner, mouseX, mouseY);
            tooltipLines = null;
            tooltipPositioner = null;
        }
    }

    // Keep widget hover delays and keyboard positioning, then draw after all buttons.
    @Override
    public void setTooltipForNextRenderPass(List<FormattedCharSequence> lines, ClientTooltipPositioner positioner,
                                            boolean override) {
        if (tooltipLines == null || override) {
            tooltipLines = lines;
            tooltipPositioner = positioner;
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (subscribedLevel != minecraft.level || subscribedConnection != minecraft.getConnection()) subscribeLobby();
        if (subscribedConnection == null) return;
        actionController.tick();
        syncJoinedRoom(true);
        flushPendingRoomListUpdate(System.currentTimeMillis());
        refreshInfoContextTransition(false);
        updateButtonStates();
    }

    /**
     * 渲染房间列表面板
     */
    private void renderRoomListPanel(
            GuiGraphics graphics,
            Minecraft mc,
            int mouseX,
            int mouseY,
            float enterProgress,
            float cancelProgress) {
        roomListRenderResult = roomListRenderer.render(
                graphics,
                mc,
                roomListX,
                roomListY,
                roomListWidth,
                roomListHeight,
                scaled(BASE_ROOM_HEADER_HEIGHT),
                roomState.lobbySummaryState(),
                modeFilterGameType,
                roomState.selectedRoom(),
                ClientRoomViews.currentRoomKey(),
                roomListScrollOffset,
                roomEnteredAtMs,
                System.currentTimeMillis(),
                mouseX,
                mouseY,
                actionController.hasPendingAction(),
                actionController.isLeavePending(),
                actionController.pendingSwitchTargetRoom(),
                enterProgress,
                cancelProgress);
        roomListScrollOffset = roomListRenderResult.scrollOffset();
        roomListMaxScrollOffset = roomListRenderResult.maxScrollOffset();
        // The renderer paints the card action. Expose that same clipped rectangle to keyboard navigation.
        cardLeaveButton.visible = false;
        for (ModeRoomListRenderer.ActionHitbox hit : roomListRenderResult.actionHitboxes()) {
            if (hit.type() == ModeRoomListRenderer.ActionType.LEAVE) {
                cardLeaveButton.setX(hit.x());
                cardLeaveButton.setY(hit.y());
                cardLeaveButton.setWidth(hit.width());
                cardLeaveButton.setHeight(hit.height());
                cardLeaveButton.visible = true;
                break;
            }
        }
        if (getFocused() == cardLeaveButton && !cardLeaveButton.visible) setFocused(listFocus);
    }

    /**
     * 渲染右侧信息面板
     */
    private void renderInfoPanel(GuiGraphics graphics, Minecraft mc, float enterProgress) {
        infoMaxScrollOffset = infoPanel.render(
                graphics,
                mc,
                rightPanelX,
                rightPanelY,
                rightPanelWidth,
                rightPanelHeight,
                actionTopY,
                roomState.lobbySummaryState(),
                roomState.joinedRoomLiveState(),
                roomState.selectedRoomPreviewState(),
                roomState.joinedRoom(),
                roomState.selectedRoom(),
                actionController.hasConfirmPending(),
                actionController.confirmHintText(),
                actionController.confirmHintColor(),
                actionController.hasRoomNotice(),
                actionController.roomNoticeText(),
                actionController.roomNoticeColor(),
                enterProgress,
                infoContentFadeProgress(),
                infoScrollOffset);
        infoScrollOffset = clamp(infoScrollOffset, 0, infoMaxScrollOffset);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && listFocus.visible) {
            ModeRoomListRenderer.ActionHitbox actionHitbox = roomListRenderResult.actionAt(mouseX, mouseY);
            if (actionHitbox != null) {
                handleRoomActionClick(actionHitbox);
                return true;
            }
            String roomName = roomListRenderResult.roomAt(mouseX, mouseY);
            if (roomName != null) {
                LobbySounds.select();
                selectRoom(roomName);
                if (compact) {
                    openSelectedRoom();
                } else {
                    setFocused(listFocus);
                }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void handleRoomActionClick(ModeRoomListRenderer.ActionHitbox actionHitbox) {
        if (actionController.hasPendingAction() || !actionHitbox.appliesTo(ClientRoomViews.currentRoomKey())
                || !roomState.rooms().containsKey(actionHitbox.roomName())) {
            return;
        }
        roomListRenderer.pressAction(actionHitbox);
        playRoomActionSound(actionHitbox.type(), actionHitbox.roomName());
        if (actionHitbox.type() != ModeRoomListRenderer.ActionType.LEAVE || compact) {
            selectRoom(actionHitbox.roomName());
        }
        switch (actionHitbox.type()) {
            case JOIN -> actionController.joinSelectedRoom();
            case LEAVE -> actionController.leaveRoom();
            case SWITCH -> actionController.switchToRoom(actionHitbox.roomName());
        }
        if (compact && actionHitbox.type() != ModeRoomListRenderer.ActionType.LEAVE) {
            openSelectedRoom();
        }
    }

    private void playRoomActionSound(ModeRoomListRenderer.ActionType type, String room) {
        if (type == ModeRoomListRenderer.ActionType.JOIN) {
            LobbySounds.accept();
            return;
        }
        boolean cancel = type == ModeRoomListRenderer.ActionType.LEAVE
                ? actionController.isLeavePending() : room.equals(actionController.pendingSwitchTargetRoom());
        if (cancel) LobbySounds.back();
        else LobbySounds.select();
    }

    private void selectRoom(String roomKey) {
        if (!roomKey.equals(roomState.selectedRoom())) {
            actionController.selectRoom(roomKey);
            refreshInfoContextTransition(false);
        }
    }

    private void openSelectedRoom() {
        if (displayedRoomKey() == null && !roomListRenderResult.roomNames().isEmpty()) {
            selectRoom(roomListRenderResult.roomNames().get(0));
        }
        if (displayedRoomKey() == null) {
            return;
        }
        if (!compact && ClientRoomViews.current() == null) {
            actionController.joinSelectedRoom();
            return;
        }
        if (!compact && displayedRoomKey().equals(ClientRoomViews.currentRoomKey())) {
            actionController.leaveRoom();
            return;
        }
        detailsOpen = compact;
        updateButtonStates();
        focusDetailAction();
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) LobbySounds.back();
        if (listFocus.visible && (getFocused() == listFocus || getFocused() == null)
                && (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN)) {
            List<String> names = roomListRenderResult.roomNames();
            if (!names.isEmpty()) {
                int index = names.indexOf(roomState.selectedRoom());
                String roomKey = names.get(clamp(index + (key == GLFW.GLFW_KEY_DOWN ? 1 : -1), 0, names.size() - 1));
                setFocused(listFocus);
                selectRoom(roomKey);
                roomListScrollOffset = roomListRenderer.scrollToRoom(roomKey, roomListScrollOffset, roomListHeight);
                return true;
            }
        }
        if ((!compact || detailsOpen) && (key == GLFW.GLFW_KEY_PAGE_DOWN || key == GLFW.GLFW_KEY_PAGE_UP)) {
            int step = Math.max(scaled(20), actionTopY - rightPanelY - scaled(40));
            infoScrollOffset = clamp(infoScrollOffset + (key == GLFW.GLFW_KEY_PAGE_DOWN ? step : -step),
                    0, infoMaxScrollOffset);
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        int step = (int) Math.copySign(Math.ceil(Math.abs(delta) * scaled(24)), delta);
        if (listFocus.visible && mouseX >= roomListX && mouseX < roomListX + roomListWidth
                && mouseY >= roomListY && mouseY < roomListY + roomListHeight) {
            roomListScrollOffset = clamp(roomListScrollOffset - step, 0, roomListMaxScrollOffset);
            roomListRenderResult = ModeRoomListRenderer.RenderResult.empty();
            return true;
        }
        if ((!compact || detailsOpen) && mouseX >= rightPanelX && mouseX < rightPanelX + rightPanelWidth
                && mouseY >= rightPanelY && mouseY < actionTopY) {
            infoScrollOffset = clamp(infoScrollOffset - step, 0, infoMaxScrollOffset);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void renderBackground(@NotNull GuiGraphics graphics) {
        ModePreviewPanel.renderFullscreenBase(graphics, width, height, 1f);
        ModeDescriptor mode = backdropMode;
        if (modeFilterGameType == null) {
            ModeRoomData room = roomState.rooms().get(displayedRoomKey());
            if (room != null) {
                mode = GameModeRegistry.find(room.gameType).orElse(null);
            }
        }
        ModePreviewPanel.renderFullscreenModeLayer(graphics, width, height, mode, 1f);
        ModePreviewPanel.renderLobbyShade(graphics, width, height);
        UiCanvas.of(graphics).fill(0, 0, width, height, BACKGROUND_SCRIM);
    }

    /**
     * 更新房间列表
     */
    public void updateRoomList(long snapshotVersion, Map<String, ModeRoomData> rooms) {
        if (subscribedLevel == null || subscribedLevel != minecraft.level || subscribedConnection != minecraft.getConnection()) return;
        long now = System.currentTimeMillis();
        roomState.lobbySummaryState().queueSnapshot(rooms, snapshotVersion, now);
        if (roomState.rooms().isEmpty()) flushPendingRoomListUpdate(now);
    }

    private void flushPendingRoomListUpdate(long nowMs) {
        Set<String> previous = roomState.rooms().keySet();
        if (!actionController.flushPendingRoomList(nowMs)) return;
        roomState.sanitizeModeFilter();
        roomCount = Component.translatable("screen.codpattern.room.room_count", roomState.rooms().size());
        if (displayedRoomKey() == null) {
            if (!compact && !roomState.rooms().isEmpty()) {
                selectRoom(ModeRoomListRenderer.orderedRoomNames(roomState.rooms(), null).get(0));
            } else if (!actionController.hasRoomNotice()) {
                detailsOpen = false;
            }
        }
        updateButtonStates();

        long now = System.currentTimeMillis();
        for (String roomName : roomState.rooms().keySet()) {
            if (!previous.contains(roomName)) {
                roomEnteredAtMs.put(roomName, now);
            }
        }
        roomEnteredAtMs.keySet().retainAll(roomState.rooms().keySet());

        roomListRenderResult = ModeRoomListRenderer.RenderResult.empty();
    }

    /**
     * 更新当前房间的玩家列表
     */
    public void updatePlayerList(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        if (roomState.matchesModeFilter(roomKey)) actionController.updatePlayerList(roomKey, rosterVersion, teamPlayers);
        roomState.sanitizeModeFilter();
    }

    public void updatePlayerDelta(String roomKey, int rosterVersion) {
        if (roomState.matchesModeFilter(roomKey)) actionController.updatePlayerDelta(roomKey, rosterVersion);
        roomState.sanitizeModeFilter();
    }

    public void updatePreviewPlayerList(String roomKey, int rosterVersion, Map<String, List<PlayerInfo>> teamPlayers) {
        if (roomState.matchesModeFilter(roomKey)) {
            actionController.updatePreviewPlayerList(roomKey, rosterVersion, teamPlayers);
        }
    }

    /**
     * 设置已加入的房间
     */
    public void setJoinedRoom(String roomKey) {
        actionController.setJoinedRoom(roomKey);
        roomState.sanitizeModeFilter();
    }

    public void roomViewChanged(String roomKey) {
        actionController.roomViewChanged(roomKey);
        roomState.sanitizeModeFilter();
    }

    public void handleJoinResult(boolean success, String roomKey, String reasonCode, String reasonMessage) {
        actionController.handleJoinResult(success, roomKey, reasonCode, reasonMessage);
        roomState.sanitizeModeFilter();
    }

    public void handleLeaveResult(boolean success, String roomKey, String reasonCode, String reasonMessage) {
        actionController.handleLeaveResult(success, roomKey, reasonCode, reasonMessage);
        roomState.sanitizeModeFilter();
    }

    public boolean canDisplayTransfer(String target) {
        return roomState.matchesModeFilter(target);
    }

    public boolean isSwitchingRooms() {
        return actionController.pendingSwitchTargetRoom() != null || ClientRoomViews.transferSubmitted();
    }

    public void transferReady(UUID requestId, String target) {
        detailsOpen = compact;
        actionController.transferReady(requestId, target);
        refreshInfoContextTransition(false);
    }

    @Override
    public void onClose() {
        if (actionController.cancelConfirmation()) return;
        if (compact && detailsOpen) {
            detailsOpen = false;
            updateButtonStates();
            setFocused(listFocus);
            return;
        }
        if (this.minecraft != null && previousScreen != null) {
            this.minecraft.setScreen(previousScreen);
            return;
        }
        super.onClose();
    }

    private void subscribeLobby() {
        var connection = minecraft.getConnection();
        if (subscribedLevel != null && (subscribedLevel != minecraft.level || subscribedConnection != connection)) closeLobby();
        if (minecraft.level == null || connection == null || !connection.getConnection().isConnected()) return;
        subscribedLevel = minecraft.level;
        subscribedConnection = connection;
        syncJoinedRoom(false);
        actionController.requestRoomList();
    }

    private void closeLobby() {
        actionController.reset();
        if (subscribedConnection != null && subscribedConnection == minecraft.getConnection()
                && subscribedConnection.getConnection().isConnected()) {
            actionController.unsubscribeRoomList();
        }
        subscribedLevel = null;
        subscribedConnection = null;
        roomState.closeLobby();
        roomEnteredAtMs.clear();
        roomCount = Component.empty();
        roomListRenderer = new ModeRoomListRenderer();
        infoPanel = new ModeRoomInfoPanelRenderer();
        roomListRenderResult = ModeRoomListRenderer.RenderResult.empty();
    }

    @Override
    public void removed() {
        closeLobby();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void refreshInfoContextTransition(boolean force) {
        String currentKey = currentInfoContextKey();
        if (force || !currentKey.equals(infoContextKey)) {
            infoContextKey = currentKey;
            infoContentTransitionAtMs = System.currentTimeMillis();
            infoScrollOffset = 0;
            infoMaxScrollOffset = 0;
        }
    }

    private void syncJoinedRoom(boolean refreshExisting) {
        if (!roomState.syncJoinedRoom(refreshExisting)) return;
        ModeRoomClientPackets.requestRoomRosterResync();
        refreshInfoContextTransition(true);
    }

    private boolean matchesModeFilter(String roomKey, ModeRoomData roomData) {
        String roomGameType = roomData == null ? null : roomData.gameType;
        if (roomGameType == null || roomGameType.isBlank()) {
            try {
                roomGameType = RoomId.decode(roomKey).gameType();
            } catch (IllegalArgumentException ignored) {
                return false;
            }
        }
        return modeFilterGameType.equals(GameModeRegistry.canonicalize(roomGameType));
    }

    private String resolveRoomHeaderKey() {
        if (modeFilterGameType == null || modeFilterGameType.isBlank()) {
            return "screen.codpattern.room.header";
        }
        return GameModeRegistry.getOrDefault(modeFilterGameType).roomHeaderKey();
    }

    private String currentInfoContextKey() {
        String joined = roomState.joinedRoom();
        String selected = roomState.selectedRoom();
        if (joined != null && !joined.isBlank()
                && selected != null && !selected.isBlank()
                && !selected.equals(joined)) {
            return "J:" + joined + "|S:" + selected;
        }
        if (joined != null && !joined.isBlank()) {
            return "J:" + joined;
        }
        if (selected != null && !selected.isBlank()) {
            return "S:" + selected;
        }
        return "";
    }

    private float infoContentFadeProgress() {
        if (infoContentTransitionAtMs <= 0L) {
            return 1.0f;
        }
        long elapsed = System.currentTimeMillis() - infoContentTransitionAtMs;
        float raw = Math.min(1.0f, Math.max(0.0f, elapsed / (float) INFO_CONTENT_FADE_MS));
        return 1f - .5f * (1f - raw) * (1f - raw);
    }

    private float enterProgress() {
        if (openedAtMs <= 0L) {
            return 1.0f;
        }
        long elapsed = System.currentTimeMillis() - openedAtMs;
        float raw = Math.min(1.0f, Math.max(0.0f, elapsed / (float) ENTER_ANIMATION_MS));
        return 0.2f + (raw * 0.8f);
    }

    private static String normalizeModeFilter(String modeFilterGameType) {
        if (modeFilterGameType == null || modeFilterGameType.isBlank()) {
            return null;
        }
        String canonical = GameModeRegistry.canonicalize(modeFilterGameType);
        return canonical.isBlank() ? null : canonical;
    }

    private static int clamp(int value, int min, int max) {
        if (max < min) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static int withAlpha(int color, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (color & 0x00FFFFFF);
    }

    private static int scaled(int value) {
        return GuiTextHelper.referenceScaled(value);
    }

}
