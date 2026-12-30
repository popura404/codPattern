package com.cdp.codpattern.client;

import com.cdp.codpattern.client.EnemyMarkerFocus.Zone;

import static com.cdp.codpattern.client.EnemyMarkerFocus.Zone.*;

public final class EnemyMarkerFocusTest {
    public static void main(String[] args) {
        checkAngle(0, CENTER);
        checkAngle(30, CENTER);
        checkAngle(30.001, PERIPHERAL);
        checkAngle(75, PERIPHERAL);
        checkAngle(75.001, OUTSIDE);
        checkAngle(180, OUTSIDE);

        EnemyMarkerFocus target = new EnemyMarkerFocus();
        expect(target, false);
        ticks(target, 2, CENTER, false, false);
        ticks(target, 1, CENTER, false, true);
        ticks(target, 10, PERIPHERAL, false, true); // already acquired, no flicker
        ticks(target, 2, OUTSIDE, false, true);
        ticks(target, 1, OUTSIDE, false, false);
        ticks(target, 7, PERIPHERAL, false, false);
        ticks(target, 1, PERIPHERAL, false, true);
        ticks(target, 1, AIMED, false, true);

        // Smoke clears the old marker. Neither direct aim nor a zone change can skip its timer.
        ticks(target, 79, AIMED, true, false);
        ticks(target, 1, PERIPHERAL, true, true);
        ticks(target, 2, CENTER, false, false);
        ticks(target, 1, CENTER, false, true);
        ticks(target, 79, PERIPHERAL, true, false);
        ticks(target, 1, OUTSIDE, true, false);
        ticks(target, 79, CENTER, true, false);
        ticks(target, 1, AIMED, true, true);
        ticks(target, 1, AIMED, false, true);
        ticks(target, 1, OUTSIDE, true, false);

        // Partial center streaks reset, but continuous observation in the full cone still counts.
        ticks(target, 2, PERIPHERAL, false, false);
        ticks(target, 2, CENTER, false, false);
        ticks(target, 1, PERIPHERAL, false, false);
        ticks(target, 2, CENTER, false, false);
        ticks(target, 1, PERIPHERAL, false, true);
        target.tick(OUTSIDE, false, 15, 0);
        expect(target, false);
        target.tick(AIMED, false, 15, 0);
        expect(target, true);
        target.tick(OUTSIDE, false, 15, 0);
        expect(target, false);
        for (int i = 1; i <= 15; i++) {
            target.tick(PERIPHERAL, false, 15, 0);
            expect(target, i == 15);
        }
        System.out.println("Enemy marker focus checks passed");
    }

    private static void checkAngle(double degrees, Zone expected) {
        Zone zone = EnemyMarkerFocus.zone(Math.cos(Math.toRadians(degrees)), Math.cos(Math.toRadians(30)));
        if (zone != expected) throw new AssertionError(degrees + " classified as " + zone);
    }

    private static void ticks(EnemyMarkerFocus target, int count, Zone zone, boolean smoke, boolean expected) {
        for (int i = 0; i < count; i++) {
            target.tick(zone, smoke, 8, 3);
            expect(target, expected);
        }
    }

    private static void expect(EnemyMarkerFocus target, boolean expected) {
        if (target.visible() != expected) throw new AssertionError("Expected marker visibility " + expected);
    }
}
