package com.cdp.codpattern.app.match.extension;

import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/** Supplies a hit-time world vector from the victim towards an addon's damage origin. */
public interface DamageDirectionResolver {
    String id();

    default int order() {
        return 0;
    }

    /** Return empty for unrecognised sources. Resolvers run in catalog order before built-in sources. */
    Optional<Vec3> directionToSource(RoomId room, ServerPlayer victim, DamageSource source);
}
