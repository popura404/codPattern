package com.cdp.codpattern.client.gui.overlay;

public final class HealthVignetteTest {
    public static void main(String[] args) {
        var pulse = new HealthVignette();
        pulse.update(1, 0, 20, 20);
        check(pulse.impact() == 0 && pulse.breathing() == 0, "spawn");
        pulse.update(1, 1, 19, 20);
        float light = pulse.impact();
        pulse.update(1, 1.5, 19, 20);
        check(pulse.impact() > 0 && pulse.impact() < light && pulse.breathing() == 0
                && pulse.dimming() == 0, "hits above the threshold leave the center clear");
        pulse.update(1, 2, 4, 20);
        check(pulse.impact() > light && pulse.impact() <= 1, "burst is bounded");
        float held = pulse.impact();
        pulse.update(1, 2, 4, 20);
        check(pulse.impact() == held, "paused");
        for (int tick = 3; tick <= 13; tick++) pulse.update(1, tick, 4, 20);
        check(pulse.impact() == 0 && pulse.breathing() > 0, "only breathing after the impact");
        float min = 1, max = 0;
        for (int tick = 14; tick <= 50; tick++) {
            pulse.update(1, tick, 4, 20);
            min = Math.min(min, pulse.breathing());
            max = Math.max(max, pulse.breathing());
        }
        check(min > 0 && max < 1 && max - min > .1f, "smooth continuous low-health feedback");
        pulse.update(1, 51, 20, 20);
        check(pulse.breathing() > 0 && pulse.dimming() > 0 && pulse.impact() == 0, "recovery fades");
        for (int tick = 52; tick <= 75; tick++) pulse.update(1, tick, 20, 20);
        check(pulse.breathing() == 0 && pulse.dimming() == 0, "recovered");
        pulse.update(1, 76, 10, 10);
        check(pulse.impact() == 0, "maximum change");
        pulse.update(1, 77, 2, 10);
        pulse.update(2, 78, 5, 20);
        check(pulse.impact() == 0 && pulse.breathing() == 0 && pulse.dimming() == 0, "replacement entity");
        pulse.update(2, 1, 3, 20);
        check(pulse.impact() == 0 && pulse.breathing() == 0, "clock reset");
        pulse.update(2, 2, 2, 20);
        pulse.reset();
        check(pulse.impact() == 0 && pulse.breathing() == 0 && pulse.dimming() == 0, "disabled");
        checkDimming();
        System.out.println("PASS impact and low-health animation");
    }

    private static void checkDimming() {
        var threshold = new HealthVignette();
        var critical = new HealthVignette();
        float gentle = 0, brightest = 1, darkest = 0;
        for (int frame = 0; frame <= 280; frame++) {
            double time = frame * .25;
            float previousRim = critical.breathing();
            float previousDim = critical.dimming();
            threshold.update(1, time, 7, 20);
            critical.update(1, time, 1, 20);
            float dim = critical.dimming();
            check(dim >= 0 && dim <= .10f, "full-screen dimming stays subtle");
            if (time < 40) continue; // let the onset settle before comparing the two waves
            check((critical.breathing() - previousRim) * (dim - previousDim) >= 0, "rim and dimming in phase");
            gentle = Math.max(gentle, threshold.dimming());
            brightest = Math.min(brightest, dim);
            darkest = Math.max(darkest, dim);
        }
        check(gentle > 0 && gentle < .03f && darkest > gentle, "stronger pulse at lower health");
        check(darkest - brightest > .05f, "center brightens between breaths");
        float paused = critical.dimming();
        critical.update(1, 70, 1, 20);
        check(critical.dimming() == paused, "dimming pauses with the game");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
