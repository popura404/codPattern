package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.ModeModules;
import net.minecraft.core.BlockPos;

import java.nio.charset.StandardCharsets;

/** Preserve the original surfaces for authoritative picking, even when the Y bounds are overridden. */
public record DeploymentCreation(String mode, String name, Hit first, Hit second, Integer minY, Integer maxY) {
    public BlockPos a() { return adjusted(first, minY); }
    public BlockPos b() { return adjusted(second, maxY); }

    private static BlockPos adjusted(Hit hit, Integer y) {
        if (hit == null) return null;
        var pos = hit.block();
        return y == null ? pos : new BlockPos(pos.getX(), y, pos.getZ());
    }

    public String validate() {
        if (mode == null || ModeModules.catalog().deploymentProvider(mode).map(p -> p.descriptor())
                .filter(d -> d.mode().equals(mode) && d.create()).isEmpty())
            return "unsupported";
        if (first == null || second == null || !first.valid() || !second.valid()) return "incomplete";
        if ((minY == null) != (maxY == null) || minY != null && minY > maxY) return "invalid_height";
        var a = a();
        var b = b();
        if (a.getX() == b.getX()) return "zero_x";
        if (a.getZ() == b.getZ()) return "zero_z";
        if (a.getY() == b.getY()) return "zero_y";
        if (name == null || name.isBlank() || name.codePoints().anyMatch(Character::isISOControl)) return "bad_name";
        var trimmed = name.trim();
        return trimmed.length() > 64 || trimmed.getBytes(StandardCharsets.UTF_8).length > 100
                || !StandardCharsets.UTF_8.newEncoder().canEncode(trimmed) ? "bad_name" : "";
    }
}
