package com.cdp.codpattern.app.match.deployment.api;

import com.cdp.codpattern.app.match.deployment.DeploymentGateway;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import java.util.*;

/** Server-thread facade. No untrusted item or authority flags are accepted. */
public final class DeploymentAccess {
    private DeploymentAccess() {}
    public record Handle(UUID session, UUID world, String dimension) {}
    public record Capability(String mode, String fingerprint, Set<DeploymentDescriptor.Access> access) {
        public Capability { access = Set.copyOf(access); }
    }

    public static Optional<Handle> open(ServerPlayer player, ResourceLocation binding, InteractionHand hand) {
        return DeploymentGateway.open(player, binding, hand);
    }
    public static List<Capability> catalog(ServerPlayer player, Handle handle) {
        return DeploymentGateway.catalog(player, handle);
    }
    public static DeploymentView read(ServerPlayer player, Handle handle, RoomId room) {
        return DeploymentGateway.read(player, handle, room);
    }
    public static void close(ServerPlayer player, Handle handle) {
        DeploymentGateway.close(player, handle);
    }
}
