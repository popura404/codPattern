package com.cdp.codpattern.app.match.deployment.api;

import com.cdp.codpattern.app.match.deployment.DeploymentGateway;
import com.cdp.codpattern.app.match.deployment.DeploymentCreation;
import com.cdp.codpattern.app.match.deployment.DeploymentResult;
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
    /** Optional server-thread probe. Does not extend the lifetime or replace write-time validation. */
    public static boolean isCurrent(ServerPlayer player, Handle handle) {
        return DeploymentGateway.isCurrent(player, handle);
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

    public record Feet(UUID proof, net.minecraft.core.BlockPos position) {}
    public static Feet feet(ServerPlayer player, Handle handle, RoomId room) {
        return DeploymentGateway.feet(player,handle,room);
    }
    public static Feet feet(ServerPlayer player, Handle handle, RoomId room, String layer, String anchor) {
        return DeploymentGateway.feet(player,handle,room,layer,anchor);
    }
    /** Record a position acquired by a dedicated server-side tool after its native selection checks.
     * Use the returned proof in Edit.feet. The host checks the position again at commit. */
    public static Feet toolPoint(ServerPlayer player, Handle handle, RoomId room, String layer,
                                 String anchor, net.minecraft.core.BlockPos position) {
        return DeploymentGateway.toolPoint(player, handle, room, layer, anchor, position);
    }

    /** Callback runs on the server thread only for newly queued work that reaches execution.
     * Immediate errors, replays and cancelled sessions do not invoke it. */
    public static DeploymentResult save(ServerPlayer player, Handle handle, UUID operation, DeploymentDelta data,
            java.util.function.Consumer<DeploymentResult> callback) {
        return DeploymentGateway.save(player, handle, operation, data, callback);
    }
    public static DeploymentResult save(ServerPlayer player, Handle handle, UUID operation, DeploymentDelta delta) {
        return DeploymentGateway.save(player,handle,operation,delta);
    }
    public static String digest(DeploymentDelta delta) {
        return com.cdp.codpattern.network.map.DeploymentFrame.digest(
                com.cdp.codpattern.network.map.DeploymentDeltaWire.encode(delta));
    }
    public static DeploymentResult status(ServerPlayer player, Handle handle, RoomId room, UUID operation, String digest) {
        return DeploymentGateway.status(player, handle, room, operation, digest, false);
    }
    public static List<DeploymentProblem> problems(ServerPlayer player, Handle handle, UUID operation) {
        return DeploymentGateway.problems(player,handle,operation);
    }

    /** Callback runs on the server thread only for newly queued work that reaches execution.
     * Immediate errors, replays and cancelled sessions do not invoke it. */
    public static DeploymentResult create(ServerPlayer player, Handle handle, UUID operation, DeploymentCreation data,
            java.util.function.Consumer<DeploymentResult> callback) {
        return DeploymentGateway.create(player, handle, operation, data, callback);
    }
    public static DeploymentResult create(ServerPlayer player, Handle handle, UUID operation, DeploymentCreation request) {
        return DeploymentGateway.create(player, handle, operation, request);
    }
    public static String digest(DeploymentCreation request) {
        return com.cdp.codpattern.network.map.DeploymentFrame.digest(
                com.cdp.codpattern.network.map.DeploymentCommands.create(request));
    }
    public static DeploymentResult creationStatus(ServerPlayer player, Handle handle, RoomId room, UUID operation,
                                                  String digest) {
        return DeploymentGateway.status(player, handle, room, operation, digest, true);
    }
}
