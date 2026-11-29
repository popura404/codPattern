package com.cdp.codpattern.adapter.forge.combat;

import net.minecraft.core.Holder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

public final class DamageDirectionSourcesCompatTest {
    private DamageDirectionSourcesCompatTest() { }

    public static void main(String[] args) {
        UUID victim = UUID.randomUUID();
        UUID grenade = UUID.randomUUID();
        var type = Holder.direct(new DamageType("test", 0));
        DamageSource first = new DamageSource(type);
        DamageSource second = new DamageSource(type);
        DamageSource clone = new DamageSource(type);
        Vec3 east = new Vec3(7, 1, 0);
        Vec3 west = new Vec3(-7, 1, 0);
        int tick = 27;
        try {
            var blast = new DamageDirectionSources.Blast(Level.OVERWORLD, tick, first, grenade, east);
            DamageDirectionSources.rememberBlast(victim, blast);
            DamageDirectionSources.rememberBlast(victim,
                    new DamageDirectionSources.Blast(Level.OVERWORLD, tick, second, null, west));
            require(east.equals(DamageDirectionSources.findBlast(victim, Level.OVERWORLD, tick, first, null)),
                    "first explosion center");
            require(west.equals(DamageDirectionSources.findBlast(victim, Level.OVERWORLD, tick, second, null)),
                    "unowned second explosion with same recipient and tick");
            require(east.equals(DamageDirectionSources.findBlast(victim, Level.OVERWORLD, tick, clone, grenade)),
                    "LR Tactical clone matched by direct grenade");
            require(null == DamageDirectionSources.findBlast(victim, Level.OVERWORLD, tick, clone, null),
                    "projectile direct hit cannot take an earlier blast center");
            require(null == DamageDirectionSources.findBlast(UUID.randomUUID(), Level.OVERWORLD, tick, first, grenade),
                    "recipient isolation");
            require(null == DamageDirectionSources.findBlast(victim, Level.NETHER, tick, first, grenade),
                    "dimension isolation");
            require(null == DamageDirectionSources.findBlast(victim, Level.OVERWORLD, tick + 1, first, grenade),
                    "tick isolation");
            DamageDirectionSources.rememberBlast(victim,
                    new DamageDirectionSources.Blast(Level.OVERWORLD, tick, second, grenade, west));
            require(null == DamageDirectionSources.findBlast(victim, Level.OVERWORLD, tick, clone, grenade),
                    "ambiguous clone stays unknown");
            require(west.equals(DamageDirectionSources.findBlast(victim, Level.OVERWORLD, tick, second, grenade)),
                    "exact source takes precedence over ambiguous grenade");
            DamageDirectionSources.rememberBlast(victim,
                    new DamageDirectionSources.Blast(Level.OVERWORLD, tick, first, grenade, west));
            require(null == DamageDirectionSources.findBlast(victim, Level.OVERWORLD, tick, first, grenade),
                    "ambiguous reused source stays unknown");
        } finally {
            DamageDirectionSources.endTick();
        }
        require(null == DamageDirectionSources.findBlast(victim, Level.OVERWORLD, tick, first, grenade),
                "tick END releases all records");
        System.out.println("PASS damage direction explosion matching");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
