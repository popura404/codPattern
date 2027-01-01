package com.cdp.codpattern.app.match.deployment.api;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Layer;

/** Additional constraints on both sides, after built-in targeting. Return empty for success. */
@FunctionalInterface
public interface DeploymentPickPolicy {
    /** True only for box corners denoting the floor supporting the lowest playable layer. */
    default boolean floorBelow(Layer layer) { return false; }

    /** hit is null for FEET and final checks of retained geometry. Never load a chunk here. */
    String check(Level level, Layer layer, String anchor, BlockPos target, Hit hit);
}
