package com.cdp.codpattern.adapter.forge.combat;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Resolves a source vector at impact. The common HUD pipeline projects it onto the horizontal plane. */
@Mod.EventBusSubscriber(modid = "codpattern")
public final class DamageDirectionSources {
    private static final TagKey<DamageType> TACZ_BULLETS =
            TagKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath("tacz", "bullets"));
    private static final Map<UUID, List<Blast>> BLASTS = new HashMap<>();

    private DamageDirectionSources() { }

    public static Optional<Vec3> resolve(ServerPlayer victim, DamageSource source) {
        Entity direct = source.getDirectEntity();
        boolean explosion = source.is(DamageTypeTags.IS_EXPLOSION);
        Vec3 center = findBlast(victim.getUUID(), victim.level().dimension(), victim.server.getTickCount(),
                source, explosion && direct != null ? direct.getUUID() : null);
        if (center != null || explosion) {
            if (center == null) center = source.sourcePositionRaw();
            // Vanilla fireworks deal splash damage themselves without posting Detonate.
            if (center == null && direct instanceof FireworkRocketEntity && direct.level() == victim.level()) {
                center = direct.position();
            }
            return center == null ? Optional.empty() : Optional.of(center.subtract(victim.position()));
        }
        if (direct != null && direct.level() == victim.level()) {
            if (direct instanceof Projectile && (source.is(DamageTypeTags.IS_PROJECTILE) || source.is(TACZ_BULLETS))) {
                Vec3 velocity = direct.getDeltaMovement();
                if (velocity.lengthSqr() > 0) return Optional.of(velocity.reverse());
            }
            if (direct instanceof LivingEntity && direct != victim && source.getEntity() == direct
                    && (source.is(DamageTypes.PLAYER_ATTACK) || source.is(DamageTypes.MOB_ATTACK)
                    || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO) || source.is(DamageTypes.STING)
                    || source.is(DamageTypes.SONIC_BOOM))) {
                return Optional.of(direct.position().subtract(victim.position()));
            }
            if (direct instanceof LightningBolt && source.is(DamageTypeTags.IS_LIGHTNING)) {
                return Optional.of(direct.position().subtract(victim.position()));
            }
        }
        return Optional.ofNullable(source.sourcePositionRaw()).map(point -> point.subtract(victim.position()));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDetonate(ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var explosion = event.getExplosion();
        Entity direct = explosion.getDirectSourceEntity();
        Blast blast = new Blast(level.dimension(), level.getServer().getTickCount(), explosion.getDamageSource(),
                direct == null || direct instanceof LivingEntity ? null : direct.getUUID(), explosion.getPosition());
        for (Entity affected : event.getAffectedEntities()) {
            if (affected instanceof ServerPlayer) rememberBlast(affected.getUUID(), blast);
        }
    }

    record Blast(ResourceKey<Level> level, int tick, DamageSource source, UUID direct, Vec3 center) { }

    static void rememberBlast(UUID victim, Blast blast) {
        BLASTS.computeIfAbsent(victim, ignored -> new ArrayList<>()).add(blast);
    }

    static Vec3 findBlast(UUID victim, ResourceKey<Level> level, int tick, DamageSource source, UUID direct) {
        List<Blast> candidates = BLASTS.get(victim);
        if (candidates == null) return null;
        Vec3 exact = null;
        Vec3 alias = null;
        boolean ambiguousExact = false;
        boolean ambiguousAlias = false;
        for (Blast blast : candidates) {
            if (blast.level() != level || blast.tick() != tick) continue;
            if (blast.source() == source) {
                if (exact != null && !exact.equals(blast.center())) ambiguousExact = true;
                exact = blast.center();
            }
            // LR Tactical makes a second DamageSource for hurt(), preserving the exploding grenade.
            if (direct != null && direct.equals(blast.direct())) {
                if (alias != null && !alias.equals(blast.center())) ambiguousAlias = true;
                alias = blast.center();
            }
        }
        if (exact != null) return ambiguousExact ? null : exact;
        return ambiguousAlias ? null : alias;
    }

    public static void endTick() {
        BLASTS.clear();
    }
}
