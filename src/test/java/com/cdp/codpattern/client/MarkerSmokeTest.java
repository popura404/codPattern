package com.cdp.codpattern.client;

import net.minecraft.world.phys.Vec3;

import java.util.List;

public final class MarkerSmokeTest {
    private static final Vec3 EYE = new Vec3(0, 1.6, 0);
    private static final Vec3 TARGET = new Vec3(0, 1.6, 12);

    public static void main(String[] args) {
        check(false);
        check(true, puff(0, 5, 1));
        check(false, puff(0, -1, 1), puff(0, 13, 1), puff(2, 5, 1));
        check(false, puff(0, 4, 0.2f));
        check(true, puff(0, 4, 0.2f), puff(0, 6, 0.2f));
        MarkerSmoke smoke = new MarkerSmoke(List.of(puff(0, 5, 1)));
        if (smoke.obscures(EYE, new Vec3(7, 1.6, 12)) || smoke.obscures(EYE, EYE)) {
            throw new AssertionError("Smoke must intersect the line to this specific target");
        }
    }

    private static MarkerSmoke.Puff puff(double x, double z, float opacity) {
        return new MarkerSmoke.Puff(new Vec3(x, 1.6, z), 1, opacity);
    }

    private static void check(boolean expected, MarkerSmoke.Puff... puffs) {
        if (new MarkerSmoke(List.of(puffs)).obscures(EYE, TARGET) != expected) {
            throw new AssertionError("Unexpected smoke occlusion for " + List.of(puffs));
        }
    }
}
