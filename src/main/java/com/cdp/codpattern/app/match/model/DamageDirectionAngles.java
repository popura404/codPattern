package com.cdp.codpattern.app.match.model;

import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Optional;
import java.util.function.ToDoubleFunction;

/** Minecraft world yaw increases from south towards west. */
public final class DamageDirectionAngles {
    public static final float MERGE_DEGREES = 25.0F;

    private DamageDirectionAngles() {}

    public static Optional<Float> worldYaw(Vec3 towardsSource) {
        if (towardsSource == null || !Double.isFinite(towardsSource.x)
                || !Double.isFinite(towardsSource.y) || !Double.isFinite(towardsSource.z)) {
            return Optional.empty();
        }
        double horizontal = Math.hypot(towardsSource.x, towardsSource.z);
        if (horizontal < 1.0e-6 || horizontal < Math.abs(towardsSource.y) * 1.0e-6) {
            return Optional.empty();
        }
        return Optional.of((float) Math.toDegrees(Math.atan2(-towardsSource.x, towardsSource.z)));
    }

    public static float separation(float a, float b) {
        return (float) Math.abs(Math.IEEEremainder((double) a - b, 360.0));
    }

    public static <T> int closest(List<T> entries, ToDoubleFunction<T> yawOf, float worldYaw) {
        float smallest = MERGE_DEGREES;
        int closest = -1;
        for (int index = 0; index < entries.size(); index++) {
            float difference = separation((float) yawOf.applyAsDouble(entries.get(index)), worldYaw);
            if (difference <= smallest) {
                smallest = difference;
                closest = index;
            }
        }
        return closest;
    }
}
