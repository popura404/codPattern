package com.cdp.codpattern.client.gui.screen.match;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Only rows visible before a membership change need a starting position. */
final class RoomListReorder {
    private static final int DURATION_MS = 260;
    private final Map<String, Integer> origins = new HashMap<>();
    private long startedAt;
    private float remaining;

    void begin(List<String> previous, String promoted, int scroll, int stride, int viewport, long now) {
        origins.clear();
        startedAt = now;
        for (int i = scroll / stride; i < previous.size() && i * stride - scroll < viewport; i++) {
            // A scrolled page can have entirely different occupants from the new first page.
            String key = previous.get(i);
            if (scroll < stride || key.equals(promoted)) origins.put(key, i * stride - scroll);
        }
    }

    boolean advance(long now, int scroll) {
        if (origins.isEmpty()) return false;
        if (scroll != 0 || now - startedAt >= DURATION_MS) {
            origins.clear();
            return false;
        }
        float t = 1f - (now - startedAt) / (float) DURATION_MS;
        remaining = t * t * t;
        return true;
    }

    int position(String key, int target) {
        Integer start = origins.get(key);
        return start == null ? target : target + Math.round((start - target) * remaining);
    }
}
