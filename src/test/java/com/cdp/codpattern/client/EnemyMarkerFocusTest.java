package com.cdp.codpattern.client;

public final class EnemyMarkerFocusTest {
    public static void main(String[] args) {
        EnemyMarkerFocus target = new EnemyMarkerFocus();
        expect(target, false);
        ticks(target, 7, true, false, false, false);
        ticks(target, 1, true, false, false, true);
        ticks(target, 2, false, false, false, true);
        ticks(target, 1, false, false, false, false);
        ticks(target, 1, true, true, false, true);

        // Acquiring or keeping a clear marker never reveals it early through new smoke.
        ticks(target, 79, true, true, true, false);
        ticks(target, 1, true, true, true, true);
        ticks(target, 7, true, false, false, false);
        ticks(target, 1, true, false, false, true);

        // One missed observation breaks a streak. A direct hit only bypasses the clear timer.
        ticks(target, 79, true, false, true, false);
        ticks(target, 1, false, false, true, false);
        ticks(target, 79, true, false, true, false);
        ticks(target, 1, true, false, true, true);
        ticks(target, 1, true, true, false, true);

        // Release grace cannot carry a bar across the smoke boundary even when aim has left it.
        ticks(target, 1, false, false, true, false);
        target.tick(true, true, false, 15, 0);
        expect(target, true);
        target.tick(false, false, false, 15, 0);
        expect(target, false);
        for (int i = 1; i <= 15; i++) {
            target.tick(true, false, false, 15, 0);
            expect(target, i == 15);
        }
        System.out.println("Enemy marker focus checks passed");
    }

    private static void ticks(EnemyMarkerFocus target, int count, boolean focused, boolean centerAim,
                              boolean smoke, boolean expected) {
        for (int i = 0; i < count; i++) {
            target.tick(focused, centerAim, smoke, 8, 3);
            expect(target, expected);
        }
    }

    private static void expect(EnemyMarkerFocus target, boolean expected) {
        if (target.visible() != expected) {
            throw new AssertionError("Expected marker visibility " + expected);
        }
    }
}
