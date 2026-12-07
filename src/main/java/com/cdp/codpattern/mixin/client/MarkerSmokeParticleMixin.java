package com.cdp.codpattern.mixin.client;

import com.cdp.codpattern.client.MarkerSmoke;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Particle.class)
public abstract class MarkerSmokeParticleMixin implements MarkerSmoke.ParticleAccess {
    @Shadow protected float alpha;
    @Unique private boolean codpattern$smoke;

    @Override
    public void codpattern$markAsSmoke() {
        codpattern$smoke = true;
    }

    @Override
    public float codpattern$smokeOpacity() {
        return codpattern$smoke ? alpha : 0.0f;
    }
}
