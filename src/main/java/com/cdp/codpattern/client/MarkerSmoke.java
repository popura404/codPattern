package com.cdp.codpattern.client;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;

/** A tick-local snapshot of smoke that the client's particle engine is actually drawing. */
public final class MarkerSmoke {
    // Approximate the opaque core of a smoke sprite, excluding its transparent corners.
    private static final float CORE_RADIUS_SCALE = 0.8f;
    private static final double MIN_OBSCURING_OPACITY = 0.35;

    public interface EngineAccess {
        Map<ParticleRenderType, Queue<Particle>> codpattern$particleLayers();
    }

    public interface ParticleAccess {
        void codpattern$markAsSmoke();
        float codpattern$smokeOpacity();
    }

    record Puff(Vec3 center, float radius, float opacity) {}

    private final List<Puff> puffs;

    MarkerSmoke(List<Puff> puffs) {
        this.puffs = puffs;
    }

    public static boolean isSmokeType(ParticleType<?> type) {
        if (type == ParticleTypes.POOF || type == ParticleTypes.EXPLOSION) {
            return true;
        }
        ResourceLocation id = ForgeRegistries.PARTICLE_TYPES.getKey(type);
        if (id == null) {
            return false;
        }
        String path = id.getPath();
        return path.contains("smoke") || path.contains("fog") || path.contains("cloud");
    }

    static MarkerSmoke snapshot(ParticleEngine engine) {
        List<Puff> puffs = new ArrayList<>();
        for (Queue<Particle> layer : ((EngineAccess) engine).codpattern$particleLayers().values()) {
            for (Particle particle : layer) {
                float opacity = ((ParticleAccess) particle).codpattern$smokeOpacity();
                if (opacity > 0 && particle.isAlive() && particle instanceof SingleQuadParticle sprite) {
                    float radius = sprite.getQuadSize(1.0f) * CORE_RADIUS_SCALE;
                    if (radius > 0) {
                        puffs.add(new Puff(particle.getPos(), radius, Math.min(1.0f, opacity)));
                    }
                }
            }
        }
        return new MarkerSmoke(puffs);
    }

    boolean obscures(Vec3 eye, Vec3 target) {
        if (puffs.isEmpty()) return false;
        Vec3 ray = target.subtract(eye);
        double lengthSqr = ray.lengthSqr();
        if (lengthSqr < 1.0e-8) return false;

        double transmission = 1.0;
        for (Puff puff : puffs) {
            Vec3 offset = puff.center().subtract(eye);
            double fraction = offset.dot(ray) / lengthSqr;
            if (fraction < 0 || fraction >= 1) continue;
            double radiusSqr = (double) puff.radius() * puff.radius();
            double missSqr = Math.max(0, offset.lengthSqr() - fraction * fraction * lengthSqr);
            if (missSqr >= radiusSqr) continue;
            double coverage = 1.0 - missSqr / radiusSqr;
            transmission *= 1.0 - puff.opacity() * coverage;
            if (1.0 - transmission >= MIN_OBSCURING_OPACITY) return true;
        }
        return false;
    }
}
