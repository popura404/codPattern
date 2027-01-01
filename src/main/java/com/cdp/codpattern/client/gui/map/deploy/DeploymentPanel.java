package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentSchema.Action;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProblem;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.input.MapToolKeyMappings;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;
import java.util.List;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.*;
import static com.cdp.codpattern.client.gui.map.deploy.DeploymentReview.Page.*;

/** The dock rectangles also define the camera's projection and input bounds. */
final class DeploymentPanel {
    private static final int TOP = 32, BOTTOM = 21, ROW = 23;
    private static final int LIST_TOP = 93, VISIBLE_MAPS = 12, MENU_WIDTH = 252;
    private enum Menu { MAPS, EDIT, VIEW, WINDOW, CONTENT, HELP, CREATE, DISCARD, EXIT, NAVIGATE }
    private Runnable creationNavigation;
    private int contentOffset;
    private final DeploymentWorkspace workspace;
    private final DeploymentViewport viewport;
    private final MapCatalogController catalog;
    private final DeploymentHud hud;
    private final Font font;
    private final Runnable close;
    private final EditModel search;
    private final AreaForm form;
    private final DeploymentReview review;
    private final PointOptions pointOptions;
    private final ElementOptions elementOptions;
    private ElementDraft elements;
    private List<DeploymentProblem> displayedProblems;
    private boolean supported;
    private long elementVersion;
    private String elementLayer, elementScope, selectedId;
    private DeploymentSnapshot displayed;
    private String displayedTeam;
    private SpawnPointKind displayedKind;
    private final DeploymentNavigator navigator = new DeploymentNavigator();
    private Menu menu;
    private boolean modes, objects, swapped, hidden, tools = true, navigation = true, dirty = true;
    private int width, height, offset, pointOffset, resize;
    private int creationOffset;
    private int toolsWidth = 196, objectsWidth = 202, left, right;
    private int activeMode;
    private String activeTool;
    private DeploymentSnapshot.Point selected;
    private int coordinateX, coordinateY, coordinateZ, speed;
    private String coordinates;

    DeploymentPanel(DeploymentWorkspace workspace, DeploymentViewport viewport, Font font, Runnable close) {
        this.workspace = workspace;
        this.viewport = viewport;
        this.catalog = workspace.catalog();
        this.font = font;
        this.close = close;
        form = new AreaForm(workspace);
        hud = new DeploymentHud();
        review = new DeploymentReview(workspace, viewport, hud);
        pointOptions = new PointOptions(workspace, viewport, review, hud);
        elementOptions = new ElementOptions(workspace, viewport, review, hud);
        review.onProblem((id, field) -> {
            var current = workspace.elements();
            if (current == null) return;
            current.select(id);
            if (current.selected() == null) return;
            elementOptions.reveal(field);
            tools = true;
            layout();
            if (current.selected().anchors().containsKey(field)) viewport.anchor(field);
            viewport.focus();
        });
        search = new EditModel(FieldId.SEARCH, 100, value -> {
            catalog.search(value);
            offset = 0;
            dirty = true;
        });
    }

    void resize(int width, int height) {
        this.width = width;
        this.height = height;
        layout();
    }

    private void layout() {
        int a = tools && !hidden ? toolsWidth : 0;
        int b = objects && !hidden ? objectsWidth : 0;
        left = swapped ? b : a;
        right = width - (swapped ? a : b);
        viewport.cancel();
        viewport.resize(left, hidden ? 0 : TOP, right - left, hidden ? height : height - TOP - BOTTOM, width, height);
        navigator.anchor(right, TOP);
        dirty = true;
    }

    void toggle() {
        if (review.active() || workspace.writing()) return;
        dismiss();
        hidden = !hidden;
        layout();
    }
    void changed() { dirty = true; coordinates = null; hud.invalidate(); }
    void tick() {
        dirty |= review.tick();
        if (!hidden && navigation) navigator.tick(Minecraft.getInstance().level, viewport.position());
    }
    void close() { elementOptions.hide(); review.dismiss(); navigator.close(); }
    boolean typing() { return search.focused() || form.typing() || pointOptions.typing() || elementOptions.typing(); }
    boolean capturing() { return review.active() || menu != null || resize != 0 || typing(); }
    boolean commitKey(int key) {
        boolean enter = key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER;
        if (elementOptions.typing() && (enter || key == GLFW.GLFW_KEY_TAB)) elementOptions.commit();
        else if (pointOptions.typing() && enter) pointOptions.commit();
        else return key == GLFW.GLFW_KEY_TAB;
        dirty = true;
        return true;
    }
    void accept(Input input) {
        if (hidden || workspace.writing()) return;
        if (dirty || form.changed() || displayed != workspace.snapshot() || selected != workspace.selected()
                || changedElements()) build();
        if (input instanceof Click click && typing()) {
            if (!hud.current(click)) return;
            dirty = true;
            if (!elementOptions.commit() || !pointOptions.commit()) return;
            form.blur();
            search.focus(false);
        }
        if (hud.accept(input)) dirty = true;
    }
    private void dismiss() {
        creationNavigation = null;
        search.focus(false);
        form.blur();
        pointOptions.blur();
        elementOptions.blur();
        review.dismiss();
        modes = false;
        menu = null;
        dirty = true;
    }

    boolean back() {
        if (workspace.writing()) return true;
        if (review.active()) review.dismiss();
        else if (elementOptions.typing()) elementOptions.blur();
        else if (pointOptions.typing()) pointOptions.blur();
        else if (form.typing()) form.blur();
        else if (search.focused()) search.focus(false);
        else if (modes) modes = false;
        else if (menu != null) dismiss();
        else if (resize != 0) cancel();
        else return false;
        dirty = true;
        return true;
    }

    private int toolsX() { return swapped ? width - toolsWidth : 0; }
    private int objectsX() { return swapped ? 0 : width - objectsWidth; }
    private int edge(double x, double y) {
        if (y < TOP || y >= height - BOTTOM) return 0;
        if (left > 0 && Math.abs(x - left) <= 3) return -1;
        if (right < width && Math.abs(x - right) <= 3) return 1;
        return 0;
    }

    boolean drag(double x) {
        if (resize == 0) return false;
        int size = Mth.clamp((int) (resize < 0 ? x : width - x), 184, 300);
        if ((resize < 0) != swapped) toolsWidth = size;
        else objectsWidth = size;
        layout();
        return true;
    }
    void cancel() { resize = 0; }

    boolean click(double x, double y, int button) {
        if (workspace.writing()) return true;
        if (hidden) return false;
        // A click may commit a field and invoke a panel button, but must never also use the world tool.
        boolean editing = typing();
        boolean modal = review.active();
        if (dirty || form.changed() || displayed != workspace.snapshot() || selected != workspace.selected() || changedElements()) build();
        if (modal && !review.active()) return true;
        if (review.active()) return true;
        if (elementOptions.typing()) {
            dirty = true;
            if (elementOptions.click(x, y, button)) return true;
            build();
        }
        if (pointOptions.typing()) dirty = true;
        if (menu == null && tools && pointOptions.click(x, y, button)) return true;
        if (menu == null && tools && form.click(x, y, button)) return true;
        if (menu == Menu.MAPS && !modes && search.contains(x, y)) {
            search.focus(true);
            return true;
        }
        search.focus(false);
        if (menu != null) {
            if (button != 0 || !hud.covers(x, y)) dismiss();
            return true;
        }
        if (button != 0) return editing || covers(x, y);
        if ((resize = edge(x, y)) != 0) return true;
        if (navigation && navigator.hit(x, y)) {
            navigator.locate(viewport, x, y);
            return true;
        }
        return editing || covers(x, y) || hud.covers(x, y);
    }

    boolean covers(double x, double y) {
        if (hidden) return false;
        int center = (left + right) / 2;
        return capturing() || y < TOP || y >= height - BOTTOM || x < left || x >= right || edge(x, y) != 0
                || navigation && navigator.hit(x, y)
                || Math.abs(x - center) < 128 && y >= height - BOTTOM - 34;
    }

    boolean scroll(double x, double y, double delta) {
        int step = delta > 0 ? -1 : 1;
        if (elements != null && menu == null) {
            if (Screen.hasControlDown()) step *= 128;
            else if (Screen.hasShiftDown()) step *= 8;
        }
        if (review.active()) review.scroll(step);
        else if (!hidden && menu == null && tools && elements != null && !workspace.resizing()
                && x >= toolsX() && x < toolsX() + toolsWidth && y >= TOP && y < height - BOTTOM)
            elementOptions.scroll(step);
        else if (menu == Menu.CONTENT && x < MENU_WIDTH && y >= TOP) contentOffset += step;
        else if (menu == Menu.CREATE && x < MENU_WIDTH && y >= TOP) creationOffset += step;
        else if (menu == Menu.MAPS && x < MENU_WIDTH && y >= LIST_TOP && y < LIST_TOP + ROW * VISIBLE_MAPS)
            offset += step;
        else if (!hidden && menu == null && objects && x >= objectsX() && x < objectsX() + objectsWidth && y > TOP)
            pointOffset += step;
        else return covers(x, y);
        dirty = true;
        return true;
    }

    void render(GuiGraphics graphics, DeploymentFragment fragment, float zoom) {
        if (hidden) {
            hud.publish(fragment, zoom, width, height, true, "", false);
            return;
        }
        if (dirty || form.changed() || changedElements() || displayed != workspace.snapshot() || displayedKind != workspace.kind()
                || !workspace.team().equals(displayedTeam) || activeMode != viewport.mode() || !viewport.tool().equals(activeTool) || selected != workspace.selected())
            build();
        if (review.active()) {
            hud.publish(fragment, zoom, width, height, false, "", !workspace.writing());
            return;
        }
        if (navigation) navigator.render(graphics, font, viewport, workspace.snapshot());
        var location = viewport.position();
        var hover = viewport.hovered();
        int px = hover == null ? Mth.floor(location.x) : hover.getX();
        int py = hover == null ? Mth.floor(location.y) : hover.getY();
        int pz = hover == null ? Mth.floor(location.z) : hover.getZ();
        int rate = (int) Math.round(viewport.speed() * 10);
        if (coordinates == null || coordinateX != px || coordinateY != py || coordinateZ != pz || rate != speed) {
            coordinateX = px;
            coordinateY = py;
            coordinateZ = pz;
            speed = rate;
            coordinates = "X " + px + "   Y " + py + "   Z " + pz + "    ·    " + t("speed", rate / 10.0);
        }
        var ui = UiCanvas.of(graphics);
        hud.publish(fragment, zoom, width, height, false, coordinates, !workspace.writing());
        if (menu == null) {
            String hint = viewport.hint();
            if (hint != null && !hint.isEmpty()) {
                int x = left + 7, y = TOP + 7;
                String text = font.plainSubstrByWidth(hint, right - left - (navigation ? 164 : 35));
                ui.fill(x, y, x + font.width(text) + 14, y + 19, PANEL);
                ui.drawString(font, text, x + 7, y + 5, WHITE, false);
            }
        }
    }

    private boolean changedElements() {
        return elements != workspace.elements() || elements != null && (elementVersion != elements.version()
                || displayedProblems != workspace.problems() || supported != DeploymentComponents.supports(elements.layer()));
    }

    private void build() {
        dirty = false;
        activeMode = viewport.mode();
        activeTool = viewport.tool();
        if (displayed != workspace.snapshot() && workspace.draft() != null && workspace.draft().conflict() && !review.active())
            review.open(CONFLICT);
        displayed = workspace.snapshot();
        boolean switched = elements != workspace.elements();
        elements = workspace.elements();
        displayedProblems = workspace.problems();
        if (switched) {
            pointOffset = 0;
            elementOptions.hide();
            if (elements != null && elements.conflict() && !review.active()) review.open(CONFLICT);
        }
        if (elements != null) {
            elementVersion = elements.version();
            supported = DeploymentComponents.supports(elements.layer());
            if (!elements.scope().equals(elementScope) || !elements.layer().id().equals(elementLayer))
                pointOffset = 0;
            elementLayer = elements.layer().id();
            elementScope = elements.scope();
            String id = elements.selected() == null ? "" : elements.selected().id();
            if (!id.isEmpty() && !id.equals(selectedId)) {
                int index = elements.visible().indexOf(elements.selected());
                int rows = Math.max(1, (height - BOTTOM - 66) / ROW);
                if (index >= 0 && (index < pointOffset || index >= pointOffset + rows))
                    pointOffset = Math.max(0, index - rows / 2);
            }
            selectedId = id;
        }
        if (!workspace.team().equals(displayedTeam) || displayedKind != workspace.kind()) pointOffset = 0;
        displayedTeam = workspace.team();
        displayedKind = workspace.kind();
        selected = workspace.selected();
        form.sync();
        search.sync(catalog.search());
        hud.clear();
        hud.panel(0, 0, width, TOP, BAR);
        hud.panel(9, 10, 4, 12, GOLD);
        hud.text(18, 10, 30, "CDP", GOLD);
        for (Menu entry : Menu.values()) {
            if (entry.ordinal() > Menu.HELP.ordinal()) break;
            int x = 47 + entry.ordinal() * 46;
            hud.add(x, 6, 45, 20, menu == entry ? TILE : BAR, menu == entry ? GOLD : WHITE,
                    t(entry.name().toLowerCase(Locale.ROOT)), () -> menu = entry);
        }
        String room = catalog.selected() == null ? admin("select") : catalog.selected().mapName() + "   ·   "
                + modeName(catalog.selected().gameType());
        if (workspace.resizing()) {
            hud.button(330, 6, width - 647, room, false, () -> menu = Menu.MAPS);
            hud.button(width - 310, 6, 118, t("range_resize"), true, () -> { tools = true; layout(); });
            hud.button(width - 184, 6, 115, t("cancel_range"), false, workspace::cancelRange);
        } else if (workspace.creation() == null) {
            hud.button(330, 6, width - 825, room, false, () -> menu = Menu.MAPS);
            hud.button(width - 488, 6, 75, t("create"), false, this::begin);
            var draft = workspace.draft();
            command(width - 408, 45, t("undo"), workspace.editable() && (elements != null
                    ? elements.canUndo() : draft != null && draft.canUndo()), workspace::undo);
            command(width - 359, 45, t("redo"), workspace.editable() && (elements != null
                    ? elements.canRedo() : draft != null && draft.canRedo()), workspace::redo);
            command(width - 310, 54, t("history"), draft != null || elements != null, () -> review.open(HISTORY));
            if (workspace.canResize())
                command(width - 252, 68, t("range_resize"), true, this::beginRange);
            else command(width - 252, 68, t("checks"), displayed != null || elements != null, () -> review.open(CHECKS));
            int count = draft == null ? 0 : draft.count();
            if (elements != null && elements.uncertain())
                hud.button(width - 180, 6, 114, t("verify_save"), true, workspace::verifySave);
            else if (workspace.dirty() || elementOptions.typing() || pointOptions.typing())
                hud.button(width - 180, 6, 114, elements == null ? t("unsaved", count) : t("submit"), true, this::submit);
            else command(width - 180, 114, t("submit"), false, this::submit);
        } else {
            hud.button(330, 6, width - 647, t("create") + "  ·  " + modeName(workspace.creation().mode()), false,
                    () -> menu = Menu.CREATE);
            hud.button(width - 310, 6, 118, t("stash"), false, workspace::saveDraft);
            hud.button(width - 184, 6, 115, t("leave_create"), false, this::leaveCreation);
        }
        hud.button(width - 62, 6, 54, admin("back"), false, close);
        if (tools) options(toolsX(), toolsWidth);
        else { pointOptions.hide(); elementOptions.hide(); }
        if (objects) points();
        int x = (left + right) / 2 - 125, y = height - BOTTOM - 32;
        hud.panel(x, y, 250, 26, BAR);
        for (int i = 1; i <= 3; i++) {
            int index = i;
            hud.button(x + 3 + 82 * (i - 1), y + 3, 80, i + "   " + t("camera" + i),
                    activeMode == i, () -> viewport.mode(index));
        }
        hud.panel(0, height - BOTTOM, width, BOTTOM, BAR);
        String status = workspace.notice().isEmpty() ? status() : DeploymentReview.reason(workspace.notice());
        if (!workspace.target().isEmpty()) status += "    ·    " + workspace.target();
        if (workspace.draft() != null && workspace.draft().memoryOnly() && !"memory_only".equals(workspace.notice()))
            status += "    ·    " + t("memory_only");
        if (workspace.creation() != null && workspace.creation().memoryOnly() && !"memory_only".equals(workspace.notice()))
            status += "    ·    " + t("memory_only");
        if (catalog.partialErrors() > 0) status += "    ·    " + admin("partial", catalog.partialErrors());
        hud.text(10, height - 17, width - 260, status, workspace.error().isEmpty() ? MUTED : WARNING);
        if (menu != null) dropdown();
        if (review.active()) review.build(width, height);
    }

    private void command(int x, int w, String label, boolean enabled, Runnable action) {
        if (enabled) hud.button(x, 6, w, label, false, action);
        else hud.add(x, 6, w, 20, PANEL, MUTED, "  " + label, null);
    }

    void submit() {
        if (review.active() || workspace.writing()) return;
        dirty = true;
        if (!elementOptions.commit() || !pointOptions.commit()) return;
        if (workspace.creation() != null || workspace.resizing()) workspace.saveDraft();
        else if (workspace.elements() != null && workspace.elements().uncertain()) workspace.verifySave();
        else if (workspace.dirty()) {
            if (hidden) toggle();
            dismiss();
            boolean conflict = workspace.elements() != null ? workspace.elements().conflict()
                    : workspace.draft() != null && workspace.draft().conflict();
            review.open(conflict ? CONFLICT : SUBMIT);
        }
        dirty = true;
    }

    private void toggleObjects() { objects = !objects; layout(); }

    private void beginRange() {
        if (!workspace.beginRange()) return;
        dismiss();
        tools = true;
        objects = false;
        viewport.tool("select");
        viewport.bounds = true;
        layout();
    }

    void legacyChoice(boolean creator) {
        menu = creator ? Menu.CREATE : Menu.MAPS;
        tools = true;
        layout();
    }

    private void begin() {
        String mode = catalog.filter();
        if (mode.isEmpty() && catalog.selected() != null) mode = catalog.selected().gameType();
        if (!workspace.canCreate(mode)) menu = Menu.CREATE;
        else begin(mode);
    }

    private void begin(String mode) {
        if (workspace.creation() != null && mode.equals(workspace.creation().mode())) { dismiss(); return; }
        navigate(() -> startCreation(mode));
    }

    private void navigate(Runnable next) {
        if (workspace.writing() || workspace.loading() || !elementOptions.commit() || !pointOptions.commit()) return;
        dismiss();
        if (workspace.dirty()) review.navigate(next);
        else if (workspace.creation() != null && workspace.creation().dirty()) {
            creationNavigation = next;
            menu = Menu.NAVIGATE;
        } else next.run();
    }

    private void leaveCreation() {
        navigate(() -> {
            if (workspace.creation() != null) workspace.stopCreation(false);
            else if (workspace.snapshot() == null && workspace.extension() == null) workspace.refresh();
        });
    }

    private void startCreation(String mode) {
        if (!workspace.newMap(mode)) return;
        dismiss();
        tools = true;
        objects = false;
        viewport.tool("select");
        viewport.mode(2);
        layout();
    }

    boolean guardExit() {
        if (workspace.dirty()) {
            if (hidden) toggle();
            review.open(EXIT);
            dirty = true;
            return true;
        }
        if (workspace.creation() == null || !workspace.creation().dirty()) return false;
        if (hidden) toggle();
        menu = Menu.EXIT;
        dirty = true;
        return true;
    }

    private void creationMenu() {
        var eligible = catalog.modes().stream().filter(option -> workspace.canCreate(option.id())).toList();
        int visible = Math.min(VISIBLE_MAPS, Math.max(1, (height - TOP - BOTTOM - 12) / ROW - 1));
        creationOffset = Mth.clamp(creationOffset, 0, Math.max(0, eligible.size() - visible));
        int n = Math.min(visible, eligible.size());
        hud.panel(0, TOP, MENU_WIDTH, (Math.max(1, n) + 1) * ROW + 12, BAR);
        hud.text(10, TOP + 6, MENU_WIDTH - 20, admin("choose_mode"), GOLD);
        for (int i = 0; i < n; i++) {
            var option = eligible.get(creationOffset + i);
            entry(i + 1, modeName(option.id()), false, () -> begin(option.id()));
        }
        if (n == 0) hud.text(10, TOP + 33, MENU_WIDTH - 20, t("unsupported"), WARNING);
        if (eligible.size() > visible) {
            int range = visible * ROW;
            int thumb = Math.max(8, range * visible / eligible.size());
            hud.panel(MENU_WIDTH - 6, TOP + ROW + creationOffset * (range - thumb) / (eligible.size() - visible),
                    2, thumb, GOLD);
        }
    }

    private void navigationMenu() {
        var next = creationNavigation;
        hud.panel(0, TOP, MENU_WIDTH, 119, BAR);
        var issue = workspace.issue();
        hud.text(10, TOP + 6, MENU_WIDTH - 20, t("pending_create"), WARNING);
        if (workspace.uncertain()) entry(1, admin("refresh"), true, workspace::refresh);
        else if (issue.isEmpty()) entry(1, t("register"), true, () -> workspace.transition(true, next));
        else hud.text(10, TOP + 6 + ROW, MENU_WIDTH - 20, DeploymentReview.reason(issue), WARNING);
        if (!workspace.uncertain()) entry(2, admin("discard"), false, () -> workspace.transition(false, next));
        entry(3, admin("cancel"), false, this::dismiss);
    }

    private void contentMenu() {
        var entries = DeploymentContentPages.actions(workspace);
        int visible = Math.max(1, (height - TOP - BOTTOM - 12) / ROW);
        int count = Math.min(visible, entries.size());
        contentOffset = Mth.clamp(contentOffset, 0, Math.max(0, entries.size() - visible));
        hud.panel(0, TOP, MENU_WIDTH, Math.max(1, count) * ROW + 12, BAR);
        if (count == 0) hud.text(10, TOP + 9, MENU_WIDTH - 20, t("page_unavailable"), MUTED);
        for (int i = 0; i < count; i++) {
            var action = entries.get(i + contentOffset);
            var selected = elements == null ? null : elements.selected();
            String id = selected == null ? "" : selected.id();
            entry(i, I18n.get(action.translation()), false, () -> navigate(() ->
                    DeploymentContentPages.open(workspace, action, id)));
        }
        if (entries.size() > visible) {
            int range = visible * ROW;
            int thumb = Math.max(8, range * visible / entries.size());
            hud.panel(MENU_WIDTH - 6, TOP + contentOffset * (range - thumb) / (entries.size() - visible), 2, thumb, GOLD);
        }
    }

    private void exitMenu() {
        boolean exiting = menu == Menu.EXIT;
        hud.panel(0, TOP, MENU_WIDTH, (exiting ? 5 : 4) * ROW + 12, BAR);
        hud.text(10, TOP + 6, MENU_WIDTH - 20, t(exiting ? "pending_create" : "discard_create"), WARNING);
        entry(1, admin("continue"), false, this::dismiss);
        if (exiting) entry(2, admin("keep"), true, () -> {
            if (workspace.finishCreation(false)) close.run();
        });
        if (exiting && workspace.issue().isEmpty())
            entry(4, t("register"), true, () -> workspace.transition(true, close));
        if (workspace.uncertain()) entry(3, admin("refresh"), false, workspace::refresh);
        else entry(3, admin("discard"), false, () -> {
            if (!exiting) workspace.stopCreation(true);
            else if (workspace.finishCreation(true)) close.run();
        });
    }

    private void entry(int index, String name, boolean chosen, Runnable action) {
        hud.button(10, TOP + 6 + index * ROW, MENU_WIDTH - 20, name, chosen, () -> { dismiss(); action.run(); });
    }

    private void dropdown() {
        hud.beginOverlay();
        if (menu == Menu.MAPS) { catalogPanel(); return; }
        if (menu == Menu.CREATE) { creationMenu(); return; }
        if (menu == Menu.CONTENT) { contentMenu(); return; }
        if (menu == Menu.NAVIGATE) { navigationMenu(); return; }
        if (menu == Menu.EXIT || menu == Menu.DISCARD) { exitMenu(); return; }
        int count = switch (menu) {
            case VIEW -> 5;
            case EDIT -> workspace.editable() ? workspace.dirty() ? 10 : 9
                    : workspace.resizing() || displayed == null && elements == null ? 2 : 4;
            case WINDOW -> 6;
            case HELP -> 10;
            default -> 2;
        };
        hud.panel(0, TOP, MENU_WIDTH, count * ROW + 10, BAR);
        switch (menu) {
            case EDIT -> {
                if (workspace.resizing()) {
                    entry(0, t("stash"), false, workspace::saveDraft);
                    entry(1, t("cancel_range"), false, workspace::cancelRange);
                } else if (workspace.creation() != null) {
                    entry(0, t("stash"), false, workspace::saveDraft);
                    entry(1, t("discard_create"), false, () -> menu = Menu.DISCARD);
                } else {
                    entry(0, t("select"), activeTool.equals("select"), () -> viewport.tool("select"));
                    entry(1, t("measure"), activeTool.equals("measure"), () -> viewport.tool("measure"));
                    if (displayed != null || elements != null) {
                        entry(2, objectCount(), objects, this::toggleObjects);
                        entry(3, t("checks"), false, () -> review.open(CHECKS));
                    }
                    if (workspace.editable()) {
                        if (supports(Action.ADD)) entry(4, t("place"), activeTool.equals("place"), () -> viewport.tool("place"));
                        if (supports(Action.MOVE)) entry(5, t("move"), activeTool.equals("move"), () -> viewport.tool("move"));
                        if (supports(Action.DELETE)) entry(6, t("delete"), activeTool.equals("delete"), () -> viewport.tool("delete"));
                        entry(7, t("undo") + "    Ctrl+Z", false, workspace::undo);
                        entry(8, t("redo") + "    Ctrl+Y", false, workspace::redo);
                        if (workspace.dirty()) entry(9, t("submit") + "    Ctrl+S", false, this::submit);
                    }
                }
            }
            case VIEW -> {
                for (int i = 1; i <= 3; i++) {
                    int index = i;
                    entry(i - 1, i + "    " + t("camera" + i), activeMode == i, () -> viewport.mode(index));
                }
                entry(3, "F    " + t("focus"), false, viewport::focus);
                entry(4, "H    " + t("reset"), false, viewport::reset);
            }
            case WINDOW -> {
                entry(0, t("options"), tools, () -> { tools = !tools; layout(); });
                entry(1, objectCount(), objects, this::toggleObjects);
                entry(2, t("navigation"), navigation, () -> navigation = !navigation);
                entry(3, t("swap"), swapped, () -> { swapped = !swapped; layout(); });
                entry(4, t("restore"), false, () -> {
                    tools = navigation = true;
                    swapped = objects = false;
                    toolsWidth = 196;
                    objectsWidth = 202;
                    layout();
                });
                entry(5, "Tab    " + t("toggle"), false, this::toggle);
            }
            case HELP -> {
                for (int i = 0; i < count - 1; i++) {
                    String key = "help" + i;
                    if (elements != null && i == 7) key = "scroll_hint";
                    if (elements != null && i == 2 && !workspace.resizing() && !"measure".equals(viewport.tool()))
                        key = "help_elements";
                    hud.text(10, TOP + 8 + i * ROW, MENU_WIDTH - 20, t(key), i == 0 ? GOLD : WHITE);
                }
                var mapping = MapToolKeyMappings.DEPLOYMENT;
                String keys = mapping.isUnbound() ? "Esc" : "Esc / " + mapping.getTranslatedKeyMessage().getString();
                hud.text(10, TOP + 8 + (count - 1) * ROW, MENU_WIDTH - 20, keys + "    " + admin("back"), MUTED);
            }
            default -> throw new IllegalStateException("Unrecognized menu");
        }
    }

    private void catalogPanel() {
        hud.panel(0, TOP, MENU_WIDTH, LIST_TOP + VISIBLE_MAPS * ROW - TOP + 7, BAR);
        hud.button(10, 39, MENU_WIDTH - 93, modeName(catalog.filter()), modes, () -> {
            offset = 0;
            modes = !modes;
        });
        hud.button(MENU_WIDTH - 79, 39, 69, admin("refresh"), false, () -> navigate(workspace::refresh));
        if (workspace.creation() == null) {
            hud.button(10, LIST_TOP + VISIBLE_MAPS * ROW - ROW, MENU_WIDTH - 20, t("create"), true,
                    () -> menu = Menu.CREATE);
        }
        if (modes) hud.text(10, 70, MENU_WIDTH - 20, admin("choose_mode"), GOLD);
        else hud.editor(search, 10, 66, MENU_WIDTH - 20, 20, admin("search"), WHITE, true);
        int count = modes ? catalog.modes().size() + 1 : catalog.visible().size();
        int visible = workspace.creation() == null ? VISIBLE_MAPS - 1 : VISIBLE_MAPS;
        offset = Mth.clamp(offset, 0, Math.max(0, count - visible));
        if (count == 0) hud.text(10, LIST_TOP, MENU_WIDTH - 20, admin(catalog.loadingList() ? "loading" : "empty"), MUTED);
        for (int i = offset; i < Math.min(offset + visible, count); i++) {
            int y = LIST_TOP + (i - offset) * ROW;
            if (modes) {
                String id = i == 0 ? "" : catalog.modes().get(i - 1).id();
                hud.button(10, y, MENU_WIDTH - 20, modeName(id), catalog.filter().equals(id), () -> {
                    offset = pointOffset = 0;
                    modes = false;
                    if (!catalog.filter().equals(id)) navigate(() -> workspace.mode(id));
                });
            } else {
                var row = catalog.visible().get(i);
                var id = row.roomId();
                String label = id.mapName() + "    ·    " + (catalog.filter().isEmpty() ? modeName(id.gameType()) + " / " : "")
                        + admin("status." + row.status());
                hud.button(10, y, MENU_WIDTH - 20, label, id.equals(catalog.selected()), () -> {
                    pointOffset = 0;
                    dismiss();
                    if (!id.equals(catalog.selected()) || workspace.creation() != null || !workspace.error().isEmpty())
                        navigate(() -> workspace.select(id));
                });
            }
        }
        if (count > visible) {
            int range = visible * ROW;
            int thumb = Math.max(8, range * visible / count);
            hud.panel(MENU_WIDTH - 6, LIST_TOP + offset * (range - thumb) / (count - visible), 2, thumb, GOLD);
        }
    }

    private void options(int x, int w) {
        hud.panel(x, TOP, w, height - TOP - BOTTOM, PANEL);
        hud.panel(swapped ? x : x + w - 2, TOP, 2, height - TOP - BOTTOM, TILE);
        int a = (w - 24) / 2, b = (w - 28) / 3;
        x += 10;
        if (workspace.resizing()) {
            pointOptions.hide();
            elementOptions.hide();
            form.buildRange(hud, x, w - 20, () -> review.open(CHECKS));
            return;
        }
        if (workspace.creation() != null) {
            pointOptions.hide();
            elementOptions.hide();
            form.build(hud, x, w - 20, modeName(workspace.creation().mode()), () -> menu = Menu.CREATE,
                    this::leaveCreation, () -> menu = Menu.DISCARD);
            return;
        }
        hud.text(x, 42, w - 55, t("tools"), WHITE);
        hud.button(x + w - 40, 38, 20, "×", false, () -> { tools = false; layout(); });
        tool(x, 64, b, "select", null);
        tool(x + b + 4, 64, b, "place", Action.ADD);
        tool(x + 2 * b + 8, 64, b, "move", Action.MOVE);
        tool(x, 88, b, "delete", Action.DELETE);
        tool(x + b + 4, 88, b, "measure", null);
        if (displayed != null || elements != null)
            hud.button(x + 2 * b + 8, 88, b, t("checks"), false, () -> review.open(CHECKS));
        hud.button(x, 112, b, t("grid"), viewport.grid, () -> viewport.grid = !viewport.grid);
        hud.button(x + b + 4, 112, b, t("bounds"), viewport.bounds, () -> viewport.bounds = !viewport.bounds);
        hud.button(x + 2 * b + 8, 112, b, t("labels"), viewport.labels, () -> viewport.labels = !viewport.labels);
        if (elements != null) {
            pointOptions.hide();
            elementOptions.build(x, w - 20, height - 56, this::toggleObjects, objects);
        } else if (displayed != null && !displayed.teams().isEmpty()) {
            pointOptions.build(displayed, x, w - 20, this::toggleObjects, objects);
        } else {
            pointOptions.hide();
            hud.text(x, 147, w - 20, status(), WARNING);
            hud.button(x, 172, w - 20, t("maps"), false, () -> menu = Menu.MAPS);
        }
        hud.button(x, height - 53, a, t("focus"), false, viewport::focus);
        hud.button(x + a + 4, height - 53, a, t("reset"), false, viewport::reset);
    }

    private String objectCount() {
        return elements == null ? t("objects", workspace.layer().size()) : t("elements", elements.visible().size());
    }

    private boolean supports(Action action) {
        return elements == null ? workspace.supports(action) : DeploymentComponents.supports(elements.layer())
                && elements.allowed(com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action.valueOf(action.name()));
    }

    private void tool(int x, int y, int width, String name, Action action) {
        if (action == null || workspace.editable() && supports(action))
            hud.button(x, y, width, t(name), activeTool.equals(name), () -> viewport.tool(name));
        else if (supports(action))
            hud.add(x, y, width, 20, BAR, MUTED, "  " + t(name), null);
    }

    private void points() {
        int x = objectsX(), w = objectsWidth;
        hud.panel(x, TOP, w, height - TOP - BOTTOM, PANEL);
        hud.panel(swapped ? x + w - 2 : x, TOP, 2, height - TOP - BOTTOM, TILE);
        if (elements != null) {
            var rows = elements.visible();
            hud.text(x + 10, 42, w - 50, objectCount(), GOLD);
            hud.button(x + w - 30, 38, 20, "×", false, this::toggleObjects);
            if (rows.isEmpty()) hud.text(x + 10, 66, w - 20, t("no_elements"), MUTED);
            int visible = Math.max(1, (height - BOTTOM - 66) / ROW);
            pointOffset = Mth.clamp(pointOffset, 0, Math.max(0, rows.size() - visible));
            for (int i = pointOffset; i < Math.min(pointOffset + visible, rows.size()); i++) {
                var e = rows.get(i);
                String label = ElementOptions.ordinal(elements.descriptor(), elements.layer(), i + 1)
                        + "   " + ElementOptions.describe(elements.descriptor(), e);
                hud.button(x + 10, 66 + (i - pointOffset) * ROW, w - 20, label, e.id().equals(selectedId),
                        () -> { elements.select(e.id()); viewport.focus(); });
            }
            if (rows.size() > visible) {
                int track = visible * ROW;
                int thumb = Math.max(8, track * visible / rows.size());
                hud.panel(x + w - 6, 66 + pointOffset * (track - thumb) / (rows.size() - visible), 2, thumb, GOLD);
            }
            return;
        }
        var points = workspace.layer();
        hud.text(x + 10, 42, w - 50, t("objects", points.size()), GOLD);
        hud.button(x + w - 30, 38, 20, "×", false, this::toggleObjects);
        if (points.isEmpty()) hud.text(x + 10, 66, w - 20, t("empty"), MUTED);
        int visible = Math.max(1, (height - BOTTOM - 66) / ROW);
        pointOffset = Mth.clamp(pointOffset, 0, Math.max(0, points.size() - visible));
        for (int i = pointOffset; i < Math.min(pointOffset + visible, points.size()); i++) {
            var p = points.get(i);
            String label = "#" + (i + 1) + "    " + pos(p.pos()) + "    " + angle(p.yaw()) + "°";
            hud.button(x + 10, 66 + (i - pointOffset) * ROW, w - 20, label, p.equals(selected),
                    () -> { workspace.selectPoint(p); viewport.focus(); });
        }
    }

    private String status() {
        if (workspace.extension() != null && !workspace.resizing()) {
            var view = workspace.extension();
            return t("element_status", elements == null ? view.elements().size() : elements.elements().size(),
                    view.revision().substring(0, Math.min(12, view.revision().length())))
                    + (view.blocked().isEmpty() ? "" : "   ·   " + DeploymentReview.reason(view.blocked()));
        }
        if (workspace.loading()) return admin("loading");
        if (!workspace.error().isEmpty()) return t(workspace.error());
        if (workspace.creation() != null || workspace.resizing()) {
            int next = workspace.resizing() ? workspace.corner() : workspace.creation().next();
            if (next == 0) return t("locked_corners");
            return t("pick_corner", next == 1 ? "A" : "B");
        }
        if (workspace.excluded() > 0) return t("outside_range");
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
