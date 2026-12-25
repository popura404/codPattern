package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.Locale;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;

/** Overlay for browsing the catalog and the selected room's layers over the real level. */
final class DeploymentPanel {
    static final int LEFT = 196, TOP = 32, BOTTOM = 21, RIGHT = 202;
    private static final int LIST_TOP = 93, VISIBLE_MAPS = 5, ROW = 23;
    private final DeploymentWorkspace workspace;
    private final MapCatalogController catalog;
    private final DeploymentHud hud;
    private final Runnable close;
    private final EditBox search;
    private boolean maps = true, modes, objects, dirty = true;
    private int width, height, offset, pointOffset;

    DeploymentPanel(DeploymentWorkspace workspace, Font font, Runnable close) {
        this.workspace = workspace;
        this.catalog = workspace.catalog();
        this.close = close;
        hud = new DeploymentHud(font);
        search = new EditBox(font, 10, 66, LEFT - 20, 20, Component.literal(admin("search")));
        search.setMaxLength(100);
        search.setResponder(value -> {
            catalog.search(value);
            offset = 0;
            dirty = true;
        });
    }

    void resize(int width, int height) {
        this.width = width;
        this.height = height;
        dirty = true;
    }

    void changed() { dirty = true; }
    void tick() { search.tick(); }
    boolean typing() { return search.isFocused(); }
    boolean key(int key, int scanCode, int modifiers) {
        return typing() && search.keyPressed(key, scanCode, modifiers);
    }
    boolean character(char character, int modifiers) {
        return typing() && search.charTyped(character, modifiers);
    }

    boolean back() {
        if (typing()) search.setFocused(false);
        else if (modes) modes = false;
        else if (objects) objects = false;
        else return false;
        dirty = true;
        return true;
    }

    boolean click(double x, double y, int button) {
        if (dirty) build();
        if (maps && !modes && search.isMouseOver(x, y)) {
            search.setFocused(true);
            search.mouseClicked(x, y, button);
            return true;
        }
        search.setFocused(false);
        if (button != 0) return covers(x, y);
        boolean used = hud.click(x, y);
        dirty |= used;
        return used;
    }

    boolean covers(double x, double y) {
        return y < TOP || y >= height - BOTTOM || maps && x < LEFT || objects && x >= width - RIGHT;
    }

    boolean scroll(double x, double y, double delta) {
        int step = delta > 0 ? -1 : 1;
        if (maps && x < LEFT && y >= LIST_TOP && y < LIST_TOP + ROW * VISIBLE_MAPS) {
            offset += step;
        } else if (objects && x >= width - RIGHT && y > TOP) pointOffset += step;
        else return covers(x, y);
        dirty = true;
        return true;
    }

    void render(GuiGraphics graphics, int mx, int my, float partial) {
        if (dirty) build();
        hud.render(graphics, mx, my, width, height);
        if (maps && !modes) search.render(graphics, mx, my, partial);
    }

    private void build() {
        dirty = false;
        hud.clear();
        hud.panel(0, 0, width, TOP, BAR);
        hud.panel(9, 10, 4, 12, GOLD);
        hud.text(18, 10, 32, "CDP", GOLD);
        hud.button(48, 6, 80, t("maps"), maps, () -> maps = !maps);
        hud.button(135, 6, 68, admin("refresh"), false, workspace::refresh);
        String room = catalog.selected() == null ? admin("select") : catalog.selected().mapName() + "   ·   "
                + modeName(catalog.selected().gameType());
        hud.text(222, 10, width - 485, room, WHITE);
        hud.text(width - 252, 10, 70, t("readonly"), GOLD);
        hud.button(width - 184, 6, 115, t("objects", workspace.layer().size()), objects, () -> objects = !objects);
        hud.button(width - 62, 6, 54, admin("back"), false, close);
        if (maps) {
            hud.panel(0, TOP, LEFT, height - TOP - BOTTOM, PANEL);
            catalogPanel();
            if (workspace.snapshot() != null) options(workspace.snapshot());
        }
        if (objects) points();
        hud.panel(0, height - BOTTOM, width, BOTTOM, BAR);
        String status = status();
        if (catalog.partialErrors() > 0) status += "    ·    " + admin("partial", catalog.partialErrors());
        hud.text(10, height - 17, width - 20, status, workspace.error().isEmpty() ? MUTED : WARNING);
    }

    private void catalogPanel() {
        hud.button(10, 39, LEFT - 20, modeName(catalog.filter()) + "  ▾", modes, () -> {
            offset = 0;
            modes = !modes;
        });
        if (modes) hud.text(10, 70, LEFT - 20, admin("choose_mode"), GOLD);
        else search.setHint(Component.literal(admin("search")));
        int count = modes ? catalog.modes().size() + 1 : catalog.visible().size();
        offset = Mth.clamp(offset, 0, Math.max(0, count - VISIBLE_MAPS));
        if (count == 0) hud.text(10, LIST_TOP, LEFT - 20, admin(catalog.loadingList() ? "loading" : "empty"), MUTED);
        for (int i = offset; i < Math.min(offset + VISIBLE_MAPS, count); i++) {
            int y = LIST_TOP + (i - offset) * ROW;
            if (modes) {
                String id = i == 0 ? "" : catalog.modes().get(i - 1).id();
                hud.button(10, y, LEFT - 20, modeName(id), catalog.filter().equals(id), () -> {
                    offset = pointOffset = 0;
                    modes = false;
                    workspace.mode(id);
                });
            } else {
                var row = catalog.visible().get(i);
                var id = row.roomId();
                String label = id.mapName() + "    ·    " + (catalog.filter().isEmpty() ? modeName(id.gameType()) + " / " : "")
                        + admin("status." + row.status());
                hud.button(10, y, LEFT - 20, label, id.equals(catalog.selected()), () -> {
                    pointOffset = 0;
                    workspace.select(id);
                });
            }
        }
        if (count > VISIBLE_MAPS) {
            int range = VISIBLE_MAPS * ROW;
            int thumb = Math.max(8, range * VISIBLE_MAPS / count);
            hud.panel(LEFT - 6, LIST_TOP + offset * (range - thumb) / (count - VISIBLE_MAPS), 2, thumb, GOLD);
        }
        hud.panel(0, 214, LEFT, 1, TILE);
    }

    private void options(DeploymentSnapshot data) {
        hud.text(10, 223, LEFT - 20, t("options"), GOLD);
        if (data.dimension().isBlank()) {
            hud.text(10, 243, LEFT - 20, admin("map_unavailable"), WARNING);
            return;
        }
        hud.text(10, 243, LEFT - 20, data.dimension(), MUTED);
        var a = data.first();
        var b = data.second();
        hud.text(10, 258, LEFT - 20, "A   " + pos(a), WHITE);
        hud.text(10, 273, LEFT - 20, "B   " + pos(b), WHITE);
        hud.text(10, 288, LEFT - 20, admin("size", Math.abs(a.getX() - b.getX()) + 1,
                Math.abs(a.getY() - b.getY()) + 1, Math.abs(a.getZ() - b.getZ()) + 1), MUTED);
        hud.text(10, 303, LEFT - 20, data.endConfigured() ? t("configured") : admin("end_point_unset"), MUTED);
        if (data.teams().isEmpty()) return;
        String team = workspace.team();
        String teamKey = "screen.codpattern.room.team." + team;
        hud.button(10, 326, LEFT - 20, t("team", I18n.exists(teamKey) ? I18n.get(teamKey) : team) + "  ›", false, () -> {
            int index = data.teams().indexOf(team);
            if (index < 0) return;
            workspace.layer(data.teams().get((index + 1) % data.teams().size()), workspace.kind());
            pointOffset = 0;
        });
        var layers = DeploymentSchema.find(data.room().gameType()).orElseThrow().layers();
        for (int i = 0; i < layers.size(); i++) {
            var layer = layers.get(i);
            int column = (LEFT - 16) / layers.size();
            hud.button(10 + i * column, 352, column - 4, I18n.get(layer.displayNameKey()), workspace.kind() == layer.kind(),
                    () -> { workspace.layer(team, layer.kind()); pointOffset = 0; objects = true; });
        }
        hud.button(10, 379, LEFT - 20, t("objects", workspace.layer().size()), objects, () -> objects = !objects);
        var point = workspace.selected();
        if (point != null) {
            hud.text(10, 412, LEFT - 20, point.dimension(), MUTED);
            hud.text(10, 430, LEFT - 20, pos(point.pos()), WHITE);
            hud.text(10, 448, LEFT - 20, t("orientation", angle(point.yaw()), angle(point.pitch())), BLUE);
        }
    }

    private void points() {
        int x = width - RIGHT;
        hud.panel(x, TOP, RIGHT, height - TOP - BOTTOM, PANEL);
        var points = workspace.layer();
        hud.text(x + 10, 42, RIGHT - 20, t("objects", points.size()), GOLD);
        if (points.isEmpty()) hud.text(x + 10, 66, RIGHT - 20, t("empty"), MUTED);
        int visible = Math.max(1, (height - BOTTOM - 66) / ROW);
        pointOffset = Mth.clamp(pointOffset, 0, Math.max(0, points.size() - visible));
        for (int i = pointOffset; i < Math.min(pointOffset + visible, points.size()); i++) {
            var p = points.get(i);
            String label = "#" + (i + 1) + "    " + pos(p.pos()) + "    " + angle(p.yaw()) + "°";
            hud.button(x + 10, 66 + (i - pointOffset) * ROW, RIGHT - 20, label, p.equals(workspace.selected()),
                    () -> { workspace.selectPoint(p); maps = true; });
        }
    }

    private String status() {
        if (workspace.loading()) return admin("loading");
        if (!workspace.error().isEmpty()) return t(workspace.error());
        var data = workspace.snapshot();
        if (data == null) return admin(catalog.selected() == null && "ready".equals(catalog.statusKey())
                ? "select" : catalog.statusKey());
        if (!data.blocked().isEmpty()) {
            String key = "screen.codpattern.map_admin.disabled." + data.blocked();
            return I18n.exists(key) ? I18n.get(key) : t(data.blocked());
        }
        return t("status", data.points().size(), data.revision().substring(0, Math.min(12, data.revision().length())));
    }

    private String modeName(String id) {
        if (id.isEmpty()) return admin("all_modes");
        for (var mode : catalog.modes())
            if (id.equals(mode.id()) && I18n.exists(mode.displayNameKey())) return I18n.get(mode.displayNameKey());
        return id;
    }

    private static String pos(BlockPos p) { return p.getX() + "   " + p.getY() + "   " + p.getZ(); }
    private static String angle(float yaw) { return String.format(Locale.ROOT, "%.1f", yaw); }
}
