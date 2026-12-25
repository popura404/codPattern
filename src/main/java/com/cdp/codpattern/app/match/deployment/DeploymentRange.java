package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import net.minecraft.core.BlockPos;

/** Stored corners plus evidence for changed horizontal positions. Manual height never changes the picked block. */
public record DeploymentRange(BlockPos first, BlockPos second, Hit firstHit, Hit secondHit) {
    public DeploymentRange {
        if (first != null) first = first.immutable();
        if (second != null) second = second.immutable();
    }

    public String validate() {
        if (first == null || second == null) return "incomplete";
        if (first.getX() == second.getX()) return "zero_x";
        if (first.getY() == second.getY()) return "zero_y";
        if (first.getZ() == second.getZ()) return "zero_z";
        if (!matches(first, firstHit) || !matches(second, secondHit)) return "range_invalid";
        return "";
    }

    private static boolean matches(BlockPos corner, Hit hit) {
        return hit == null || hit.valid() && corner.getX() == hit.block().getX() && corner.getZ() == hit.block().getZ();
    }
}
