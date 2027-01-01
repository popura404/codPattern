package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.deployment.DeploymentDiagnostics.Reason;
import com.cdp.codpattern.adapter.forge.network.DeploymentChannel;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.network.map.DeploymentPage;
import com.cdp.codpattern.network.map.LegacyToolBinding;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapToolReply;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.common.item.SpawnPointTool;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

import static com.cdp.codpattern.network.map.MapToolRequest.Action.*;

/** Server-thread only. Sessions never reserve a map while a player is browsing or drafting. */
@Mod.EventBusSubscriber(modid = "codpattern")
public final class DeploymentSessionService {
    private static final Map<MinecraftServer, Map<UUID, Session>> ACTIVE = new IdentityHashMap<>();
    private static final Map<UUID, Window> WINDOWS = new HashMap<>();
    private static final int TIMEOUT = 20 * 60 * 30;
    private record Window(int tick, int count) {}

    static final class Session {
        final ServerPlayer owner;
        final ToolGrant grant;
        final ItemStack openedStack;
        final ServerGamePacketListenerImpl connection;
        final DeploymentGateway.State extension = new DeploymentGateway.State();
        boolean oldHandleSeen;
        UUID managementWindow;
        long sequence;
        int touched;
        DeploymentSnapshot baseline;
        final DeploymentWrites writes = new DeploymentWrites();

        Session(ServerPlayer owner, ToolGrant grant) {
            this.owner = owner;
            this.grant = grant;
            connection = owner.connection;
            var hand = grant.source().hand();
            openedStack = hand == null ? null : owner.getItemInHand(hand);
            touched = owner.server.getTickCount();
        }
    }

    private DeploymentSessionService() {}

    public static boolean authorized(ServerPlayer player, ToolKind kind, ToolSource source) {
        if (player == null || !player.isAlive() || !ToolAccessHelper.hasAdminAccess(player)
                || player.connection == null || !player.connection.connection.isConnected()) return false;
        return source.matches(player, kind);
    }

    static void install(Session session) {
        var old = ACTIVE.computeIfAbsent(session.owner.server, server -> new HashMap<>())
                .put(session.owner.getUUID(), session);
        if (old != null) invalidate(old, Reason.REPLACED);
        if (old == null || old.owner != session.owner) DeploymentChannel.cancel(session.owner);
    }

    private static Reason invalidReason(Session session) {
        var player = session.owner;
        if (session.connection == null || player.connection != session.connection
                || !session.connection.connection.isConnected()) return Reason.DISCONNECTED;
        if (!player.isAlive()) return Reason.DEATH;
        // Identical item IDs in different slots can carry unrelated legacy selections.
        if (session.openedStack != null && player.getItemInHand(session.grant.source().hand()) != session.openedStack)
            return Reason.ITEM;
        if (player.server.getTickCount() - session.touched > TIMEOUT) return Reason.TIMEOUT;
        if (!session.grant.dimension().equals(player.level().dimension().location().toString())) return Reason.DIMENSION;
        if (!session.grant.world().equals(ToolWorldIdentity.get(player.server))) return Reason.WORLD;
        if (!ToolAccessHelper.hasAdminAccess(player)) return Reason.PERMISSION;
        return session.grant.source().matches(player, session.grant.kind()) ? null : Reason.SOURCE;
    }

    static Session find(ServerPlayer player) {
        var session = ACTIVE.getOrDefault(player.server, Map.of()).get(player.getUUID());
        if (session == null || session.owner != player) return null;
        var reason = invalidReason(session);
        if (reason != null) {
            ACTIVE.get(player.server).remove(player.getUUID(), session);
            invalidate(session, reason);
            return null;
        }
        return session;
    }

    /** The current server grant, never a client-selected catalog identifier. */
    public static UUID authorizedSession(ServerPlayer player) {
        var session = find(player);
        return session == null ? null : session.grant.session();
    }

    public static boolean visible(ServerPlayer player, String mode) {
        return DeploymentSources.allows(find(player), mode, Access.READ);
    }

    public static boolean editing(ServerPlayer player) {
        var session = find(player);
        return session != null && session.grant.kind() == ToolKind.DEPLOYMENT;
    }

    public static boolean permits(ServerPlayer player, MapAdminRequestPacket.Operation op) {
        var session = find(player);
        if (session == null || session.extension.page != null) return false;
        if (session.grant.kind() != ToolKind.MANAGEMENT && op != MapAdminRequestPacket.Operation.LIST) return false;
        session.touched = player.server.getTickCount();
        return true;
    }

    /** Protocol 26 uses a per-window correlation id. Never carry it over to a replacement grant. */
    public static boolean permits(ServerPlayer player, MapAdminRequestPacket request) {
        var session = find(player);
        if (session == null || session.extension.page != null) return false;
        var op = request.operation();
        if (session.grant.kind() == ToolKind.MANAGEMENT) {
            if (op == MapAdminRequestPacket.Operation.LIST && request.offset() == 0 && session.managementWindow == null)
                session.managementWindow = request.session();
            switch (op) {
                case RENAME, DELETE, FORCE_END, SAVE_DEFAULTS, SAVE_END_POINT, DELETE_RETRY, DELETE_CANCEL -> {
                    if (!request.session().equals(session.grant.session())
                            && !request.session().equals(session.managementWindow)) return false;
                }
                default -> { }
            }
        }
        return permits(player, op);
    }

    static boolean limit(ServerPlayer player) {
        int now = player.server.getTickCount();
        var window = WINDOWS.compute(player.getUUID(), (id, previous) ->
                previous == null || now - previous.tick() >= 20 ? new Window(now, 1)
                        : new Window(previous.tick(), previous.count() + 1));
        return window.count() <= 8;
    }

    public static void receive(ServerPlayer player, MapToolRequest request) {
        if (!player.server.isSameThread()) throw new IllegalStateException("Map tool request off server thread");
        var sessions = ACTIVE.computeIfAbsent(player.server, server -> new HashMap<>());
        var session = sessions.get(player.getUUID());
        if (request.action() == CLOSE) {
            if (session != null && session.owner == player && session.grant.session().equals(request.token())) {
                sessions.remove(player.getUUID());
                DeploymentContent.end(session, false);
                DeploymentChannel.cancel(player);
            }
            return;
        }
        if (!limit(player)) {
            error(player, request, "rate_limited");
            return;
        }
        try {
            if (request.action() == OPEN) {
                if (!authorized(player, request.kind(), request.source())
                        || session != null && session.extension.page != null && session == find(player)) {
                    error(player, request, "denied");
                    return;
                }
                var grant = new ToolGrant(UUID.randomUUID(), request.kind(), request.source(),
                        player.level().dimension().location().toString(), ToolWorldIdentity.get(player.server));
                install(new Session(player, grant));
                ModNetworkChannel.sendToPlayer(new MapToolReply(request.token(), request.sequence(), grant, ""), player);
                return;
            }
            if (session == null || session != find(player) || !session.grant.session().equals(request.token())
                    || session.grant.kind() != ToolKind.DEPLOYMENT || request.kind() != session.grant.kind()
                    || request.source() != session.grant.source()) {
                error(player, request, "expired");
                return;
            }
            if (session.extension.page != null || session.writes.pendingOrder() != Long.MAX_VALUE
                    || !DeploymentSources.allows(session, request.room().gameType(), Access.READ)
                    || DeploymentSchema.find(request.room().gameType()).isEmpty()) {
                error(player, request, "denied");
                return;
            }
            if (request.sequence() <= session.sequence) {
                error(player, request, "stale");
                return;
            }
            session.touched = player.server.getTickCount();
            session.sequence = request.sequence();
            session.writes.fragments.reset();
            session.baseline = null;
            session.extension.base = null;
            session.extension.positions.clear();
            session.extension.upload.reset();
            DeploymentChannel.cancelSelection(player);
            var snapshot = DeploymentSnapshot.capture(player.server, request.room());
            if (!snapshot.dimension().isEmpty() && !snapshot.dimension().equals(session.grant.dimension())) {
                snapshot = new DeploymentSnapshot(snapshot.room(), snapshot.revision(), snapshot.dimension(),
                        snapshot.first(), snapshot.second(), snapshot.teams(), snapshot.points(), "wrong_dimension",
                        snapshot.endConfigured());
            }
            var pages = DeploymentPage.split(request.token(), request.sequence(), snapshot);
            session.baseline = snapshot;
            for (var page : pages) ModNetworkChannel.sendToPlayer(page, player);
        } catch (IllegalArgumentException failure) {
            error(player, request, "Deployment snapshot too large".equals(failure.getMessage()) ? "too_large" : "invalid_target");
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("Cannot open map tool or read {}", request.room(), failure);
            error(player, request, "error");
        }
    }

    private static void error(ServerPlayer player, MapToolRequest request, String code) {
        ModNetworkChannel.sendToPlayer(new MapToolReply(request.token(), request.sequence(), null, code), player);
    }

    public static void bind(ServerPlayer player, LegacyToolBinding request) {
        if (!player.server.isSameThread()) throw new IllegalStateException("Tool binding off server thread");
        var session = find(player);
        String result = "legacy_target";
        if (session != null && session.extension.page == null && session.writes.pendingOrder() == Long.MAX_VALUE
                && session.grant.source() == ToolSource.LEGACY_SPAWN
                && session.grant.session().equals(request.session()) && request.sequence() > session.sequence && limit(player)) {
            session.sequence = request.sequence();
            var base = session.baseline;
            if (base != null && DeploymentSources.allows(session, request.room().gameType(), Access.READ)
                    && base.room().equals(request.room()) && base.revision().equals(request.revision())
                    && base.blocked().isEmpty() && base.teams().contains(request.team())
                    && DeploymentSchema.find(base.room().gameType()).filter(schema -> schema.supports(request.kind())).isPresent()) {
                try {
                    if (base.equals(DeploymentSnapshot.capture(player.server, base.room()))) {
                        var stack = player.getMainHandItem();
                        SpawnPointTool.setSelectedType(stack, base.room().gameType());
                        SpawnPointTool.setSelectedMap(stack, base.room().mapName());
                        SpawnPointTool.setSelectedTeam(stack, request.team());
                        SpawnPointTool.setSelectedKind(stack, request.kind().serializedName());
                        SpawnPointTool.setEditMode(stack, SpawnPointTool.EDIT_MODE_POINT);
                        result = "legacy_bound";
                    } else result = "stale";
                } catch (RuntimeException unavailable) {
                    result = "stale";
                }
            }
        }
        ModNetworkChannel.sendToPlayer(new MapToolReply(request.session(), request.sequence(), null, result), player);
    }

    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ACTIVE.isEmpty()) return;
        flushOne(event.getServer());
    }

    /** Do not stack independent directory scans, rollback journals and publications in one tick. */
    static void flushOne(MinecraftServer server) {
        var sessions = ACTIVE.get(server);
        if (sessions == null || sessions.isEmpty()) return;
        Session first = null;
        for (var it = sessions.values().iterator(); it.hasNext(); ) {
            var session = it.next();
            var reason = invalidReason(session);
            if (reason != null) {
                it.remove();
                invalidate(session, reason);
                continue;
            }
            DeploymentContent.tick(session, server.getTickCount());
            session.writes.fragments.expire(server.getTickCount());
            session.extension.upload.expire(server.getTickCount());
            if (session.writes.pendingOrder() < (first == null ? Long.MAX_VALUE : first.writes.pendingOrder()))
                first = session;
        }
        if (first != null) first.writes.flush(first);
    }

    private static void invalidate(Session session, Reason reason) {
        DeploymentContent.end(session, false);
        DeploymentDiagnostics.record(session.owner.server, reason);
        var owner = session.owner;
        DeploymentChannel.cancel(owner);
        if (owner.connection != null && owner.connection == session.connection && owner.connection.connection.isConnected())
            ModNetworkChannel.sendToPlayer(new MapToolReply(session.grant.session(), 0, null, reason.key()), owner);
    }

    private static void release(ServerPlayer player, Reason reason) {
        DeploymentChannel.cancel(player);
        var sessions = ACTIVE.get(player.server);
        if (sessions != null) {
            var current = sessions.get(player.getUUID());
            if (current != null && current.owner != player) return;
            if (sessions.remove(player.getUUID()) != null) {
                if (reason == Reason.DISCONNECTED) {
                    DeploymentContent.end(current, false);
                    DeploymentDiagnostics.record(player.server, reason);
                }
                else invalidate(current, reason);
            }
        }
        WINDOWS.remove(player.getUUID());
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) release(player, Reason.DISCONNECTED);
    }
    @SubscribeEvent public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) release(player, Reason.DEATH);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) release(player, Reason.DIMENSION);
    }
    @SubscribeEvent public static void reload(net.minecraftforge.event.OnDatapackSyncEvent event) {
        if (event.getPlayer() != null) return;
        var sessions = ACTIVE.get(event.getPlayerList().getServer());
        if (sessions != null) for (var s : java.util.List.copyOf(sessions.values())) DeploymentContent.end(s, true);
    }
    @SubscribeEvent public static void stop(ServerStoppingEvent event) {
        DeploymentDiagnostics.clear(event.getServer());
        var sessions = ACTIVE.remove(event.getServer());
        if (sessions != null) sessions.values().forEach(s -> DeploymentContent.end(s, false));
        WINDOWS.clear();
    }
}
