package com.cdp.codpattern.client;

import com.cdp.codpattern.app.match.model.DamageDirectionAngles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Ordered from least to most recently hit. Times are local game ticks, including during rendering. */
final class DamageDirectionState {
    private static final int MAX_PULSES = 3;
    private static final int HOLD_TICKS = 4;
    private static final int FADE_TICKS = 16;
    private static final float PEAK_OPACITY = 0.65F;

    record Pulse(float worldYaw, int hitTick) {
        float opacity(int tick, float partialTick) {
            float age = (tick - hitTick) + partialTick;
            float fade = Math.max(0F, Math.min(1F, (HOLD_TICKS + FADE_TICKS - age) / FADE_TICKS));
            return PEAK_OPACITY * fade;
        }
    }

    private final List<Pulse> pulses = new ArrayList<>(MAX_PULSES);
    private final List<Pulse> view = Collections.unmodifiableList(pulses);

    List<Pulse> pulses() {
        return view;
    }

    void add(float yaw, int tick) {
        if (!Float.isFinite(yaw)) return;
        expire(tick);
        int nearest = DamageDirectionAngles.closest(pulses, Pulse::worldYaw, yaw);
        if (nearest >= 0) pulses.remove(nearest);
        else if (pulses.size() == MAX_PULSES) pulses.remove(0);
        pulses.add(new Pulse(yaw, tick));
    }

    void expire(int tick) {
        pulses.removeIf(pulse -> tick - pulse.hitTick() >= HOLD_TICKS + FADE_TICKS);
    }

    void clear() {
        pulses.clear();
    }
}
