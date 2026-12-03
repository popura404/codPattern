package com.cdp.codpattern.mixin.tacz;

import com.cdp.codpattern.compat.tacz.event.TdmOpeningGunfire;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.client.gameplay.LocalPlayerShoot;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LocalPlayerShoot.class, remap = false)
abstract class LocalPlayerShootMixin {
    @Shadow @Final private LocalPlayer player;

    @Inject(method = "shoot()Lcom/tacz/guns/api/entity/ShootResult;", at = @At("HEAD"), cancellable = true)
    private void codpattern$checkOpening(CallbackInfoReturnable<ShootResult> result) {
        if (TdmOpeningGunfire.blocked(player)) {
            result.setReturnValue(ShootResult.FORGE_EVENT_CANCEL);
        }
    }
}
