package com.cdp.codpattern.mixin.tacz;

import com.cdp.codpattern.compat.tacz.event.TdmOpeningGunfire;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.entity.shooter.LivingEntityShoot;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Supplier;

@Mixin(value = LivingEntityShoot.class, remap = false)
abstract class LivingEntityShootMixin {
    @Shadow @Final private LivingEntity shooter;

    // TaCZ can chamber a round before it posts GunShootEvent.
    @Inject(method = "shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;J)Lcom/tacz/guns/api/entity/ShootResult;",
            at = @At("HEAD"), cancellable = true)
    private void codpattern$checkOpening(Supplier<Float> pitch, Supplier<Float> yaw, long timestamp,
                                        CallbackInfoReturnable<ShootResult> result) {
        if (TdmOpeningGunfire.blocked(shooter)) {
            result.setReturnValue(ShootResult.FORGE_EVENT_CANCEL);
        }
    }
}
