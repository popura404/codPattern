package com.cdp.codpattern.client.gui.map.admin;

import com.cdp.codpattern.app.match.model.RoomId;

import java.util.List;
import java.util.Map;

/** Published on the game thread. All strings, including mode names, have already been localized. */
record MapAdminView(int width, int height, long input, RoomId room, String revision,
                    Map<String, String> labels, String filter, List<Choice> modes, String search,
                    List<Row> rows, String total, String empty, String title, String status,
                    String basics, String deployment, String endPoint, String tasks, String reason,
                    String name, String validation, boolean rename, boolean editingName,
                    boolean browse, boolean force, boolean retryEnd, boolean remove, boolean deleting,
                    boolean retry, boolean cancel, boolean endEdit, Form form, Prompt prompt, String footer) {
    record Row(RoomId room, String subtitle) {}
    record Choice(String id, String name) {}
    record Form(boolean global, String title, String dimension, String x, String y, String z, String yaw,
                String message, boolean editable, boolean canFill, boolean save, boolean canClear, boolean busy) {}
    record Prompt(Action type, String title, String description) {}

    enum Action {
        CHOOSE_MODE, MODE, SELECT, SEARCH, REFRESH, BACK, RENAME, NAME, FORCE, DELETE, RETRY, CANCEL_DELETE,
        DEFAULTS, END_POINT, CURRENT, FILL, SAVE, CLEAR_POINT, DIMENSION, X, Y, Z, YAW, ACCEPT, KEEP, DISCARD, CANCEL
    }

    /** A click must still refer to the same target when it is dequeued on the game thread. */
    record Intent(Action action, RoomId target, String value, RoomId room, String revision,
                  boolean form, boolean global, Prompt prompt, long input) {}
}
