package com.cdp.codpattern.compat.fpsmatch.event;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.model.EntityLifecycleContext;
import com.cdp.codpattern.app.match.model.ModeRoomTickContext;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.ModeEntityOwnershipRegistry;
import com.cdp.codpattern.app.match.runtime.entity.ModeEntityReconciliationContributors;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchCoreGateway;
import com.cdp.codpattern.compat.fpsmatch.RoomTickDispatch;
import com.cdp.codpattern.network.match.ModeObjectStateSyncPacket;
import com.cdp.codpattern.network.match.ModeRuntimeStatePacket;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ModeRoomTickEventHandler {
    private static final int STATE_SYNC_INTERVAL_TICKS = 10;
    private static final Map<RoomId, String> LAST_LIFECYCLE_STATE_BY_ROOM = new HashMap<>();

    private record Room(BaseMap map, ModeRoomHandle handle) { }

    private ModeRoomTickEventHandler() { }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !FPSMCore.initialized()) return;
        MinecraftServer server = event.getServer();
        clearMissingRoomEntities(server);
        tickRooms(server, server.overworld().getGameTime(), FPSMCore.getInstance().registeredMaps(), server.getPlayerList().getPlayers());
    }

    static void tickRooms(MinecraftServer server, long gameTime, List<BaseMap> maps, List<ServerPlayer> online) {
        List<Room> rooms = new ArrayList<>();
        for (BaseMap map : maps) {
            RoomTickDispatch.run(map, "tick_port", generation -> FpsMatchCoreGateway.roomHandle(map).ifPresent(handle -> {
                rooms.add(new Room(map, handle));
                if (handle.tickPort().isPresent() && !map.recoveryBlocked()) {
                    handle.tickPort().get().tick(new ModeRoomTickContext(server, map.getServerLevel(),
                            handle.roomId(), gameTime, generation));
                }
            }));
        }

        Set<RoomId> current = new HashSet<>();
        for (Room room : rooms) {
            current.add(room.handle().roomId());
            RoomTickDispatch.run(room.map(), "state_transition", generation -> clearRoomStateOnTransition(room.handle()));
        }
        LAST_LIFECYCLE_STATE_BY_ROOM.keySet().retainAll(current);
        if (gameTime % STATE_SYNC_INTERVAL_TICKS == 0L) {
            List<ServerPlayer> players = List.copyOf(online);
            Set<UUID> published = new HashSet<>();
            for (Room room : rooms) {
                RoomTickDispatch.run(room.map(), "viewer_sync", generation -> {
                    for (ServerPlayer player : players) {
                        if (published.contains(player.getUUID())) continue;
                        if (room.map().checkGameHasPlayer(player) || room.map().checkSpecHasPlayer(player)) {
                            published.add(player.getUUID());
                            syncToPlayer(room.handle(), player);
                        }
                    }
                });
            }
        }
    }

    @SubscribeEvent
    public static void onStopped(ServerStoppedEvent event) {
        LAST_LIFECYCLE_STATE_BY_ROOM.clear();
    }

    private static void clearMissingRoomEntities(MinecraftServer server) {
        ModeEntityOwnershipRegistry ownership = ModeEntityOwnershipRegistry.instance();
        for (var level : server.getAllLevels()) {
            for (var entry : ownership.missingEntities(level)) {
                var map = FPSMCore.getInstance().getMapByTypeWithName(
                        GameModeRegistry.canonicalize(entry.roomId().gameType()), entry.roomId().mapName());
                if (map.isPresent()) {
                    RoomTickDispatch.run(map.get(), "missing_entity", generation -> {
                        var port = FpsMatchCoreGateway.roomHandle(map.get()).flatMap(ModeRoomHandle::entityLifecyclePort);
                        if (port.isEmpty() || !port.get().onRoomEntityMissing(entry, new EntityLifecycleContext(entry.roomId()))) {
                            reconcileMissing(ownership, entry);
                        }
                    });
                } else {
                    try {
                        reconcileMissing(ownership, entry);
                    } catch (RuntimeException | LinkageError failure) {
                        LogUtils.getLogger().warn("Missing entity {} from unregistered room {}", entry.entityId(), entry.roomId(), failure);
                    }
                }
            }
        }
    }

    private static void reconcileMissing(ModeEntityOwnershipRegistry ownership, ModeEntityOwnershipRegistry.Entry entry) {
        ModeEntityReconciliationContributors.onMissingEntity(entry);
        ownership.unregister(entry.entityId());
    }

    private static void clearRoomStateOnTransition(ModeRoomHandle handle) {
        String key = handle.summaryPort().lifecycleStateKey();
        String state = key == null ? "" : key.trim().toUpperCase(java.util.Locale.ROOT);
        String previous = LAST_LIFECYCLE_STATE_BY_ROOM.put(handle.roomId(), state);
        if (previous != null && !previous.equals(state)) {
            handle.playerRuntimeStatePort()
                    .filter(port -> port.shouldClearRoomStateOnLifecycleStateChange(previous, state))
                    .ifPresent(port -> port.clearRoomState());
        }
    }

    private static void syncToPlayer(ModeRoomHandle handle, ServerPlayer player) {
        handle.runtimeStatePort().ifPresent(port -> {
            var snapshot = port.runtimeStateSnapshot(player);
            if (snapshot != null) ModNetworkChannel.sendToPlayer(new ModeRuntimeStatePacket(snapshot), player);
        });
        if (!RoomTerminationService.get(player.server).terminated(handle.roomId())) {
            handle.interactableObjectPort().ifPresent(port -> {
                var states = port.objectStatesForClient(player);
                long revision = states == null ? 0 : states.stream().filter(java.util.Objects::nonNull)
                        .mapToLong(state -> state.revision()).max().orElse(0);
                ModNetworkChannel.sendToPlayer(new ModeObjectStateSyncPacket(port.roomId().encode(), states, revision), player);
            });
        }
    }
}
