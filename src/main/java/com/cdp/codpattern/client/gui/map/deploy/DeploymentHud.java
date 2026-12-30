package com.cdp.codpattern.client.gui.map.deploy;

import net.minecraft.client.resources.language.I18n;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Client-thread layout and commands. The fragment receives only immutable values in viewport units. */
final class DeploymentHud {
    static final int BAR = 0xFF11191F, PANEL = 0xF41A242C, TILE = 0xFF2A3843;
    static final int INK = 0xFF111C23, WHITE = 0xFFF1F6FA, MUTED = 0xFFADC1CF;
    static final int GOLD = 0xFFFFC256, BLUE = 0xFF6CC3FF, WARNING = 0xFFFF9586;

    record Cell(int x, int y, int width, int height, int fill, int color, String label, boolean button) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + width && my >= y && my < y + height;
        }
    }
    enum FieldId { SEARCH, NAME, LOW, HIGH, ANGLE, ELEMENT }
    record Editor(FieldId id, int x, int y, int width, int height, String hint, int color, int limit,
                  String value, long revision, boolean focused, boolean editable) {}
    record Scene(long epoch, float scale, List<Cell> cells, int modalStart, List<Editor> editors, int width, int height,
                 String coordinates, boolean enabled) {}
    sealed interface Input permits Click, Edit, Focus {}
    record Click(long epoch, int index, Cell cell) implements Input {}
    record Edit(FieldId id, long revision, String value) implements Input {}
    record Focus(FieldId id, long revision) implements Input {}

    /** A revision identifies the value loaded by the game, not each keystroke typed by the user. */
    static final class EditModel {
        final FieldId id;
        private final int maxLength;
        private final Consumer<String> change;
        private int x, y, width, height, color;
        private String value = "", hint = "";
        private long revision;
        private boolean focused, editable;

        EditModel(FieldId id, int maxLength, Consumer<String> change) {
            this.id = id;
            this.maxLength = maxLength;
            this.change = change;
        }

        Editor snapshot() {
            return new Editor(id, x, y, width, height, hint, color, maxLength, value, revision, focused, editable);
        }

        String value() { return value; }
        boolean focused() { return focused; }
        void focus(boolean next) { focused = next; }
        boolean contains(double mx, double my) {
            return editable && mx >= x && mx < x + width && my >= y && my < y + height;
        }

        void reset(String text) {
            revision++;
            value = text;
        }

        void sync(String text) {
            if (!value.equals(text)) reset(text);
        }

        boolean edit(Edit edit) {
            if (!editable || !focused || edit.id != id || edit.revision != revision
                    || edit.value.length() > maxLength || value.equals(edit.value)) return false;
            value = edit.value;
            if (change != null) change.accept(value);
            return true;
        }
    }

    private final List<Cell> cells = new ArrayList<>();
    private final List<Runnable> actions = new ArrayList<>();
    private final List<EditModel> fields = new ArrayList<>();
    private int modalStart;
    private long epoch;
    private List<Cell> layout;
    private Scene last;

    void clear() {
        cells.clear();
        actions.clear();
        fields.clear();
        layout = null;
        modalStart = 0;
    }
    void beginOverlay() {
        modalStart = cells.size();
        fields.clear();
    }
    static String t(String key, Object... args) { return I18n.get("screen.codpattern.deploy." + key, args); }
    static String admin(String key, Object... args) { return I18n.get("screen.codpattern.map_admin." + key, args); }

    void panel(int x, int y, int width, int height, int fill) {
        add(x, y, width, height, fill, 0, "", null);
    }

    void text(int x, int y, int width, String text, int color) {
        add(x, y, width, 13, 0, color, text, null);
    }

    void button(int x, int y, int width, String label, boolean chosen, Runnable action) {
        add(x, y, width, 20, chosen ? GOLD : TILE, chosen ? INK : WHITE, label, action);
    }

    void add(int x, int y, int width, int height, int fill, int color, String text, Runnable action) {
        cells.add(new Cell(x, y, width, height, fill, color, text, action != null));
        actions.add(action);
    }

    void editor(EditModel field, int x, int y, int width, int height, String hint, int color, boolean enabled) {
        field.x = x;
        field.y = y;
        field.width = width;
        field.height = height;
        field.hint = hint;
        field.color = color;
        field.editable = enabled;
        fields.add(field);
    }

    void invalidate() { epoch++; }

    // Reserve the pointer for the dock. Only a native Button click may activate a command.
    boolean covers(double x, double y) {
        for (int i = cells.size() - 1; i >= modalStart; i--)
            if (cells.get(i).contains(x, y)) return true;
        return false;
    }

    boolean current(Click click) {
        int index = click.index;
        return click.epoch == epoch && index >= modalStart && index < cells.size()
                && click.cell.button && click.cell.equals(cells.get(index));
    }

    boolean accept(Input input) {
        if (input instanceof Focus focus) {
            for (var field : fields) {
                if (field.id == focus.id && field.revision == focus.revision && field.editable && !field.focused) {
                    for (var other : fields) other.focus(other == field);
                    return true;
                }
            }
            return false;
        }
        if (input instanceof Edit edit) {
            for (var field : fields) if (field.edit(edit)) return true;
            return false;
        }
        var click = (Click) input;
        if (!current(click)) return false;
        actions.get(click.index).run();
        return true;
    }

    void publish(DeploymentFragment fragment, float scale, int width, int height, boolean hidden,
                 String coordinates, boolean enabled) {
        if (layout == null) layout = List.copyOf(cells);
        var editors = hidden || fields.isEmpty() ? List.<Editor>of() : fields.stream().map(EditModel::snapshot).toList();
        var next = new Scene(epoch, scale, hidden ? List.of() : layout, hidden ? 0 : modalStart, editors, width, height,
                hidden ? "" : coordinates, enabled);
        if (!next.equals(last)) {
            last = next;
            fragment.publish(next);
        }
    }
}
