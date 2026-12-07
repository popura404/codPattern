package com.cdp.codpattern.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

final class MarkerAim {
    private MarkerAim() {}

    @Nullable
    static EntityHitResult pick(Minecraft minecraft, LocalPlayer viewer, double maxDistance) {
        if (minecraft.hitResult instanceof EntityHitResult hit) {
            return viewer.getEyePosition().distanceToSqr(hit.getLocation()) <= maxDistance * maxDistance ? hit : null;
        }
        if (minecraft.getCameraEntity() != viewer) {
            return null;
        }

        // Vanilla's interaction pick ends at reach. Extend the same sightline only as far as the first block.
        Vec3 start = viewer.getEyePosition();
        Vec3 end = viewer.pick(maxDistance, 1.0F, false).getLocation();
        double distanceSqr = start.distanceToSqr(end);
        if (distanceSqr == 0.0D) {
            return null;
        }

        AABB search = viewer.getBoundingBox().expandTowards(end.subtract(start)).inflate(1.0D);
        return ProjectileUtil.getEntityHitResult(viewer, start, end, search,
                entity -> !entity.isSpectator() && entity.isPickable(), distanceSqr);
    }
}
