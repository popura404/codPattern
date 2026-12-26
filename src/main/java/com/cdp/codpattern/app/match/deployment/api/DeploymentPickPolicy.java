package com.cdp.codpattern.app.match.deployment.api;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Layer;

/** Additional constraints on both sides, after built-in targeting. Return empty for success. */
@FunctionalInterface
public interface DeploymentPickPolicy {
    String check(Level level, Layer layer, String anchor, BlockPos target, Hit hit);
}
