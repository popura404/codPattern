package com.phasetranscrystal.fpsmatch.core;

import com.cdp.codpattern.compat.fpsmatch.FpsMatchCoreGateway;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.port.ModeRoomLifecyclePort;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.mojang.datafixers.util.Function3;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.save.FPSMDataManager;
import com.phasetranscrystal.fpsmatch.core.event.RegisterFPSMSaveDataEvent;
import com.phasetranscrystal.fpsmatch.core.event.RegisterFPSMapEvent;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = "codpattern", bus = Mod.EventBusSubscriber.Bus.FORGE)
public class FPSMCore {
    private static FPSMCore INSTANCE;

    private final Map<String, List<BaseMap>> games = new LinkedHashMap<>();
    private final Map<String, Function3<ServerLevel, String, AreaData, BaseMap>> registry = new LinkedHashMap<>();
    private final FPSMDataManager fpsmDataManager;

    private FPSMCore(MinecraftServer server) {
        this.fpsmDataManager = new FPSMDataManager(server);
    }

    public static FPSMCore getInstance() {
        if (INSTANCE == null) {
            throw new IllegalStateException("FPSM core not initialized");
        }
        return INSTANCE;
    }

    public static boolean initialized() {
        return INSTANCE != null;
    }

    public boolean isRegistered(BaseMap map) {
        if (map == null) {
            return false;
        }
        return isRegistered(map.getGameType(), map.getMapName());
    }

    public boolean isRegistered(String type) {
        return registry.containsKey(type);
    }

    public boolean isRegistered(String type, String name) {
        return registry.containsKey(type)
                && games.containsKey(type)
                && getMapNamesWithType(type).contains(name);
    }

    public Optional<BaseMap> getMapByPlayer(Player player) {
        for (List<BaseMap> maps : games.values()) {
            for (BaseMap map : maps) {
                if (map.checkGameHasPlayer(player)) {
                    return Optional.of(map);
                }
            }
        }
        return Optional.empty();
    }

    public Optional<BaseMap> getMapByPlayer(UUID playerId) {
        for (List<BaseMap> maps : games.values()) {
            for (BaseMap map : maps) {
                if (map.checkGameHasPlayer(playerId)) {
                    return Optional.of(map);
                }
            }
        }
        return Optional.empty();
    }

    public Optional<BaseMap> getMapByPlayerWithSpec(Player player) {
        for (List<BaseMap> maps : games.values()) {
            for (BaseMap map : maps) {
                if (map.checkGameHasPlayer(player) || map.checkSpecHasPlayer(player)) {
                    return Optional.of(map);
                }
            }
        }
        return Optional.empty();
    }

    public record RegisteredRoom(RoomId id, BaseMap map) { }

    /** Finds roster ownership from registration keys and FPSMatch teams even when a mode cannot build its handle. */
    public Optional<RegisteredRoom> registeredRoomOf(Player player) {
        for (var group : games.entrySet()) {
            for (var map : group.getValue()) {
                if (map.hasRegisteredMember(player)) {
                    return Optional.of(new RegisteredRoom(RoomId.of(group.getKey(), map.mapName), map));
                }
            }
        }
        return Optional.empty();
    }

    /** Low-level admission must never detach a player from another registered room. */
    public static boolean isMemberOfOtherRoom(Player player, RoomId target) {
        return initialized() && getInstance().registeredRoomOf(player)
                .filter(owner -> !owner.id().equals(target)).isPresent();
    }

    public void registerMap(String type, BaseMap map) {
        if (!registry.containsKey(type) || map == null || isRegistered(type, map.getMapName())) {
            return;
        }
        try { java.util.Objects.requireNonNull(map.forceEndHandler(), "forceEndHandler"); }
        catch (LinkageError | RuntimeException failure) {
            throw new IllegalStateException("Mode " + type + " must implement the room termination API before registration", failure);
        }
        com.cdp.codpattern.app.match.editor.ModeEndTeleportSupport.requireHandle(type,
                map instanceof com.cdp.codpattern.app.match.ModeRoomBackedMap backed ? backed.roomHandle() : null);
        games.computeIfAbsent(type, key -> new ArrayList<>()).add(map);
    }

    public boolean unregisterMap(BaseMap map) {
        if (map == null) {
            return false;
        }
        List<BaseMap> maps = games.get(map.getGameType());
        return maps != null && maps.remove(map);
    }

    public Optional<BaseMap> getMapByTypeWithName(String type, String name) {
        if (!checkGameType(type)) {
            return Optional.empty();
        }
        return games.getOrDefault(type, List.of()).stream()
                .filter(map -> map.getMapName().equals(name))
                .findFirst();
    }

    public Optional<BaseMap> getMapByName(String name) {
        return games.values().stream()
                .flatMap(List::stream)
                .filter(map -> map.getMapName().equals(name))
                .findFirst();
    }

    public List<String> getMapNames() {
        return games.values().stream()
                .flatMap(List::stream)
                .map(BaseMap::getMapName)
                .toList();
    }

    public List<String> getMapNamesWithType(String type) {
        return games.getOrDefault(type, List.of()).stream()
                .map(BaseMap::getMapName)
                .toList();
    }

    public List<String> getMapNames(String type) {
        return getMapNamesWithType(type);
    }

    public Optional<BaseMap> getMapByPosition(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return Optional.empty();
        }
        return games.values().stream()
                .flatMap(List::stream)
                .filter(map -> map.getServerLevel().dimension().equals(level.dimension()))
                .filter(map -> map.getMapArea().isBlockPosInArea(pos))
                .findFirst();
    }

    public void registerGameType(String typeName, Function3<ServerLevel, String, AreaData, BaseMap> mapFactory) {
        registry.put(typeName, mapFactory);
        games.computeIfAbsent(typeName, key -> new ArrayList<>());
    }

    public boolean checkGameType(String typeName) {
        return registry.containsKey(typeName);
    }

    public Function3<ServerLevel, String, AreaData, BaseMap> getPreBuildGame(String typeName) {
        return registry.get(typeName);
    }

    public List<String> getGameTypes() {
        return List.copyOf(registry.keySet());
    }

    public Map<String, List<BaseMap>> getAllMaps() {
        return games;
    }

    public void onServerTick() {
        // A cleanup callback can unregister a map while the remaining rooms are still due.
        for (BaseMap map : registeredMaps()) map.mapTick();
    }

    public List<BaseMap> registeredMaps() {
        return games.values().stream().flatMap(List::stream).toList();
    }

    public static void checkAndLeaveTeam(ServerPlayer player) {
        if (!initialized()) {
            return;
        }
        getInstance().getMapByPlayerWithSpec(player).ifPresent(map -> map.leave(player));
    }

    public static void handlePlayerLogout(ServerPlayer player) {
        if (!initialized()) {
            return;
        }
        getInstance().getMapByPlayerWithSpec(player).ifPresent(map -> {
            var lifecycle = lifecyclePort(map);
            if (lifecycle.isPresent()) {
                var port = lifecycle.get();
                var generation = RoomTerminationService.get(player.server).generation(port.roomId());
                if (port.onMemberDisconnected(player, generation)) return;
            }
            map.onPlayerLoggedOut(player);
        });
    }

    public static void handlePlayerLogin(ServerPlayer player) {
        if (!initialized()) {
            return;
        }
        getInstance().getMapByPlayerWithSpec(player).ifPresent(map -> {
            var recovery = RoomTerminationService.get(player.server);
            var room = RoomTerminationService.id(map);
            if (recovery.playerPending(player.getUUID()) || recovery.blocked(room)) return;
            var lifecycle = lifecyclePort(map);
            if (lifecycle.isPresent() && lifecycle.get().onMemberReconnected(player, recovery.generation(room))) return;
            map.onPlayerLoggedIn(player);
        });
    }

    private static Optional<ModeRoomLifecyclePort> lifecyclePort(BaseMap map) {
        return FpsMatchCoreGateway.roomHandle(map).map(ModeRoomHandle::lifecyclePort);
    }

    public MinecraftServer getServer() {
        return ServerLifecycleHooks.getCurrentServer();
    }

    public Optional<ServerPlayer> getPlayerByUUID(UUID uuid) {
        MinecraftServer server = getServer();
        if (server == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(server.getPlayerList().getPlayer(uuid));
    }

    public FPSMDataManager getFPSMDataManager() {
        return fpsmDataManager;
    }

    @SubscribeEvent
    public static void onServerStartedEvent(ServerStartedEvent event) {
        INSTANCE = new FPSMCore(event.getServer());
        MinecraftForge.EVENT_BUS.post((Event) new RegisterFPSMapEvent(INSTANCE));
        MinecraftForge.EVENT_BUS.post((Event) new RegisterFPSMSaveDataEvent(INSTANCE.fpsmDataManager));
        new com.cdp.codpattern.app.match.management.MapManagementJournal(
                event.getServer(), com.cdp.codpattern.config.storage.ServerMapStorage.get(event.getServer()))
                .recoverAll();
        INSTANCE.fpsmDataManager.readData();
        com.cdp.codpattern.app.match.management.MapDeletionCoordinator.get(event.getServer()).reconcile();
    }

    @SubscribeEvent
    public static void onServerTickEvent(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && initialized()) {
            getInstance().onServerTick();
        }
    }

    @SubscribeEvent
    public static void onServerStoppingEvent(ServerStoppingEvent event) {
        FPSMCore core = INSTANCE;
        try {
            if (core == null) return;
            var report = core.fpsmDataManager.saveAll();
            if (!report.failures().isEmpty()) {
                com.mojang.logging.LogUtils.getLogger().error("Server stopped with {} failed saves. "
                        + "Check the paths above before editing affected maps.", report.failures().size());
            }
        } finally {
            if (core != null) {
                core.games.clear();
                core.registry.clear();
                INSTANCE = null;
            }
            com.cdp.codpattern.config.storage.ServerMapStorage.close(event.getServer());
        }
    }
}
