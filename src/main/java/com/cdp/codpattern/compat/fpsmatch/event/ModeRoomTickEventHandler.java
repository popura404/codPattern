package com.cdp.codpattern.compat.fpsmatch.event;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.model.EntityLifecycleContext;
import com.cdp.codpattern.app.match.model.ModeRoomTickContext;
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
import java.util.IdentityHashMap;
import java.util.Optional;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ModeRoomTickEventHandler {
    private static final int STATE_SYNC_INTERVAL_TICKS = 10;
    private static final Map<BaseMap, String> LAST_LIFECYCLE_STATE_BY_ROOM = new IdentityHashMap<>();

    private record Room(BaseMap map, ModeRoomHandle handle, Optional<UUID> generation) { }

    private ModeRoomTickEventHandler() { }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !FPSMCore.initialized()) return;
        MinecraftServer server = event.getServer();
        clearMissingRoomEntities(server);
        tickRooms(server, server.overworld().getGameTime(), FPSMCore.getInstance().registeredMaps(), server.getPlayerList().getPlayers());
    }

    static void tickRooms(MinecraftServer server, long gameTime, List<BaseMap> maps, List<ServerPlayer> online) {
        var core = FPSMCore.getInstance();
        boolean publish = gameTime % STATE_SYNC_INTERVAL_TICKS == 0 && !online.isEmpty();
        List<Room> rooms = new ArrayList<>();
        for (BaseMap map : maps) {
            if (!core.isRegistered(map)) continue;
            RoomTickDispatch.run(map, "tick_port", generation -> FpsMatchCoreGateway.roomHandle(map).ifPresent(handle -> {
                if (handle.tickPort().isPresent() && !map.recoveryBlocked()) {
                    handle.tickPort().get().tick(new ModeRoomTickContext(server, map.getServerLevel(),
                            handle.roomId(), gameTime, generation));
                }
                // The transition pass has only one consumer. Rule execution above never depends on viewers.
                if (handle.playerRuntimeStatePort().isPresent() || publish && canPublish(handle)) {
                    rooms.add(new Room(map, handle, generation));
                }
            }));
        }

        if (!LAST_LIFECYCLE_STATE_BY_ROOM.isEmpty()) {
            var live = java.util.Collections.newSetFromMap(new IdentityHashMap<BaseMap, Boolean>());
            for (var room : rooms) if (core.isRegistered(room.map()) && room.handle().playerRuntimeStatePort().isPresent())
                live.add(room.map());
            LAST_LIFECYCLE_STATE_BY_ROOM.keySet().retainAll(live);
        }
        if (rooms.isEmpty()) return;
        for (var room : rooms) {
            if (room.handle().playerRuntimeStatePort().isEmpty() || !core.isRegistered(room.map())) continue;
            RoomTickDispatch.run(room.map(), "state_transition", generation -> {
                if (room.generation().equals(generation)) clearRoomStateOnTransition(room);
            });
        }
        if (!publish) return;
        Map<UUID, ServerPlayer> players = new java.util.LinkedHashMap<>();
        for (var player : online) players.put(player.getUUID(), player);
        Set<UUID> published = new HashSet<>();
        for (var room : rooms) {
            if (!canPublish(room.handle()) || !core.isRegistered(room.map())) continue;
            RoomTickDispatch.run(room.map(), "viewer_sync", generation -> {
                if (!room.generation().equals(generation)) return;
                var audience = core.needsViewerScan(room.map()) ? players.keySet()
                        : room.map().getMapTeams().getJoinedPlayersWithSpec();
                Room live = room;
                for (UUID id : audience) {
                    var player = players.get(id);
                    if (player == null || published.contains(id)) continue;
                    if (!core.isRegistered(room.map()) || !RoomTerminationService.get(server)
                            .existingGeneration(room.handle().roomId()).equals(live.generation())) break;
                    if (room.map().checkGameHasPlayer(player) || room.map().checkSpecHasPlayer(player)) {
                        published.add(id);
                        // Packet origin capture creates the first generation. Bind before the first
                        // recipient so later viewers share that identity without leasing idle rooms.
                        if (live.generation().isEmpty()) {
                            live = new Room(room.map(), room.handle(), Optional.of(
                                    RoomTerminationService.get(server).generation(room.handle().roomId())));
                        }
                        syncToPlayer(live, player);
                    }
                }
            });
        }
    }

    private static boolean canPublish(ModeRoomHandle handle) {
        return handle.runtimeStatePort().isPresent() || handle.interactableObjectPort().isPresent();
    }

    @SubscribeEvent
    public static void onStopped(ServerStoppedEvent event) {
        LAST_LIFECYCLE_STATE_BY_ROOM.clear();
        ModeEntityOwnershipRegistry.close(event.getServer());
    }

    private static void clearMissingRoomEntities(MinecraftServer server) {
        ModeEntityOwnershipRegistry ownership = ModeEntityOwnershipRegistry.forServer(server);
        if (ownership.isEmpty()) return;
        for (var level : server.getAllLevels()) {
            for (var entry : ownership.missingEntities(level)) {
                if (ownership.entryOf(entry.entityId()).orElse(null) != entry) continue;
                ownership.checkRemoval(entry);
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
        ownership.detach(entry);
    }

    private static void clearRoomStateOnTransition(Room room) {
        var handle = room.handle();
        String key = handle.summaryPort().lifecycleStateKey();
        String state = key == null ? "" : key.trim().toUpperCase(java.util.Locale.ROOT);
        String previous = LAST_LIFECYCLE_STATE_BY_ROOM.put(room.map(), state);
        if (previous != null && !previous.equals(state)) {
            handle.playerRuntimeStatePort()
                    .filter(port -> port.shouldClearRoomStateOnLifecycleStateChange(previous, state))
                    .ifPresent(port -> port.clearRoomState());
        }
    }

    private static boolean stillViewing(Room room, ServerPlayer player) {
        return FPSMCore.getInstance().isRegistered(room.map())
                && RoomTerminationService.get(player.server).existingGeneration(room.handle().roomId()).equals(room.generation())
                && (room.map().checkGameHasPlayer(player) || room.map().checkSpecHasPlayer(player));
    }

    private static void syncToPlayer(Room room, ServerPlayer player) {
        var handle = room.handle();
        handle.runtimeStatePort().ifPresent(port -> {
            var snapshot = port.runtimeStateSnapshot(player);
            if (snapshot != null && stillViewing(room, player)) ModNetworkChannel.sendToPlayer(new ModeRuntimeStatePacket(snapshot), player);
        });
        if (handle.interactableObjectPort().isPresent() && stillViewing(room, player)
                && !RoomTerminationService.get(player.server).terminated(handle.roomId())) {
            handle.interactableObjectPort().ifPresent(port -> {
                var states = port.objectStatesForClient(player);
                if (!stillViewing(room, player)) return;
                long revision = states == null ? 0 : states.stream().filter(java.util.Objects::nonNull)
                        .mapToLong(state -> state.revision()).max().orElse(0);
                ModNetworkChannel.sendToPlayer(new ModeObjectStateSyncPacket(port.roomId().encode(), states, revision), player);
            });
        }
    }
}
