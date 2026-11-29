package com.cdp.codpattern.fixture.direction;

import com.cdp.codpattern.adapter.forge.combat.DamageDirections;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.extension.DamageDirectionResolver;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.Optional;

/** Loaded only in integration tests, as a separate Forge mod alongside the main mod. */
@Mod("direction_test")
public final class DirectionTestAddon implements DamageDirectionResolver {
    public DirectionTestAddon() {
        ModeModules.contribute(new ModeModule() {
            @Override public ResourceLocation id() { return ResourceLocation.fromNamespaceAndPath("direction_test", "sources"); }
            @Override public List<GameModeDefinition> definitions() { return List.of(); }
            @Override public List<DamageDirectionResolver> damageDirectionResolvers() { return List.of(DirectionTestAddon.this); }
        });
    }

    @Override public String id() { return "direction_test:located_magic"; }

    private static final class LocatedMagic extends DamageSource {
        private final Vec3 center;

        LocatedMagic(ServerPlayer victim, Vec3 center) {
            super(victim.damageSources().magic().typeHolder());
            this.center = center;
        }
    }

    public static void applyLocatedMagic(ServerPlayer victim, Vec3 origin) {
        victim.hurt(new LocatedMagic(victim, origin), 1.0F);
    }

    public static void applyDirectHit(ServerPlayer victim, Vec3 origin) {
        float before = victim.getHealth();
        victim.setHealth(before - 1.0F);
        if (victim.getHealth() < before) {
            DamageDirections.reportFromPoint(victim, origin);
        }
    }

    @Override
    public Optional<Vec3> directionToSource(RoomId room, ServerPlayer victim, DamageSource source) {
        if (source instanceof LocatedMagic magic) {
            return Optional.of(magic.center.subtract(victim.position()));
        }
        return Optional.empty();
    }
}
