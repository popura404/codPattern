package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.adapter.forge.combat.DamageDirectionSources;
import com.mojang.authlib.GameProfile;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.init.ModDamageTypes;
import com.tacz.guns.init.ModEntities;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

@GameTestHolder("cdp_damage_direction")
@PrefixGameTestTemplate(false)
public final class DamageDirectionSourceGameTests {
    private DamageDirectionSourceGameTests() { }

    @GameTest(template = "empty", templateNamespace = "cdp_damage_direction", batch = "damage_direction")
    public static void damageUsesImpactSource(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer victim = player(level, "direction-victim");
        ServerPlayer attacker = player(level, "direction-foe");
        victim.setPos(0, 2, 0);
        attacker.setPos(-4, 2, 0);
        var sources = level.damageSources();
        Vec3 west = new Vec3(-4, 0, 0);
        helper.assertTrue(DamageDirectionSources.resolve(victim, sources.playerAttack(attacker)).orElseThrow().equals(west),
                "direct melee points to this attacker");
        helper.assertTrue(DamageDirectionSources.resolve(victim, sources.playerAttack(victim)).isEmpty(),
                "self melee has no external direction");
        helper.assertTrue(DamageDirectionSources.resolve(victim, sources.thorns(attacker)).isEmpty(),
                "reflected damage is not a melee attack");
        helper.assertTrue(DamageDirectionSources.resolve(victim, sources.onFire()).isEmpty()
                && DamageDirectionSources.resolve(victim, sources.fall()).isEmpty(),
                "burning and falls have no direction");

        var arrow = new Arrow(level, attacker);
        arrow.setPos(victim.position());
        arrow.setDeltaMovement(0, -0.3, 2);
        Vec3 incoming = new Vec3(0, 0.3, -2);
        helper.assertTrue(DamageDirectionSources.resolve(victim, sources.arrow(arrow, attacker)).orElseThrow()
                .distanceToSqr(incoming) < 1.0e-10, "incoming velocity wins over projectile and shooter positions");
        var bullet = new EntityKineticBullet(ModEntities.BULLET.get(), level);
        bullet.setOwner(attacker);
        bullet.setPos(victim.position());
        bullet.setDeltaMovement(arrow.getDeltaMovement());
        for (boolean piercing : List.of(false, true)) {
            var shot = ModDamageTypes.Sources.bullet(level.registryAccess(), bullet, attacker, piercing);
            helper.assertTrue(DamageDirectionSources.resolve(victim, shot).orElseThrow().distanceToSqr(incoming) < 1.0e-10,
                    "TaCZ normal and armor-piercing damage use the bullet trajectory");
        }

        Vec3 center = new Vec3(4, 2, 0);
        Vec3 fromCenter = center.subtract(victim.position());
        var locatedArrow = new DamageSource(sources.arrow(arrow, attacker).typeHolder(), arrow, attacker, center);
        arrow.setDeltaMovement(0, -1, 0);
        helper.assertTrue(DamageDirectionSources.resolve(victim, locatedArrow).orElseThrow().horizontalDistanceSqr() == 0,
                "a vertical projectile has no planar direction even when a source position exists");
        arrow.setDeltaMovement(Vec3.ZERO);
        helper.assertTrue(DamageDirectionSources.resolve(victim, locatedArrow).orElseThrow().equals(fromCenter),
                "a stationary projectile can still supply an explicit origin");
        var grenade = new PrimedTnt(level, -1, 2, -1, victim);
        var explosion = new Explosion(level, grenade, center.x, center.y, center.z, 4, false, Explosion.BlockInteraction.KEEP);
        DamageDirectionSources.onDetonate(new ExplosionEvent.Detonate(level, explosion, List.of(victim)));
        helper.assertTrue(DamageDirectionSources.resolve(victim, explosion.getDamageSource()).orElseThrow().equals(fromCenter),
                "own explosion uses the center, even with a differently positioned direct entity");
        helper.assertTrue(DamageDirectionSources.resolve(victim, sources.explosion(grenade, victim)).orElseThrow().equals(fromCenter),
                "separately constructed grenade damage uses the corresponding detonation");
        helper.assertTrue(DamageDirectionSources.resolve(attacker, sources.explosion(grenade, victim)).isEmpty(),
                "unaffected player cannot reuse a detonation");
        helper.assertTrue(DamageDirectionSources.resolve(victim, sources.badRespawnPointExplosion(center)).orElseThrow().equals(fromCenter),
                "explicit source center works without a thrower or detonation event");
        helper.assertTrue(DamageDirectionSources.resolve(victim, new DamageSource(sources.generic().typeHolder(), center))
                .orElseThrow().equals(fromCenter), "an explicitly supplied origin works for other damage types");
        var warden = EntityType.WARDEN.create(level);
        warden.setPos(attacker.position());
        helper.assertTrue(DamageDirectionSources.resolve(victim, sources.sonicBoom(warden)).orElseThrow().equals(west),
                "sonic boom points to its emitter");
        var bolt = new LightningBolt(EntityType.LIGHTNING_BOLT, level);
        bolt.setPos(center);
        helper.assertTrue(DamageDirectionSources.resolve(victim, new DamageSource(sources.lightningBolt().typeHolder(), bolt))
                .orElseThrow().equals(fromCenter), "lightning with an explicit bolt entity points to the strike");
        if (ModList.get().isLoaded("lrtactical")) LrGrenade.check(helper);
        helper.succeed();
    }

    /** Keeping LR types here also lets the main-only test run with just the required TaCZ dependency. */
    private static final class LrGrenade {
        private static void check(GameTestHelper helper) {
            ServerLevel level = helper.getLevel();
            AtomicReference<Vec3> observed = new AtomicReference<>();
            var victim = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "grenade-probe")) {
                @Override
                public boolean hurt(DamageSource source, float damage) {
                    if (damage > 0) observed.set(DamageDirectionSources.resolve(this, source).orElse(null));
                    return damage > 0;
                }
            };
            Vec3 center = helper.absoluteVec(new Vec3(0.5, 3.5, 0.5));
            victim.setPos(center.add(0.5, 0, 0));
            var grenade = new me.xjqsh.lrtactical.entity.GrenadeEntity(victim, level, 1);
            grenade.setPos(center);
            grenade.setRadius(1);
            grenade.setDestroyBlocks(false);
            // Include the unconnected test player in this one detonation's normal Forge damage loop.
            Consumer<ExplosionEvent.Detonate> includeProbe = event -> {
                if (event.getExplosion().getDirectSourceEntity() == grenade) {
                    event.getAffectedEntities().clear();
                    event.getAffectedEntities().add(victim);
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGHEST, false, ExplosionEvent.Detonate.class, includeProbe);
            try {
                grenade.onDeath();
            } finally {
                MinecraftForge.EVENT_BUS.unregister(includeProbe);
            }
            helper.assertTrue(center.subtract(victim.position()).equals(observed.get()),
                    "live LR self-grenade damage resolves the center from CustomExplosion");
        }
    }

    private static ServerPlayer player(ServerLevel level, String name) {
        return new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
    }
}
