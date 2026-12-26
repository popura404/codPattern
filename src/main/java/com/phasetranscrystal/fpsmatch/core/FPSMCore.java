package com.phasetranscrystal.fpsmatch.core;

import com.cdp.codpattern.compat.fpsmatch.FpsMatchCoreGateway;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.deployment.DeploymentJournal;
import com.cdp.codpattern.app.match.deployment.DeploymentCreationJournal;
import com.cdp.codpattern.app.match.deployment.DeploymentTransactionJournal;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.player.PlayerStateRuleService;
import com.cdp.codpattern.app.match.port.ModeRoomLifecyclePort;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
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
    private RoomMembershipIndex index = new RoomMembershipIndex();
    private final MinecraftServer server;
    private final PlayerStateRuleService rules = new PlayerStateRuleService(this);

    public PlayerStateRuleService playerStateRules() { return rules; }

    private FPSMCore(MinecraftServer server) {
        this.server = server;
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
        return index.registered(map);
    }

    public boolean isRegistered(String type) {
        return registry.containsKey(type);
    }

    public boolean isRegistered(String type, String name) {
        return index.find(type, name) != null;
    }

    public static void membershipChanged(BaseMap map, UUID player) {
        if (INSTANCE != null) {
            INSTANCE.index.changed(map, player);
            INSTANCE.rules.forget(map, player);
            if (INSTANCE.isRegistered(map)) CodTdmRoomManager.getInstance().markRoomListDirty();
        }
    }

    public Optional<BaseMap> getMapByPlayer(Player player) {
        return lookup(player, false);
    }

    public Optional<BaseMap> getMapByPlayer(UUID playerId) {
        return Optional.ofNullable(index.find(playerId, null, false));
    }

    public Optional<BaseMap> getMapByPlayerWithSpec(Player player) {
        return lookup(player, true);
    }

    private Optional<BaseMap> lookup(Player player, boolean includeSpectators) {
        if (player == null || player.getServer() != server) return Optional.empty();
        return Optional.ofNullable(index.find(player.getUUID(), player, includeSpectators));
    }

    public record RegisteredRoom(RoomId id, BaseMap map) { }

    /** Finds roster ownership from registration keys and FPSMatch teams even when a mode cannot build its handle. */
    public Optional<RegisteredRoom> registeredRoomOf(Player player) {
        if (player == null || player.getServer() != server) return Optional.empty();
        return Optional.ofNullable(index.owner(player.getUUID()));
    }

    /** Low-level admission must never detach a player from another registered room. */
    public static boolean isMemberOfOtherRoom(Player player, RoomId target) {
        return initialized() && getInstance().registeredRoomOf(player)
                .filter(owner -> !owner.id().equals(target)).isPresent();
    }

    public void registerMap(String type, BaseMap map) {
        if (!registry.containsKey(type) || map == null || map.getServerLevel().getServer() != server
                || isRegistered(type, map.getMapName())) {
            return;
        }
        try { java.util.Objects.requireNonNull(map.forceEndHandler(), "forceEndHandler"); }
        catch (LinkageError | RuntimeException failure) {
            throw new IllegalStateException("Mode " + type + " must implement the room termination API before registration", failure);
        }
        com.cdp.codpattern.app.match.editor.ModeEndTeleportSupport.requireHandle(type,
                map instanceof com.cdp.codpattern.app.match.ModeRoomBackedMap backed ? backed.roomHandle() : null);
        games.computeIfAbsent(type, key -> new ArrayList<>()).add(map);
        index.rebuild(games);
        CodTdmRoomManager.getInstance().markRoomListDirty();
    }

    public boolean unregisterMap(BaseMap map) {
        if (map == null) {
            return false;
        }
        List<BaseMap> maps = games.get(map.getGameType());
        if (maps == null || !maps.removeIf(stored -> stored == map)) return false;
        rules.retired(map);
        index.rebuild(games);
        CodTdmRoomManager.getInstance().markRoomListDirty();
        return true;
    }

    /** Same-room, same-slot exchange. Build all lookup tables off to the side before publishing either change. */
    public void replaceIdleMap(BaseMap previous, BaseMap replacement) {
        String mode = previous.getGameType();
        String name = previous.getMapName();
        if (this != INSTANCE || !server.isSameThread() || !ServerMapStorage.get(server).managementReserved(mode)
                || previous.getClass() != replacement.getClass() || !mode.equals(replacement.getGameType())
                || !name.equals(replacement.getMapName()) || previous.getServerLevel() != replacement.getServerLevel()
                || previous.getMapTeams().hasMembers() || replacement.getMapTeams().hasMembers()
                || index.find(mode, name) != previous || index.registered(replacement))
            throw new IllegalStateException("Invalid room exchange");
        java.util.Objects.requireNonNull(replacement.forceEndHandler(), "forceEndHandler");
        var handle = FpsMatchCoreGateway.recoveryHandle(replacement).orElseThrow();
        if (!RoomId.of(mode, name).equals(handle.roomId()) || handle.summaryPort().isRunning())
            throw new IllegalStateException("Invalid replacement handle");
        com.cdp.codpattern.app.match.editor.ModeEndTeleportSupport.requireHandle(mode, handle);
        List<BaseMap> live = games.get(mode);
        int slot = 0;
        while (slot < live.size() && live.get(slot) != previous) slot++;
        if (slot == live.size()) throw new IllegalStateException("Missing original map slot");
        var proposed = new LinkedHashMap<>(games);
        var list = new ArrayList<>(live);
        list.set(slot, replacement);
        proposed.put(mode, list);
        var updated = new RoomMembershipIndex();
        updated.rebuild(proposed);
        if (updated.find(mode, name) != replacement || updated.registered(previous))
            throw new IllegalStateException("Room exchange index mismatch");
        CodTdmRoomManager.getInstance().markRoomListDirty();
        live.set(slot, replacement);
        index = updated;
    }

    public Optional<BaseMap> getMapByTypeWithName(String type, String name) {
        return Optional.ofNullable(index.find(type, name));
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
        for (BaseMap map : registeredMaps()) if (index.registered(map)) map.mapTick();
    }

    public boolean needsViewerScan(BaseMap map) { return index.needsViewerScan(map); }

    public List<BaseMap> registeredMaps() {
        return index.ordered();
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
            INSTANCE.rules.forget(map, player.getUUID());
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
        return server;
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
        if (DeploymentTransactionJournal.recover(event.getServer())) {
            DeploymentCreationJournal.recover(event.getServer());
            DeploymentJournal.recover(ServerMapStorage.get(event.getServer()));
            new com.cdp.codpattern.app.match.management.MapManagementJournal(
                    event.getServer(), ServerMapStorage.get(event.getServer())).recoverAll();
        }
        INSTANCE.fpsmDataManager.readData();
        com.cdp.codpattern.app.match.management.MapDeletionCoordinator.get(event.getServer()).reconcile();
    }

    @SubscribeEvent
    public static void onServerTickEvent(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && initialized()) {
            var core = getInstance();
            if (core.server.getTickCount() % 40 == 1) {
                DeploymentTransactionJournal.retry(core.server);
                com.cdp.codpattern.app.match.management.MapManagementJournal.retry(core.server);
                core.fpsmDataManager.resumeDeploymentReads();
            }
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
                core.rules.close();
                core.index.clear();
                core.games.clear();
                core.registry.clear();
                INSTANCE = null;
            }
            com.cdp.codpattern.config.storage.ServerMapStorage.close(event.getServer());
        }
    }
}
