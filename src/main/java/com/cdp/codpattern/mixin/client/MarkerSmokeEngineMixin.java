package com.cdp.codpattern.mixin.client;

import com.cdp.codpattern.client.MarkerSmoke;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.core.particles.ParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.Queue;

@Mixin(ParticleEngine.class)
public abstract class MarkerSmokeEngineMixin implements MarkerSmoke.EngineAccess {
    @Override
    @Accessor("particles")
    public abstract Map<ParticleRenderType, Queue<Particle>> codpattern$particleLayers();

    @Inject(method = "createParticle", at = @At("RETURN"))
    private void codpattern$identifySmoke(ParticleOptions options, double x, double y, double z,
            double dx, double dy, double dz, CallbackInfoReturnable<Particle> callback) {
        Particle particle = callback.getReturnValue();
        if (particle != null && MarkerSmoke.isSmokeType(options.getType())) {
            ((MarkerSmoke.ParticleAccess) particle).codpattern$markAsSmoke();
        }
    }
}
