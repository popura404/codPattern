package com.cdp.codpattern.mixin;

import com.cdp.codpattern.app.match.deployment.DeploymentWorldGuard;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;

/** Both loaders handle world read failures here, before any chunks are loaded or saved. */
@Mixin(LevelStorageSource.LevelStorageAccess.class)
abstract class LevelFacilityGuardMixin {
    @Inject(method = "readAdditionalLevelSaveData", at = @At("HEAD"), remap = false, require = 1)
    private void codpattern$beginMappingCheck(CallbackInfo ci) {
        DeploymentWorldGuard.beginRead();
    }

    @Inject(method = "readAdditionalLevelSaveData", at = @At("RETURN"), remap = false, require = 1)
    private void codpattern$checkFacilityMappings(CallbackInfo ci) throws IOException {
        var level = (LevelStorageSource.LevelStorageAccess) (Object) this;
        DeploymentWorldGuard.finishRead(level.getLevelPath(LevelResource.ROOT));
    }
}
