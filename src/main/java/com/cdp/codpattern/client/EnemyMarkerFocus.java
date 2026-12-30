package com.cdp.codpattern.client;

/** Acquisition and release timing for one eligible, unobstructed enemy. */
final class EnemyMarkerFocus {
    enum Zone { OUTSIDE, PERIPHERAL, CENTER, AIMED }

    static final float OUTER_ANGLE = 75f;
    private static final double OUTER_COS = Math.cos(Math.toRadians(OUTER_ANGLE));
    private static final double DOT_EPSILON = 1e-7;
    private static final int CENTER_TICKS = 3;
    private static final int SMOKE_FOCUS_TICKS = 80;

    private boolean inSmoke;
    private int focusTicks;
    private int centerTicks;
    private int graceTicks;
    private boolean visible;

    static Zone zone(double dot, double centerCos) {
        // Camera vectors have float precision. Both half-angle boundaries are inclusive.
        if (dot + DOT_EPSILON >= centerCos) return Zone.CENTER;
        return dot + DOT_EPSILON >= OUTER_COS ? Zone.PERIPHERAL : Zone.OUTSIDE;
    }

    void tick(Zone zone, boolean smoke, int peripheralTicks, int releaseGraceTicks) {
        if (smoke != inSmoke) {
            inSmoke = smoke;
            focusTicks = 0;
            centerTicks = 0;
            graceTicks = 0;
        }

        // Center observations also count toward uninterrupted time in the wider cone.
        int requiredTicks = smoke ? SMOKE_FOCUS_TICKS : peripheralTicks;
        focusTicks = zone == Zone.OUTSIDE ? 0 : Math.min(focusTicks + 1, requiredTicks);
        centerTicks = !smoke && zone == Zone.CENTER ? Math.min(centerTicks + 1, CENTER_TICKS) : 0;
        if (!smoke && (zone == Zone.AIMED || centerTicks >= CENTER_TICKS)) {
            // Keep an acquired marker when the target moves into peripheral vision.
            focusTicks = requiredTicks;
        }
        boolean acquired = focusTicks >= requiredTicks;
        graceTicks = acquired ? releaseGraceTicks : Math.max(0, Math.min(graceTicks, releaseGraceTicks) - 1);
        visible = acquired || graceTicks > 0;
    }

    boolean visible() {
        return visible;
    }
}
