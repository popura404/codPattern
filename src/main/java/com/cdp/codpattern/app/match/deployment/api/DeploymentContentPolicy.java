package com.cdp.codpattern.app.match.deployment.api;

import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.server.level.ServerPlayer;

/** Server thread. Implementations must be side-effect-free except for releasing their own page state. */
@FunctionalInterface
public interface DeploymentContentPolicy {
    /** A global action is checked with null, then separately with each referenced target. */
    boolean allows(ServerPlayer player, DeploymentAction action, RoomId target, boolean write);

    /** Explicit opt-in for source geometry outside a room. This never relaxes world or distance checks. */
    default boolean allowOutside(ServerPlayer player, DeploymentAction action, RoomId target) { return false; }

    /** Release action-specific uploads and temporary state, including on revocation or disconnection. */
    default void closed(ServerPlayer player, DeploymentContext context) {}
}
