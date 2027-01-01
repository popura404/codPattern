package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.adapter.forge.network.DeploymentChannel;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentSessionService.Session;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentAction.Scope;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.cdp.codpattern.network.map.DeploymentFrame;
import com.cdp.codpattern.network.map.DeploymentPages;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;
import java.util.UUID;

/** Server-side authorization of a single child of an existing, negotiated workbench. */
public final class DeploymentContent {
    private DeploymentContent() {}

    private record Selection(UUID id, RoomId room, boolean inside, String revision) {}

    static final class Active {
        final DeploymentAction action;
        final DeploymentContentPolicy policy;
        DeploymentContext context;
        Selection selection;
        String definition;
        int writeTick = Integer.MIN_VALUE;
        int checked;

        Active(DeploymentAction action, DeploymentContentPolicy policy, DeploymentContext context) {
            this.action = action;
            this.policy = policy;
            this.context = context;
        }
    }

    private static void require(boolean valid) {
        if (!valid) throw new SecurityException("denied");
    }

    static UUID open(Session s, DeploymentPages.Open request) {
        require(s.grant.kind() == ToolKind.DEPLOYMENT && s.extension.page == null);
        DeploymentGateway.ensure(s, request.mode(), Access.READ);
        var provider = ModeModules.catalog().deploymentProvider(request.mode())
                .orElseThrow(() -> new SecurityException("denied"));
        require(provider.descriptor().mode().equals(request.mode()));
        var action = provider.contentActions().stream().filter(a -> a.id().equals(request.action()))
                .findFirst().orElseThrow(() -> new SecurityException("denied"));
        DeploymentGateway.ensure(s, request.mode(), action.access());
        var base = s.extension.base;
        var room = request.room();
        if (action.scope() == Scope.GLOBAL) {
            require(room == null && request.revision().isEmpty());
        } else {
            require(base != null && base.room().equals(room) && base.revision().equals(request.revision()));
        }
        DeploymentData.Element element = null;
        if (action.scope() == Scope.ELEMENT) {
            element = base.elements().stream().filter(e -> e.layer().equals(action.layer())
                    && e.id().equals(request.element())).findFirst().orElseThrow(() -> new SecurityException("denied"));
        } else require(request.element().isEmpty());
        var context = new DeploymentContext(UUID.randomUUID(), request.mode(), action.id(), room, request.revision(), element);
        var page = new Active(action, provider.contentPolicy(), context);
        if (room != null && action.access() == Access.SAVE) page.definition = definition(s, room);
        check(s, page, room, action.access() == Access.SAVE, false);
        s.extension.page = page;
        s.extension.positions.clear();
        s.baseline = null;
        s.writes.fragments.reset();
        DeploymentChannel.cancelSelection(s.owner);
        return context.id();
    }

    // An auxiliary-file publication cannot adopt a concurrent edit of map.json, including
    // opaque fields and management data which are absent from the deployment snapshot.
    private static String definition(Session s, RoomId room) {
        var storage = ServerMapStorage.get(s.owner.server);
        var registration = storage.migration().registration(room.gameType());
        require(registration != null);
        try {
            return StorageFiles.digest(storage.paths().map(registration.directory(), room.mapName()).resolve("map.json"));
        } catch (java.io.IOException unavailable) {
            throw new SecurityException("denied", unavailable);
        }
    }

    /** Check the enclosing action AND the concrete target. A global grant alone never authorizes a map. */
    private static DeploymentView check(Session s, Active page, RoomId target, boolean write, boolean published) {
        var context = page.context;
        String mode = context.mode();
        require(s.grant.kind() == ToolKind.DEPLOYMENT && (!write || page.action.access() == Access.SAVE));
        DeploymentGateway.ensure(s, mode, page.action.access());
        DeploymentGateway.ensure(s, mode, Access.READ);
        boolean global = page.action.scope() == Scope.GLOBAL;
        if (!global) require(context.room().equals(target));
        if (global) {
            var storage = ServerMapStorage.get(s.owner.server);
            if (write) require(!storage.blocked(mode) && !storage.managementUnavailable(mode)
                    && storage.migration().registration(mode) != null);
            require(page.policy.allows(s.owner, page.action, null, write));
            if (target == null) return null;
        }
        require(target != null && mode.equals(target.gameType()));
        require(page.policy.allows(s.owner, page.action, target, write));
        var current = DeploymentGateway.capture(s, target, global);
        if (write) require(current.blocked().isEmpty());
        if (!global) {
            var base = s.extension.base;
            require(base != null && base.room().equals(target) && context.revision().equals(base.revision()));
            if (!published) require(base.equals(current));
            else require(definition(s, target).equals(page.definition)
                    && base.fingerprint().equals(current.fingerprint()) && base.elements().equals(current.elements())
                    && base.first().equals(current.first()) && base.second().equals(current.second()));
        }
        return current;
    }

    /** Call before every content request and again on the server thread before publishing a delayed write. */
    public static Optional<DeploymentContext> authorize(ServerPlayer player, UUID page, ResourceLocation action,
                                                        RoomId target, boolean write) {
        if (player == null || !player.server.isSameThread()) return Optional.empty();
        var session = DeploymentSessionService.find(player);
        var active = session == null ? null : session.extension.page;
        if (active == null || !active.context.id().equals(page) || !active.context.action().equals(action)
                || write && active.action.access() != Access.SAVE
                || active.context.room() != null && !active.context.room().equals(target)
                || target != null && !active.context.mode().equals(target.gameType())) return Optional.empty();
        try {
            check(session, active, target, write, false);
            session.touched = player.server.getTickCount();
            if (write) active.writeTick = session.touched;
            return Optional.of(active.context);
        } catch (RuntimeException unavailable) {
            // A bad target of a global request must not close the entire workspace.
            if (active.context.room() != null || target == null) end(session, true);
            return Optional.empty();
        }
    }

    /**
     * Expire a stalled content upload on the server thread. Keep the exact object returned by
     * authorize when the upload began. A delayed timeout cannot terminate a newer page or
     * revision, refresh a grant, or cancel a transaction that has already reached the journal.
     */
    public static boolean expire(ServerPlayer player, DeploymentContext previous) {
        if (player == null || previous == null || !player.server.isSameThread()) return false;
        var session = DeploymentSessionService.find(player);
        var page = session == null ? null : session.extension.page;
        if (page == null || page.context != previous) return false;
        end(session, true);
        return true;
    }

    /** A synchronous, already-authorized auxiliary-file commit may advance its own room revision only. */
    public static boolean committed(ServerPlayer player, DeploymentContext previous) {
        if (player == null || !player.server.isSameThread()) return false;
        var s = DeploymentSessionService.find(player);
        var page = s == null ? null : s.extension.page;
        if (page == null || page.context != previous || page.writeTick != player.server.getTickCount()) return false;
        page.writeTick = Integer.MIN_VALUE;
        try {
            var fresh = check(s, page, previous.room(), true, true);
            if (fresh != null) {
                s.extension.base = fresh;
                page.context = new DeploymentContext(previous.id(), previous.mode(), previous.action(), previous.room(),
                        fresh.revision(), previous.element());
            }
            page.selection = null;
            return true;
        } catch (RuntimeException failed) {
            end(s, true);
            return false;
        }
    }

    private static Active active(Session s, UUID id) {
        var page = s.extension.page;
        require(page != null && page.context.id().equals(id));
        return page;
    }

    private static DeploymentView target(Session s, Active page, RoomId room, boolean inside) {
        require(page.action.picking());
        var view = check(s, page, room, page.action.access() == Access.SAVE, false);
        require(view != null && view.dimension().equals(s.grant.dimension()));
        require(inside || page.policy.allowOutside(s.owner, page.action, room));
        return view;
    }

    static UUID start(Session s, DeploymentPages.Target request) {
        var page = active(s, request.page());
        var view = target(s, page, request.room(), request.inside());
        var selection = new Selection(UUID.randomUUID(), request.room(), request.inside(), view.revision());
        page.selection = selection;
        return selection.id();
    }

    /** Only an authenticated, verified hit outside the requested map returns empty. */
    static Optional<BlockPos> pick(Session s, DeploymentPages.Pick request) {
        var page = active(s, request.page());
        var selection = page.selection;
        require(selection != null && selection.id().equals(request.target()));
        var view = target(s, page, selection.room(), selection.inside());
        require(selection.revision().equals(view.revision()));
        var hit = request.hit();
        var pos = hit.block();
        require(hit.origin().distanceToSqr(s.owner.getEyePosition()) <= 1.0
                && pos.getCenter().distanceToSqr(s.owner.position()) <= 256 * 256
                && DeploymentPicking.verify(s.owner, hit, false).isEmpty());
        if (selection.inside() && !net.minecraft.world.level.levelgen.structure.BoundingBox
                .fromCorners(view.first(), view.second()).isInside(pos)) return Optional.empty();
        return Optional.of(pos);
    }

    static void stop(Session s, DeploymentPages.Stop request) {
        var page = active(s, request.page());
        require(page.selection != null && page.selection.id().equals(request.target()));
        page.selection = null;
    }

    static void close(Session s, UUID id) {
        active(s, id);
        end(s, false);
    }

    static void tick(Session s, int now) {
        var page = s.extension.page;
        if (page == null || now - page.checked < 40) return;
        page.checked = now;
        try {
            check(s, page, page.context.room(), page.action.access() == Access.SAVE, false);
        } catch (RuntimeException invalid) {
            end(s, true);
        }
    }

    static void end(Session s, boolean notify) {
        var page = s.extension.page;
        if (page == null) return;
        s.extension.page = null;
        s.extension.base = null;
        s.extension.positions.clear();
        s.extension.upload.reset();
        try {
            page.policy.closed(s.owner, page.context);
        } catch (RuntimeException | LinkageError failure) {
            LogUtils.getLogger().warn("Cannot release deployment content {}", page.action.id(), failure);
        }
        if (notify && s.owner.connection == s.connection && s.connection.connection.isConnected()) {
            for (var frame : DeploymentFrame.split(s.grant.session(), page.context.id(), Math.max(1, s.sequence),
                    "page_end", new byte[0])) DeploymentChannel.reply(s.owner, frame);
        }
    }
}
