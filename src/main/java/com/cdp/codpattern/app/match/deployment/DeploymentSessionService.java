package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.network.map.DeploymentPage;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapToolReply;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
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
        long sequence;
        int touched;
        DeploymentSnapshot baseline;
        final DeploymentWrites writes = new DeploymentWrites();

        Session(ServerPlayer owner, ToolGrant grant) {
            this.owner = owner;
            this.grant = grant;
            touched = owner.server.getTickCount();
        }
    }

    private DeploymentSessionService() {}

    public static boolean authorized(ServerPlayer player, ToolKind kind, ToolSource source) {
        if (player == null || !player.isAlive() || !ToolAccessHelper.hasAdminAccess(player)) return false;
        if (source == ToolSource.KEY) return true;
        return player.getItemInHand(source.hand()).is(kind == ToolKind.MANAGEMENT
                ? FPSMItemRegister.MAP_MANAGEMENT_TOOL.get() : FPSMItemRegister.MAP_DEPLOYMENT_TOOL.get());
    }

    private static boolean valid(Session session) {
        var player = session.owner;
        return player.server.getTickCount() - session.touched <= TIMEOUT
                && session.grant.dimension().equals(player.level().dimension().location().toString())
                && authorized(player, session.grant.kind(), session.grant.source());
    }

    static Session find(ServerPlayer player) {
        var session = ACTIVE.getOrDefault(player.server, Map.of()).get(player.getUUID());
        if (session == null || session.owner != player || !valid(session)) return null;
        return session;
    }

    public static boolean permits(ServerPlayer player, MapAdminRequestPacket.Operation op) {
        var session = find(player);
        if (session == null) return false;
        session.touched = player.server.getTickCount();
        return session.grant.kind() == ToolKind.MANAGEMENT || op == MapAdminRequestPacket.Operation.LIST;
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
            if (session != null && session.owner == player && session.grant.session().equals(request.token()))
                sessions.remove(player.getUUID());
            return;
        }
        if (!limit(player)) {
            error(player, request, "rate_limited");
            return;
        }
        try {
            if (request.action() == OPEN) {
                if (!authorized(player, request.kind(), request.source())) {
                    error(player, request, "denied");
                    return;
                }
                var grant = new ToolGrant(UUID.randomUUID(), request.kind(), request.source(),
                        player.level().dimension().location().toString(), ToolWorldIdentity.get(player.server));
                sessions.put(player.getUUID(), new Session(player, grant));
                ModNetworkChannel.sendToPlayer(new MapToolReply(request.token(), request.sequence(), grant, ""), player);
                return;
            }
            if (session == null || session.owner != player || !session.grant.session().equals(request.token())
                    || session.grant.kind() != ToolKind.DEPLOYMENT || !valid(session)) {
                error(player, request, "expired");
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

    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ACTIVE.isEmpty()) return;
        var sessions = ACTIVE.get(event.getServer());
        if (sessions == null || sessions.isEmpty()) return;
        sessions.values().removeIf(session -> {
            if (valid(session)) {
                session.writes.fragments.expire(session.owner.server.getTickCount());
                return false;
            }
            invalidate(session);
            return true;
        });
    }

    private static void invalidate(Session session) {
        var owner = session.owner;
        if (owner.connection != null && owner.connection.connection.isConnected())
            ModNetworkChannel.sendToPlayer(new MapToolReply(session.grant.session(), 0, null, "expired"), owner);
    }

    private static void release(ServerPlayer player) {
        var sessions = ACTIVE.get(player.server);
        if (sessions != null) sessions.remove(player.getUUID());
        WINDOWS.remove(player.getUUID());
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) release(player);
    }
    @SubscribeEvent public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) release(player);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) release(player);
    }
    @SubscribeEvent public static void stop(ServerStoppingEvent event) {
        ACTIVE.remove(event.getServer());
        WINDOWS.clear();
    }
}
