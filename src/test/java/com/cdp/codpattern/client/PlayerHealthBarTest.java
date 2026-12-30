package com.cdp.codpattern.client;

import com.cdp.codpattern.client.PlayerHealthBar.Target;

public final class PlayerHealthBarTest {
    public static void main(String[] args) {
        near(PlayerHealthBar.distanceScale(0), 1, "nearby");
        near(PlayerHealthBar.distanceScale(8), 1, "full size limit");
        near(PlayerHealthBar.distanceScale(36), .875f, "midpoint");
        near(PlayerHealthBar.distanceScale(64), .75f, "minimum size");
        near(PlayerHealthBar.distanceScale(200), .75f, "distant players");
        for (int distance = 1; distance <= 96; distance++) {
            check(PlayerHealthBar.distanceScale(distance) <= PlayerHealthBar.distanceScale(distance - 1), "distance scaling");
        }
        var ally = new PlayerHealthBar(13, Target.TEAMMATE);
        ally.tick(20, 20);
        check(!ally.visible(), "first sighting");
        ally.tick(16, 20);
        check(!ally.visible(), "two clear ticks");
        ally.tick(14, 20);
        check(ally.visible(), "third clear tick");
        near(ally.trailRatio(0), .7f, "damage before acquisition stays hidden");
        check(!ally.matches(14, Target.TEAMMATE) && !ally.matches(13, Target.ENEMY), "new entity or changed side");

        var enemy = new PlayerHealthBar(42, Target.ENEMY);
        enemy.tick(20, 20);
        check(enemy.visible(), "no extra delay after enemy focus");
        verifyLoss(enemy);
        verifyLoss(ally);
        var local = new PlayerHealthBar(1, Target.LOCAL);
        local.tick(15, 20);
        check(local.visible(), "local HUD never waits for line of sight");
        verifyLoss(local);
        System.out.println("PASS player marker acquisition and damage trails for the local HUD and both teams");
    }

    private static void verifyLoss(PlayerHealthBar bar) {
        float before = bar.ratio();
        bar.tick(10, 20);
        near(bar.ratio(), .5f, "immediate health");
        for (int i = 0; i < 3; i++) {
            near(bar.trailRatio(1), before, "hold through tick " + (i + 1));
            bar.tick(10, 20);
        }
        check(bar.trailRatio(.25f) > bar.trailRatio(.75f), "smooth between ticks");
        float mid = bar.trailRatio(1);
        bar.tick(6, 20);
        near(bar.trailRatio(0), mid, "second hit continues the moving edge");
        float last = mid;
        for (int i = 1; i <= 11; i++) {
            bar.tick(6, 20);
            float end = bar.trailRatio(0);
            check(end <= last && end >= .3f, "monotone trail");
            if (i <= 3) near(end, mid, "second hit restarts the hold");
            if (i == 7) near(end, (mid + .3f) / 2f, "halfway through the eight tick shrink");
            if (i < 11) check(end > .3f, "three ticks held, eight ticks shrinking");
            last = end;
        }
        near(last, .3f, "trail completes");
        bar.tick(2, 20);
        bar.tick(4, 20);
        near(bar.trailRatio(0), .2f, "healing cancels the trail");
        bar.tick(4, 40);
        near(bar.trailRatio(0), .1f, "maximum health change resets the scale");
        bar.tick(25, 20);
        near(bar.ratio(), 1, "overheal");
        bar.tick(-1, 0);
        near(bar.ratio(), 0, "empty health");
    }

    private static void near(float actual, float expected, String message) {
        check(Math.abs(actual - expected) < .00001f, message + " expected " + expected + ", got " + actual);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
