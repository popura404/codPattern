package com.cdp.codpattern.app.match.runtime;

/** Opt-in timing for modes that deploy teams after a successful start vote. */
public final class MatchOpeningTiming {
    private MatchOpeningTiming() {
    }

    public static int beforeTeleportTicks() {
        return 5 * 20;
    }

    public static int afterTeleportTicks() {
        return 15 * 20;
    }
}
