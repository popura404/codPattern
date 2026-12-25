package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.management.MapNameValidation;
import com.cdp.codpattern.client.gui.CodTheme;
import com.cdp.codpattern.client.gui.map.admin.MapAdminController;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.map.shared.MapSelectionModel;
import com.cdp.codpattern.network.map.MapAdminData;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation.*;

/** Administrator view of registered maps. All reads and mutations go through the server. */
public final class MapManagementScreen extends Screen {
    private static final String KEY = "screen.codpattern.map_admin.";
    private static final int MARGIN = 10;
    private static final int PANEL_TOP = 57;
    private static final int ROW_HEIGHT = 31;
    private static final int INFO_LINE_HEIGHT = 15;
    private static final int NAME_HINT_TOP = PANEL_TOP + 74;
    private static final int DETAIL_TOP = PANEL_TOP + 90;

    private static java.lang.ref.WeakReference<MapManagementScreen> current = new java.lang.ref.WeakReference<>(null);
    private Screen confirmation;
    private final Screen previous;
    private final MapAdminController admin = new MapAdminController(MapSelectionModel.current(), ModNetworkChannel::sendToServer);
    private final MapCatalogController catalog = admin.catalog();
    private int listScroll;
    private int detailScroll;
    private boolean initialized;

    private EditBox nameField;
    private Button modeButton;
    private Button refreshButton;
    private Button saveButton;
    private Button deleteButton;
    private Button endButton;
    private Button teleportButton;
    private Button globalSettingsButton;
    private int leftX;
    private int leftWidth;
    private int rightX;
    private int rightWidth;
    private int panelBottom;

    public MapManagementScreen(Screen previous) {
        super(Component.translatable(KEY + "title"));
        this.previous = previous;
        current = new java.lang.ref.WeakReference<>(this);
    }

    public static void receive(MapAdminResponsePacket response) {
        EndTeleportScreen.receive(response);
        MapManagementScreen owner = current.get();
        Screen visible = Minecraft.getInstance().screen;
        if (owner != null && (visible == owner || (owner.confirmation != null && visible == owner.confirmation)))
            owner.accept(response);
    }

    @Override
    protected void init() {
        leftX = MARGIN;
        leftWidth = Math.max(108, Math.min(215, (width - MARGIN * 3) / 3));
        rightX = leftX + leftWidth + MARGIN;
        rightWidth = Math.max(100, width - rightX - MARGIN);
        panelBottom = Math.max(PANEL_TOP + 95, height - MARGIN);

        modeButton = addRenderableWidget(Button.builder(Component.empty(), button -> guardDraft(this::cycleMode))
                .bounds(leftX, 29, Math.min(165, leftWidth), 20).build());
        refreshButton = addRenderableWidget(Button.builder(Component.translatable(KEY + "refresh"),
                button -> guardDraft(this::refresh))
                .bounds(rightX, 29, Math.min(78, rightWidth / 2), 20).build());
        addRenderableWidget(Button.builder(Component.translatable(KEY + "back"), button -> onClose())
                .bounds(width - MARGIN - 61, 5, 61, 20).build());

        globalSettingsButton = addRenderableWidget(Button.builder(Component.translatable("screen.codpattern.end_teleport.global_title"),
                button -> guardDraft(() -> Minecraft.getInstance().setScreen(new EndTeleportScreen(this, null))))
                .bounds(rightX + Math.min(78, rightWidth / 2) + 4, 29, Math.max(40, rightWidth - Math.min(78, rightWidth / 2) - 4), 20).build());
        int tabWidth = (rightWidth - 20) / 2;
        var basicTab = addRenderableWidget(Button.builder(Component.translatable("screen.codpattern.end_teleport.basic_tab"), button -> {})
                .bounds(rightX + 8, PANEL_TOP + 4, tabWidth, 20).build());
        basicTab.active = false;
        teleportButton = addRenderableWidget(Button.builder(Component.translatable("screen.codpattern.end_teleport.map_tab"),
                button -> guardDraft(() -> Minecraft.getInstance().setScreen(new EndTeleportScreen(this, catalog.selected()))))
                .bounds(rightX + 12 + tabWidth, PANEL_TOP + 4, tabWidth, 20).build());
        nameField = new EditBox(font, rightX + 8, PANEL_TOP + 52,
                Math.max(80, rightWidth - 16), 18, Component.translatable(KEY + "name"));
        nameField.setMaxLength(100);
        nameField.setValue(admin.name());
        nameField.setResponder(value -> {
            admin.editName(value);
            updateButtons();
        });
        addRenderableWidget(nameField);

        int gap = 4;
        int actionWidth = Math.max(31, (rightWidth - 16 - gap * 2) / 3);
        int actionY = panelBottom - 25;
        saveButton = addRenderableWidget(Button.builder(Component.translatable(KEY + "save"),
                button -> { if (admin.deleting()) prompt(DELETE_RETRY); else { admin.rename(); sync(); } }).bounds(rightX + 8, actionY, actionWidth, 20).build());
        deleteButton = addRenderableWidget(Button.builder(Component.translatable(KEY + "delete"),
                button -> prompt(admin.deleting() ? DELETE_CANCEL : DELETE)).bounds(rightX + 8 + actionWidth + gap, actionY, actionWidth, 20).build());
        endButton = addRenderableWidget(Button.builder(Component.translatable(KEY + "force_end"),
                button -> prompt(FORCE_END)).bounds(rightX + 8 + (actionWidth + gap) * 2,
                actionY, actionWidth, 20).build());
        updateFilterButton();
        updateButtons();
        if (!initialized) {
            initialized = true;
            refresh();
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (nameField != null) nameField.tick();
        if (admin.tick()) sync();
    }

    @Override
    public void render(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, CodTheme.BG_BOTTOM);
        graphics.drawString(font, title, MARGIN, 9, CodTheme.TEXT_PRIMARY, false);
        graphics.fill(leftX, PANEL_TOP, leftX + leftWidth, panelBottom, CodTheme.PANEL_BG);
        graphics.fill(rightX, PANEL_TOP, rightX + rightWidth, panelBottom, CodTheme.PANEL_BG);
        graphics.fill(leftX, PANEL_TOP, leftX + leftWidth, PANEL_TOP + 1, CodTheme.HOVER_BORDER_SEMI);
        graphics.fill(rightX, PANEL_TOP, rightX + rightWidth, PANEL_TOP + 1, CodTheme.HOVER_BORDER_SEMI);

        Component banner = admin.actionResult().isEmpty()
                ? Component.translatable(KEY + admin.statusKey())
                : Component.translatable(KEY + "result." + admin.actionResult().toLowerCase(Locale.ROOT));
        graphics.drawString(font, font.plainSubstrByWidth(banner.getString(), Math.max(70, width - 24)),
                MARGIN, 47, admin.statusKey().equals("denied") ? CodTheme.TEXT_DANGER : CodTheme.TEXT_SECONDARY, false);
        drawList(graphics, mouseX, mouseY);
        drawDetails(graphics, mouseX, mouseY);
        super.render(graphics, mouseX, mouseY, partialTick);
        drawTooltips(graphics, mouseX, mouseY);
    }

    private void drawList(GuiGraphics graphics, int mouseX, int mouseY) {
        int top = PANEL_TOP + 8;
        int bottom = panelBottom - 7;
        List<MapAdminData.MapRow> visible = catalog.visible();
        if (catalog.loadingList() && catalog.maps().isEmpty()) {
            graphics.drawString(font, Component.translatable(KEY + "loading"), leftX + 7, top,
                    CodTheme.TEXT_SECONDARY, false);
            return;
        }
        if (visible.isEmpty()) {
            graphics.drawString(font, Component.translatable(KEY + "empty"), leftX + 7, top,
                    CodTheme.TEXT_SECONDARY, false);
            return;
        }
        int rows = Math.max(1, (bottom - top) / ROW_HEIGHT);
        listScroll = Math.max(0, Math.min(listScroll, Math.max(0, visible.size() - rows)));
        graphics.enableScissor(leftX + 2, top, leftX + leftWidth - 2, bottom);
        for (int i = listScroll; i < Math.min(visible.size(), listScroll + rows); i++) {
            MapAdminData.MapRow row = visible.get(i);
            int y = top + (i - listScroll) * ROW_HEIGHT;
            boolean chosen = row.roomId().equals(catalog.selected());
            boolean hovered = mouseX >= leftX + 4 && mouseX < leftX + leftWidth - 4
                    && mouseY >= y && mouseY < y + ROW_HEIGHT;
            if (chosen || hovered) {
                graphics.fill(leftX + 3, y, leftX + leftWidth - 3, y + ROW_HEIGHT - 2,
                        chosen ? 0x80384824 : 0x50404540);
            }
            String name = row.roomId().mapName();
            graphics.drawString(font, font.plainSubstrByWidth(name, leftWidth - 14), leftX + 7, y + 3,
                    chosen ? CodTheme.SELECTED_TEXT : CodTheme.TEXT_PRIMARY, false);
            String secondary = modeName(row.modeNameKey(), row.roomId().gameType()) + " · " +
                    Component.translatable(KEY + "status." + row.status()).getString();
            graphics.drawString(font, font.plainSubstrByWidth(secondary, leftWidth - 14), leftX + 7, y + 16,
                    CodTheme.TEXT_SECONDARY, false);
        }
        graphics.disableScissor();
    }

    private void drawDetails(GuiGraphics graphics, int mouseX, int mouseY) {
        int textX = rightX + 8;
        graphics.drawString(font, Component.translatable(KEY + "name"), textX, PANEL_TOP + 33,
                CodTheme.TEXT_SECONDARY, false);
        Component hint = nameHint();
        if (hint != null) {
            int color = admin.validation().status() == MapNameValidation.Status.UNCHANGED
                    ? CodTheme.TEXT_SECONDARY : CodTheme.TEXT_DANGER;
            graphics.drawString(font, font.plainSubstrByWidth(hint.getString(), rightWidth - 16),
                    textX, NAME_HINT_TOP, color, false);
        }
        int contentTop = DETAIL_TOP;
        int contentBottom = panelBottom - 31;
        graphics.enableScissor(rightX + 4, contentTop, rightX + rightWidth - 4, contentBottom);
        if (catalog.selected() == null) {
            graphics.drawString(font, Component.translatable(KEY + "select"), textX, contentTop + 3,
                    CodTheme.TEXT_SECONDARY, false);
        } else if (catalog.loadingDetail() || catalog.detail() == null || !catalog.detail().summary().roomId().equals(catalog.selected())) {
            graphics.drawString(font, Component.translatable(KEY + "loading_detail"), textX, contentTop + 3,
                    CodTheme.TEXT_SECONDARY, false);
        } else {
            List<Component> lines = detailLines();
            int maxScroll = Math.max(0, lines.size() - Math.max(1, (contentBottom - contentTop) / INFO_LINE_HEIGHT));
            detailScroll = Math.max(0, Math.min(detailScroll, maxScroll));
            for (int i = detailScroll; i < lines.size(); i++) {
                int y = contentTop + (i - detailScroll) * INFO_LINE_HEIGHT;
                if (y >= contentBottom) break;
                graphics.drawString(font, font.plainSubstrByWidth(lines.get(i).getString(), rightWidth - 16),
                        textX, y + 2, CodTheme.TEXT_PRIMARY, false);
            }
        }
        graphics.disableScissor();
    }

    private List<Component> detailLines() {
        List<Component> lines = new ArrayList<>();
        MapAdminData.MapRow row = catalog.detail().summary();
        lines.add(Component.translatable(KEY + "mode", modeName(row.modeNameKey(), row.roomId().gameType())));
        if (catalog.detail().revision().isEmpty() && admin.deleting()) {
            lines.add(Component.translatable(KEY + "map_unavailable"));
        } else {
        lines.add(Component.translatable(KEY + "dimension", catalog.detail().dimensionId()));
        lines.add(Component.translatable(KEY + "lifecycle", Component.translatable(catalog.detail().lifecycleStateKey())));
        lines.add(Component.translatable(KEY + "status", Component.translatable(KEY + "status." + row.status())));
        lines.add(Component.translatable(KEY + "first_corner", pos(catalog.detail().pos1())));
        lines.add(Component.translatable(KEY + "second_corner", pos(catalog.detail().pos2())));
        lines.add(Component.translatable(KEY + "size", catalog.detail().sizeX(), catalog.detail().sizeY(), catalog.detail().sizeZ()));
        if (!catalog.detail().endPointSupported()) {
            lines.add(Component.translatable(KEY + "end_point_unsupported"));
        } else if (catalog.detail().endPoint().isEmpty()) {
            lines.add(Component.translatable(KEY + "end_point_unset"));
        } else {
            var point = catalog.detail().endPoint().get();
            lines.add(Component.translatable(KEY + "end_point", pos(point.position())));
            lines.add(Component.translatable(KEY + "end_dimension", point.dimensionId()));
            lines.add(Component.translatable(KEY + "end_orientation", point.yaw(), point.pitch()));
        }
        }
        if (admin.recovery() != null) {
            lines.add(Component.translatable(KEY + "pending_counts", admin.recovery().online(), admin.recovery().offline(), admin.recovery().entities()));
        }
        if (admin.deletion() != null) {
            lines.add(Component.translatable(KEY + "deletion_counts", admin.deletion().members() - admin.deletion().spectators(), admin.deletion().spectators()));
            if (admin.deleting()) {
                lines.add(Component.translatable(KEY + "deletion." + admin.deletion().stage().name()));
                lines.add(Component.translatable(KEY + "deletion_reason." + (admin.deletion().reason().isEmpty() ? "none" : admin.deletion().reason())));
                lines.add(Component.translatable(KEY + "pending_counts", admin.deletion().onlinePending(), admin.deletion().offlinePending(), admin.deletion().entitiesPending()));
                lines.add(Component.literal(admin.deletion().id().toString()));
            }
        }
        if (catalog.partialErrors() > 0) lines.add(Component.translatable(KEY + "partial", catalog.partialErrors()));
        return lines;
    }

    private void drawTooltips(GuiGraphics graphics, int mouseX, int mouseY) {
        Component hint = nameHint();
        if (hint != null && mouseX >= rightX + 8 && mouseX < rightX + rightWidth - 8
                && mouseY >= NAME_HINT_TOP && mouseY < NAME_HINT_TOP + 12
                && font.width(hint) > rightWidth - 16) {
            graphics.renderTooltip(font, font.split(hint, Math.max(100, width - 24)), mouseX, mouseY);
        }
        int contentTop = DETAIL_TOP;
        if (catalog.detail() != null && !catalog.loadingDetail() && mouseX >= rightX + 4 && mouseX < rightX + rightWidth - 4
                && mouseY >= contentTop && mouseY < panelBottom - 31) {
            var lines = detailLines();
            int index = detailScroll + (mouseY - contentTop) / INFO_LINE_HEIGHT;
            if (index >= 0 && index < lines.size() && font.width(lines.get(index)) > rightWidth - 16)
                graphics.renderTooltip(font, font.split(lines.get(index), Math.max(100, width - 24)), mouseX, mouseY);
        }
        int top = PANEL_TOP + 8;
        if (mouseX >= leftX && mouseX < leftX + leftWidth && mouseY >= top && mouseY < panelBottom - 7) {
            int rowIndex = listScroll + (mouseY - top) / ROW_HEIGHT;
            List<MapAdminData.MapRow> rows = catalog.visible();
            int visibleRows = Math.max(1, (panelBottom - 7 - top) / ROW_HEIGHT);
            if (rowIndex >= listScroll && rowIndex < listScroll + visibleRows && rowIndex < rows.size()) {
                var row = rows.get(rowIndex);
                if (font.width(row.roomId().mapName()) > leftWidth - 14) {
                    graphics.renderTooltip(font, Component.literal(row.roomId().mapName()), mouseX, mouseY);
                }
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int top = PANEL_TOP + 8;
        if (button == 0 && mouseX >= leftX && mouseX < leftX + leftWidth
                && mouseY >= top && mouseY < panelBottom - 7) {
            if (admin.busy() || catalog.loadingList()) return true;
            int index = listScroll + (int) (mouseY - top) / ROW_HEIGHT;
            List<MapAdminData.MapRow> rows = catalog.visible();
            int visibleRows = Math.max(1, (panelBottom - 7 - top) / ROW_HEIGHT);
            if (index >= listScroll && index < listScroll + visibleRows && index < rows.size()) {
                RoomId target = rows.get(index).roomId();
                if (!target.equals(catalog.selected())) guardDraft(() -> { admin.select(target); sync(); });
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX >= leftX && mouseX < leftX + leftWidth && mouseY >= PANEL_TOP) {
            listScroll = Math.max(0, listScroll - (delta > 0 ? 1 : -1));
            return true;
        }
        if (mouseX >= rightX && mouseX < rightX + rightWidth && mouseY >= PANEL_TOP) {
            detailScroll = Math.max(0, detailScroll - (delta > 0 ? 1 : -1));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        guardDraft(() -> Minecraft.getInstance().setScreen(previous));
    }

    public void accept(MapAdminResponsePacket response) {
        if (admin.accept(response)) sync();
    }

    public void refreshAfterTeleportEdit() {
        if (catalog.selected() != null) catalog.detailRequest();
        sync();
    }

    private void refresh() {
        admin.refresh();
        sync();
    }

    private void sync() {
        if (nameField == null) return;
        if (!nameField.getValue().equals(admin.name())) nameField.setValue(admin.name());
        if (catalog.loadingDetail()) detailScroll = 0;
        updateFilterButton();
        updateButtons();
    }

    private void prompt(MapAdminRequestPacket.Operation operation) {
        if (!admin.prepare(operation)) return;
        var intent = admin.confirmation();
        var preview = intent.preview();
        var target = intent.room();
        String mode = modeName(catalog.detail().summary().modeNameKey(), target.gameType());
        String heading = switch (operation) {
            case FORCE_END -> "confirm_end_title";
            case DELETE_CANCEL -> "cancel_deletion";
            default -> "confirm_delete_title";
        };
        Component message = switch (operation) {
            case FORCE_END -> Component.translatable(KEY + "confirm_end", target.mapName(), mode);
            case DELETE_CANCEL -> Component.translatable(KEY + "confirm_cancel_deletion");
            default -> Component.translatable(KEY + "confirm_delete_occupied", target.mapName(), mode,
                    preview == null ? 0 : preview.members() - preview.spectators(),
                    preview == null ? 0 : preview.spectators(),
                    preview == null ? 0 : preview.onlinePending() + preview.offlinePending());
        };
        confirm(Component.translatable(KEY + heading), message, approved -> {
            admin.confirm(approved);
            sync();
        });
    }

    private void cycleMode() {
        int current = -1;
        var modes = catalog.modes();
        for (int i = 0; i < modes.size(); i++) if (modes.get(i).id().equals(catalog.filter())) current = i;
        int next = current + 1;
        admin.mode(next >= modes.size() ? "" : modes.get(next).id());
        listScroll = 0;
        sync();
    }

    private void guardDraft(Runnable action) {
        if (!admin.dirtyName()) { action.run(); return; }
        confirm(Component.translatable(KEY + "discard_title"),
                Component.translatable(KEY + "discard_message"), approved -> {
                    if (!approved) return;
                    admin.discardName();
                    sync();
                    action.run();
                });
    }

    private void confirm(Component heading, Component message, java.util.function.Consumer<Boolean> action) {
        confirmation = new ConfirmScreen(approved -> {
            Minecraft.getInstance().setScreen(this);
            confirmation = null;
            action.accept(approved);
        }, heading, message, Component.translatable(KEY + "confirm"),
                Component.translatable(KEY + "cancel"));
        Minecraft.getInstance().setScreen(confirmation);
    }

    private void updateFilterButton() {
        if (modeButton == null) return;
        String name = catalog.filter().isEmpty() ? Component.translatable(KEY + "all_modes").getString()
                : catalog.modes().stream().filter(mode -> mode.id().equals(catalog.filter())).findFirst()
                .map(mode -> modeName(mode.displayNameKey(), mode.id())).orElse(catalog.filter());
        modeButton.setMessage(Component.literal(font.plainSubstrByWidth(name, modeButton.getWidth() - 12)));
        modeButton.setTooltip(Tooltip.create(Component.literal(name)));
    }

    private void updateButtons() {
        if (nameField == null || saveButton == null) return;
        boolean ready = admin.ready();
        boolean deleting = admin.deleting();
        nameField.setEditable(ready && !deleting && catalog.detail().summary().canRename());
        saveButton.setMessage(Component.translatable(KEY + (deleting ? "retry_deletion" : "save")));
        deleteButton.setMessage(Component.translatable(KEY + (deleting ? "cancel_deletion" : "delete")));
        saveButton.active = admin.can(deleting ? DELETE_RETRY : RENAME);
        deleteButton.active = admin.can(deleting ? DELETE_CANCEL : DELETE);
        endButton.active = admin.can(FORCE_END);
        endButton.setTooltip(catalog.detail() != null && catalog.detail().summary().disabledReason().equals("management_pending")
                ? Tooltip.create(Component.translatable(KEY + "disabled.management_pending")) : null);
        teleportButton.active = ready && !deleting && !catalog.detail().revision().isEmpty();
        globalSettingsButton.active = !admin.busy() && !catalog.loadingList();
        modeButton.active = !admin.busy() && !catalog.loadingList();
        refreshButton.active = !admin.busy() && !catalog.loadingList();
        endButton.setMessage(Component.translatable(KEY + (admin.recovery() == null ? "force_end" : "retry_end")));
        String disabled = catalog.detail() == null ? "loading_detail" : catalog.detail().summary().disabledReason();
        saveButton.setTooltip(null);
        deleteButton.setTooltip(null);
        if (!disabled.isEmpty() && !deleting) {
            Component tip = Component.translatable(KEY + "disabled." + disabled);
            saveButton.setTooltip(Tooltip.create(tip));
            if (!deleteButton.active) deleteButton.setTooltip(Tooltip.create(tip));
        } else if (nameHint() != null) {
            saveButton.setTooltip(Tooltip.create(nameHint()));
        }
    }

    private Component nameHint() {
        if (catalog.selected() == null || catalog.loadingList() || catalog.loadingDetail() || catalog.detail() == null) return null;
        var validation = admin.validation();
        return validation.valid() ? null
                : Component.translatable(KEY + "name_hint." + validation.status().name().toLowerCase(Locale.ROOT));
    }

    private static String pos(BlockPos point) {
        return point.getX() + ", " + point.getY() + ", " + point.getZ();
    }

    private static String modeName(String key, String fallback) {
        if (key == null || key.isBlank()) return fallback;
        String rendered = Component.translatable(key).getString();
        return rendered.equals(key) ? fallback : rendered;
    }
}
