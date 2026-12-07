package com.cdp.codpattern.client;

/** Acquisition and release timing for one eligible, unobstructed enemy. */
final class EnemyMarkerFocus {
    private static final int SMOKE_FOCUS_TICKS = 80;

    private boolean inSmoke;
    private int focusTicks;
    private int graceTicks;
    private boolean visible;

    void tick(boolean focused, boolean centerAim, boolean smoke, int clearFocusTicks, int releaseGraceTicks) {
        if (smoke != inSmoke) {
            inSmoke = smoke;
            focusTicks = 0;
            graceTicks = 0;
        }

        int requiredTicks = smoke ? SMOKE_FOCUS_TICKS : clearFocusTicks;
        focusTicks = focused ? Math.min(focusTicks + 1, requiredTicks) : 0;
        boolean acquired = (!smoke && centerAim) || focusTicks >= requiredTicks;
        graceTicks = acquired ? releaseGraceTicks : Math.max(0, graceTicks - 1);
        visible = acquired || graceTicks > 0;
    }

    boolean visible() {
        return visible;
    }
}
