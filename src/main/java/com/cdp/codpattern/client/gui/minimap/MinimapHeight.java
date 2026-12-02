package com.cdp.codpattern.client.gui.minimap;

/** Only the vertical sampling slice is delayed. The terrain window follows the player every tick. */
final class MinimapHeight {
    record Slice(int head, int floor) {}

    private Slice displayed;
    private Slice candidate;
    private long candidateSince;

    Slice sample(int head, int floor, long nowMillis) {
        Slice sample = new Slice(head, floor);
        if (displayed == null) displayed = sample;
        if (displayed.equals(sample)) {
            candidate = null;
        } else if (!sample.equals(candidate)) {
            candidate = sample;
            candidateSince = nowMillis;
        } else if (nowMillis - candidateSince >= 1000L) {
            displayed = candidate;
            candidate = null;
        }
        return displayed;
    }

    void reset() {
        displayed = null;
        candidate = null;
    }
}
