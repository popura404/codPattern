package com.cdp.codpattern.fpsmatch.room;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.app.match.model.RoomSummarySnapshot;
import com.cdp.codpattern.app.match.model.RoomSummarySnapshots;
import com.cdp.codpattern.app.match.port.ModeRoomReadPort;
import com.cdp.codpattern.app.match.port.ModeRoomSummaryPort;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchGatewayProvider;
import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.network.match.RoomSyncInfo;
import com.cdp.codpattern.network.match.RoomListSyncPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/** Server-thread only. Lobby summaries are global, unlike room-specific player data. */
@Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class CodTdmRoomManager {
    private static final long ROOM_PUSH_DIRTY_THROTTLE_MS = 350L;
    private static final long ROOM_PUSH_STEADY_REFRESH_MS = 1000L;
    private static CodTdmRoomManager instance;

    private final MinecraftServer server;
    private final LongSupplier clock;
    private final Map<UUID, ServerGamePacketListenerImpl> lobbySubscribers = new HashMap<>();
    private Map<RoomId, Entry> entries = Map.of();
    private RoomListSyncPacket packet;
    private boolean roomListDirty;
    private boolean hasUntrackedPorts;
    private long lastCheckAt;
    private long lastPushAt;
    private long catalogVersion;
    private long snapshotVersion;
    private long broadcastVersion;

    private record Entry(Object key, RoomSummarySnapshot summary, boolean endPoint, boolean joinable) {}

    CodTdmRoomManager(MinecraftServer server, LongSupplier clock) {
        this.server = server;
        this.clock = clock;
    }

    public static CodTdmRoomManager getInstance() {
        MinecraftServer current = ServerLifecycleHooks.getCurrentServer();
        if (instance == null || instance.server != current) {
            if (instance != null) instance.clear();
            instance = new CodTdmRoomManager(current, net.minecraft.Util::getMillis);
        }
        return instance;
    }

    /** Scores, votes and countdowns refresh lobby summaries without interrupting catalog pagination. */
    public void markCatalogDirty() {
        catalogVersion++;
        markRoomListDirty();
    }

    public long catalogVersion() { return catalogVersion; }

    public void markRoomListDirty() {
        roomListDirty = true;
    }

    public void subscribeLobbySummary(ServerPlayer player) {
        if (player == null || player.server != server) return;
        boolean first = lobbySubscribers.isEmpty();
        lobbySubscribers.put(player.getUUID(), player.connection);
        syncRoomListToClient(player);
        if (first) {
            lastCheckAt = lastPushAt = clock.getAsLong();
            broadcastVersion = snapshotVersion;
        }
    }

    public void unsubscribeLobbySummary(ServerPlayer player) {
        if (player != null && lobbySubscribers.remove(player.getUUID(), player.connection)
                && lobbySubscribers.isEmpty()) {
            discardSnapshot();
        }
    }

    public void syncRoomListToClient(ServerPlayer player) {
        if (player == null || player.server != server) return;
        // Explicit requests also observe changes earlier in this same tick. Updating the
        // cache must not acknowledge a pending broadcast to the other subscribers.
        refreshSnapshot();
        ModNetworkChannel.sendToPlayer(packet, player);
    }

    public void syncToClient(ServerPlayer player) {
        syncRoomListToClient(player);
    }

    private void refreshSnapshot() {
        Map<RoomId, Entry> next = new HashMap<>();
        boolean untracked = false;
        for (ModeRoomSummaryPort port : FpsMatchGatewayProvider.gateway().listRoomSummaryPorts()) {
            RoomId id = port.roomId();
            Object key = port instanceof RoomSummarySnapshots.Keyed keyed ? keyed.summaryKey() : null;
            untracked |= key == null;
            Entry old = entries.get(id);
            RoomSummarySnapshot summary = old != null && key != null && key.equals(old.key())
                    ? old.summary() : RoomSummarySnapshots.fromSummaryPort(port);
            boolean endPoint = !(port instanceof ModeRoomReadPort read) || read.hasMatchEndTeleportPoint();
            next.put(id, new Entry(key, summary, endPoint, port.isJoinable()));
        }
        hasUntrackedPorts = untracked;
        roomListDirty = false;
        if (packet != null && entries.equals(next)) return;

        Map<RoomId, RoomSyncInfo> rooms = new HashMap<>();
        next.forEach((id, entry) -> rooms.put(id, RoomSyncInfo.fromSnapshot(entry.summary(), entry.endPoint())));
        entries = next;
        packet = new RoomListSyncPacket(++snapshotVersion, rooms);
    }

    void flushPendingRoomPush() {
        if (lobbySubscribers.isEmpty()) return;
        long now = clock.getAsLong();
        boolean heartbeat = now - lastPushAt >= ROOM_PUSH_STEADY_REFRESH_MS;
        if (!heartbeat && ((!roomListDirty && !hasUntrackedPorts && broadcastVersion == snapshotVersion)
                || now - lastCheckAt < ROOM_PUSH_DIRTY_THROTTLE_MS)) return;

        var players = server.getPlayerList();
        lobbySubscribers.entrySet().removeIf(subscriber -> {
            ServerPlayer online = players.getPlayer(subscriber.getKey());
            return online == null || online.connection != subscriber.getValue();
        });
        if (lobbySubscribers.isEmpty()) {
            discardSnapshot();
            return;
        }
        refreshSnapshot();
        lastCheckAt = now;
        if (!heartbeat && broadcastVersion == snapshotVersion) return;
        for (UUID subscriberId : lobbySubscribers.keySet()) {
            ServerPlayer player = players.getPlayer(subscriberId);
            ModNetworkChannel.sendToPlayer(packet, player);
        }
        broadcastVersion = snapshotVersion;
        lastPushAt = now;
    }

    private void discardSnapshot() {
        entries = Map.of();
        packet = null;
        roomListDirty = hasUntrackedPorts = false;
    }

    void clear() {
        lobbySubscribers.clear();
        discardSnapshot();
        snapshotVersion = broadcastVersion = lastCheckAt = lastPushAt = 0;
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (instance != null && event.getEntity() instanceof ServerPlayer player && player.server == instance.server) {
            instance.unsubscribeLobbySummary(player);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        if (instance != null && instance.server == event.getServer()) {
            instance.clear();
            instance = null;
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) getInstance().flushPendingRoomPush();
    }
}
