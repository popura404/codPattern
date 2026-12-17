package com.cdp.codpattern.client.gui.screen.match;

/** A single fixed-height row. Only reserve arrow space when the full set does not fit. */
public record ModeRoomTeamPage(int index, int start, int end, int gutter) {
    public static ModeRoomTeamPage layout(int count, int requested, int width, int buttonWidth, int arrowWidth, int gap) {
        int capacity = Math.max(1, (width + gap) / (buttonWidth + gap));
        if (count <= capacity) return new ModeRoomTeamPage(0, 0, count, 0);
        int gutter = Math.min(arrowWidth + gap, Math.max(gap + 1, width / 4));
        int perPage = Math.max(1, (width - 2 * gutter + gap) / (buttonWidth + gap));
        int page = Math.floorMod(requested, (count + perPage - 1) / perPage);
        int start = page * perPage;
        return new ModeRoomTeamPage(page, start, Math.min(start + perPage, count), gutter);
    }
}
