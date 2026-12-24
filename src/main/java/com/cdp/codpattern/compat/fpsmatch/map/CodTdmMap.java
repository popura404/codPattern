package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.match.ModeRoomBackedMap;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.team.RoomTeamManager;
import com.cdp.codpattern.app.match.editor.ModeMapEditorSchemas;
import com.cdp.codpattern.app.match.editor.ModeObjectData;
import com.cdp.codpattern.app.match.editor.ModePointData;
import com.cdp.codpattern.app.match.port.ModeMapEditPort;
import com.cdp.codpattern.app.match.port.ModeRoomActionPort;
import com.cdp.codpattern.app.match.port.ModeRoomReadPort;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.teammatch.TeamMatchPolicy;
import com.cdp.codpattern.app.teammatch.TeamMatchRuntime;
import com.cdp.codpattern.app.tdm.model.CodTdmTeamPersistenceSnapshot;
import com.cdp.codpattern.app.tdm.model.TdmTeamMatchPolicies;
import com.cdp.codpattern.app.tdm.model.TdmGamePhase;
import com.cdp.codpattern.app.tdm.port.CodTdmActionPort;
import com.cdp.codpattern.app.tdm.port.CodTdmReadPort;
import com.cdp.codpattern.app.tdm.service.VoteService;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import com.phasetranscrystal.fpsmatch.core.data.SpawnSelectionReason;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import com.phasetranscrystal.fpsmatch.core.map.BaseTeam;
import com.phasetranscrystal.fpsmatch.core.map.EndTeleportMap;
import com.phasetranscrystal.fpsmatch.core.map.GiveStartKitsMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.*;

/**
 * COD Team Deathmatch 地图核心类
 * 实现完整的团队死斗游戏逻辑
 */
public class CodTdmMap extends BaseMap implements GiveStartKitsMap<CodTdmMap>, EndTeleportMap<CodTdmMap>, ModeRoomBackedMap, com.cdp.codpattern.app.match.port.ModeRoomEvictionPort {
    private final CodTdmMapLifecycleRuntime lifecycleRuntime;
    private final CodTdmActionPort actionPort;
    private final CodTdmReadPort readPort;
    private final TeamMatchRuntime teamMatchRuntime;
    private ModeRoomHandle roomHandle;

    // 地图配置态
    private final CodTdmKitsRuntime kitsRuntime;
    // Keep profiles from missing addons for the next save, outside the playable roster.
    private final Map<String, CodTdmTeamPersistenceSnapshot> inactiveTeams = new LinkedHashMap<>();

    void rememberInactiveTeam(CodTdmTeamPersistenceSnapshot team) {
        inactiveTeams.put(team.name(), team);
    }

    List<CodTdmTeamPersistenceSnapshot> inactiveTeamProfiles() {
        return List.copyOf(inactiveTeams.values());
    }

    /**
     * 构造函数
     */
    public CodTdmMap(ServerLevel serverLevel, String mapName, AreaData areaData) {
        this(serverLevel, mapName, areaData, TdmTeamMatchPolicies.frontline());
    }

    protected CodTdmMap(
            ServerLevel serverLevel,
            String mapName,
            AreaData areaData,
            TeamMatchPolicy policy
    ) {
        super(serverLevel, mapName, areaData, policy.gameType());
        CodTdmMapRuntimeAssembly.BootstrapResult bootstrapResult = CodTdmMapRuntimeAssembly.bootstrap(
                policy,
                this,
                player -> CodTdmMap.super.leave(player),
                () -> mapName,
                () -> this.isStart = true,
                () -> this.isStart = false
        );
        this.kitsRuntime = bootstrapResult.kitsRuntime();
        this.lifecycleRuntime = bootstrapResult.lifecycleRuntime();
        this.actionPort = bootstrapResult.actionPort();
        this.readPort = bootstrapResult.readPort();
        this.teamMatchRuntime = new TeamMatchRuntime(policy, readPort, actionPort);
    }

    @Override
    public Set<UUID> deletionMembers() {
        return Set.copyOf(getMapTeams().getJoinedPlayersWithSpec());
    }

    @Override
    public void evictRecoveredMember(UUID player) {
        lifecycleRuntime.evictRecoveredMember(player);
        getMapTeams().removePlayer(player);
        syncToClient();
    }

    // 基础方法覆盖

    @Override
    public com.cdp.codpattern.app.match.runtime.termination.ModeForceEndHandler forceEndHandler() {
        return lifecycleRuntime.forceEndHandler();
    }

    public void beginAttempt() {
        protectStartMembers();
    }

    private UUID protectStartMembers() {
        return RoomTerminationService.get(getServerLevel().getServer()).begin(RoomTerminationService.id(this),
                getMapTeams().getJoinedPlayersWithSpec(), readPort.matchEndTeleportPoint().orElse(null));
    }

    VoteService.StartVoteAttempt openStartVote(long voteId) {
        var room = RoomTerminationService.id(this);
        var service = RoomTerminationService.get(getServerLevel().getServer());
        var request = service.starts().request(room, service.generation(room)).orElseThrow(
                () -> new IllegalStateException("Cannot open start vote " + voteId + " in " + room));
        return new VoteService.StartVoteAttempt() {
            public void confirm() {
                service.starts().confirm(request, () -> {
                    if (!canStart()) return false;
                    // Re-register the final roster; membership can change while a vote is open.
                    protectStartMembers();
                    return startCountdown();
                });
            }

            public void cancel() {
                service.starts().cancel(request);
            }
        };
    }

    private boolean canStart() {
        return !isStart && !recoveryBlocked() && com.cdp.codpattern.config.storage.ServerMapStorage.canUse(getGameType());
    }

    private boolean startCountdown() {
        lifecycleRuntime.startGame();
        return true;
    }

    @Override
    public void tick() {
        if (recoveryBlocked()) return;
        lifecycleRuntime.tick();
    }

    @Override
    public void syncToClient() {
        lifecycleRuntime.syncToClient();
    }

    /** Only for RoomTickDispatch's immediate continuation of a completed tick on this instance. */
    public void syncAfterRosterTick() {
        lifecycleRuntime.syncAfterRosterTick();
    }

    @Override
    public String getGameType() {
        return teamMatchRuntime.gameType();
    }

    @Override
    public boolean teleportPlayerToSpawnPoint(ServerPlayer player, SpawnSelectionReason reason) {
        return teamMatchRuntime.teleportPlayerToSpawnPoint(
                reason,
                kind -> super.teleportPlayerToSpawnPoint(player, kind));
    }

    @Override
    public void startGame() {
        if (!canStart()) return;
        var service = RoomTerminationService.get(getServerLevel().getServer());
        var starts = service.starts();
        starts.request(RoomTerminationService.id(this), protectStartMembers())
                .ifPresent(request -> starts.confirm(request, this::startCountdown));
    }

    @Override
    public void victory() {
        endMatch("");
    }

    /**
     * Awards the current match to a registered playing team
     * without changing the score or player statistics. Call on the server thread.
     * @return true only when a PLAYING match enters settlement for this request
     */
    public boolean forceVictory(String teamName) {
        if (!getServerLevel().getServer().isSameThread() || !readPort.isPlayingPhase() || recoveryBlocked()) {
            return false;
        }
        String team = teamName == null ? "" : teamName.trim().toLowerCase(Locale.ROOT);
        return readPort.hasTeam(team) && readPort.teamDescriptors().stream()
                .anyMatch(descriptor -> descriptor.teamName().equals(team)) && endMatch(team);
    }

    private boolean endMatch(String forcedWinnerTeam) {
        if (lifecycleRuntime.phaseSupplier().get() == TdmGamePhase.ENDED) return false;
        var service = RoomTerminationService.get(getServerLevel().getServer());
        var room = RoomTerminationService.id(this);
        String reason = forcedWinnerTeam.isEmpty() ? "NORMAL_END" : "FORCED_VICTORY";
        if (service.terminationContext(room).isPresent()
                || !service.beginResult(room, service.generation(room), reason)) return false;
        lifecycleRuntime.transitionToEnded(forcedWinnerTeam);
        return true;
    }

    @Override
    public boolean victoryGoal() {
        return lifecycleRuntime.hasReachedVictoryGoal();
    }

    @Override
    public void resetGame() {
        var service = com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.get(getServerLevel().getServer());
        service.finishNormally(this);
    }

    /**
     * 玩家离开房间（不是换队）。
     * 会尝试传送到比赛结束点，然后移除房间内状态。
     */
    @Override
    public void leave(ServerPlayer player) {
        if (player.server != getServerLevel().getServer() || !hasRegisteredMember(player)) return;
        lifecycleRuntime.leaveRoom(player);
    }

    @Override
    public void onPlayerLoggedOut(ServerPlayer player) {
        if (player.server != getServerLevel().getServer() || !hasRegisteredMember(player)
                || RoomTerminationService.get(player.server).playerPending(player.getUUID())) return;
        lifecycleRuntime.handleUnexpectedDisconnect(player);
    }

    @Override
    public void onPlayerLoggedIn(ServerPlayer player) {
        var termination = RoomTerminationService.get(player.server);
        if (!termination.activeMember(this, player.getUUID())) return;
        lifecycleRuntime.handleReconnect(player);
    }

    /**
     * 发放玩家装备 (基于背包系统)
     */
    @Override
    public void givePlayerKits(ServerPlayer player) {
        com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.get(getServerLevel().getServer()).registerRoundInventory(player);
        kitsRuntime.givePlayerKits(player);
    }

    public void givePlayerKitsSilently(ServerPlayer player) {
        com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.get(getServerLevel().getServer()).registerRoundInventory(player);
        kitsRuntime.givePlayerKitsSilently(player);
    }

    @Override
    public void clearPlayerInventory(ServerPlayer player) {
        super.clearPlayerInventory(player);
        ThrowableInventoryService.clearRuntime(player, true);
    }

    // GiveStartKitsMap 实现

    @Override
    public ArrayList<ItemStack> getKits(BaseTeam team) {
        return kitsRuntime.getOrCreateKits(team.name);
    }

    @Override
    public void addKits(BaseTeam team, ItemStack itemStack) {
        kitsRuntime.addKit(team.name, itemStack);
    }

    @Override
    public void setStartKits(Map<String, ArrayList<ItemStack>> kits) {
        kitsRuntime.setStartKits(kits);
    }

    @Override
    public void setAllTeamKits(ItemStack itemStack) {
        kitsRuntime.setAllTeamKits(itemStack);
    }

    @Override
    public Map<String, List<ItemStack>> getStartKits() {
        return kitsRuntime.startKitsSnapshot();
    }

    @Override
    public CodTdmMap getMap() {
        return this;
    }

    // EndTeleportMap 实现

    @Override
    public void setMatchEndTeleportPoint(SpawnPointData data) {
        lifecycleRuntime.setMatchEndTeleportPoint(data);
    }

    @Override
    public synchronized ModeRoomHandle roomHandle() {
        // Renames create a new map. These ports read live state for this instance across rounds.
        if (roomHandle == null) {
            roomHandle = teamMatchRuntime.createRoomHandle(
                    new CodTdmCombatEventAdapter(readPort, actionPort),
                    mapEditPort(readPort, actionPort));
        }
        return roomHandle;
    }

    private ModeMapEditPort mapEditPort(ModeRoomReadPort readPort, ModeRoomActionPort actionPort) {
        return new ModeMapEditPort() {
            @Override
            public boolean supportsPointLayer(String layerKey) {
                return ModeMapEditorSchemas.supportsPointLayer(getGameType(), layerKey)
                        && ModeMapEditorSchemas.legacySpawnPointKind(layerKey).isPresent();
            }

            @Override
            public List<ModePointData> pointLayerPoints(String teamName, String layerKey) {
                return findTeam(teamName)
                        .flatMap(team -> legacyKind(layerKey).map(kind -> team.getSpawnPointsData(kind).stream()
                                .map(point -> ModePointData.fromSpawnPointData(layerKey, point))
                                .toList()))
                        .orElse(List.of());
            }

            @Override
            public boolean addPointLayerPoint(String teamName, ModePointData point) {
                requireDeletionIdle();
                if (point == null || !supportsPointLayer(point.layerKey())) {
                    return false;
                }
                Optional<BaseTeam> team = findTeam(teamName);
                Optional<SpawnPointKind> kind = legacyKind(point.layerKey());
                if (team.isEmpty() || kind.isEmpty()) {
                    return false;
                }
                boolean added = team.get().addSpawnPointDataIfAbsent(point.toSpawnPointData(kind.get()));
                if (added && isStart && kind.get() == SpawnPointKind.INITIAL) {
                    team.get().assignNextSpawnPoints(SpawnPointKind.INITIAL);
                }
                return added;
            }

            @Override
            public Optional<ModePointData> removePointLayerPoint(String teamName, String layerKey, int index) {
                requireDeletionIdle();
                Optional<BaseTeam> team = findTeam(teamName);
                Optional<SpawnPointKind> kind = legacyKind(layerKey);
                if (team.isEmpty() || kind.isEmpty()) {
                    return Optional.empty();
                }
                Optional<SpawnPointData> removed = team.get().removeSpawnPointData(kind.get(), index);
                if (removed.isEmpty()) {
                    return Optional.empty();
                }
                team.get().clearPlayerSpawnPointAssignments();
                if (kind.get() == SpawnPointKind.INITIAL && !team.get().getSpawnPointsData(kind.get()).isEmpty()) {
                    team.get().assignNextSpawnPoints(SpawnPointKind.INITIAL);
                }
                return removed.map(point -> ModePointData.fromSpawnPointData(layerKey, point));
            }

            @Override
            public void replacePointLayerPoints(String teamName, String layerKey, List<ModePointData> points) {
                requireDeletionIdle();
                Optional<BaseTeam> team = findTeam(teamName);
                Optional<SpawnPointKind> kind = legacyKind(layerKey);
                if (team.isEmpty() || kind.isEmpty()) {
                    return;
                }
                team.get().resetSpawnPointData(kind.get());
                if (points != null) {
                    points.forEach(point -> team.get().addSpawnPointData(
                            point == null ? null : point.toSpawnPointData(kind.get())));
                }
                team.get().clearPlayerSpawnPointAssignments();
                if (isStart && kind.get() == SpawnPointKind.INITIAL) {
                    team.get().assignNextSpawnPoints(SpawnPointKind.INITIAL);
                }
            }

            @Override
            public boolean supportsObjectFeature(String featureKey) {
                return ModeMapEditorSchemas.supportsMatchEndTeleport(getGameType())
                        && ModeMapEditorSchemas.MATCH_END_TELEPORT.equals(featureKey);
            }

            @Override
            public Optional<ModeObjectData> objectFeature(String featureKey) {
                if (!supportsObjectFeature(featureKey)) {
                    return Optional.empty();
                }
                return readPort.matchEndTeleportPoint()
                        .map(point -> ModeObjectData.fromSpawnPointData(featureKey, point));
            }

            @Override
            public void setObjectFeature(String featureKey, ModeObjectData objectData) {
                requireDeletionIdle();
                if (!supportsObjectFeature(featureKey)) {
                    return;
                }
                actionPort.setMatchEndTeleportPoint(objectData == null ? null : objectData.toSpawnPointData());
            }
        };
    }

    private void requireDeletionIdle() {
        if (com.cdp.codpattern.app.match.management.MapDeletionCoordinator.get(getServerLevel().getServer())
                .blocks(com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.id(this)))
            throw new IllegalStateException("Map deletion is pending");
    }

    private Optional<BaseTeam> findTeam(String teamName) {
        return getMapTeams().getTeamByName(teamName);
    }

    private Optional<SpawnPointKind> legacyKind(String layerKey) {
        return ModeMapEditorSchemas.resolvePointLayerKey(getGameType(), layerKey)
                .flatMap(ModeMapEditorSchemas::legacySpawnPointKind);
    }

    public CodTdmActionPort actionPort() {
        return actionPort;
    }

    public CodTdmReadPort readPort() {
        return readPort;
    }

    public RoomTeamManager teams() {
        return RoomTeamManager.of(this);
    }

    public TeamMatchPolicy teamMatchPolicy() {
        return teamMatchRuntime.policy();
    }
}
