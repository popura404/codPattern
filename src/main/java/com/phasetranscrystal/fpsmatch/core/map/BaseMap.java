package com.phasetranscrystal.fpsmatch.core.map;

import com.cdp.codpattern.app.tdm.service.WarmupMovementLockService;
import com.cdp.codpattern.compat.fpsmatch.RoomTickDispatch;
import com.cdp.codpattern.compat.fpsmatch.map.RoomRespawnStateRegistry;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import com.phasetranscrystal.fpsmatch.core.data.SpawnSelectionReason;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

@Mod.EventBusSubscriber(modid = "codpattern", bus = Mod.EventBusSubscriber.Bus.FORGE)
public abstract class BaseMap {
    public final String mapName;
    public boolean isStart = false;
    public final AreaData mapArea;

    private final ServerLevel serverLevel;
    private final MapTeams mapTeams;

    public BaseMap(ServerLevel serverLevel, String mapName, AreaData areaData) {
        this(serverLevel, mapName, areaData, null);
    }

    /**
     * Constructor variant for maps whose game type is known before the map
     * runtime has been assembled.  MapTeams creates the spectator team while
     * this constructor is still running, so it must not call an overridden
     * getGameType() that depends on subclass fields initialized afterwards.
     */
    protected BaseMap(ServerLevel serverLevel, String mapName, AreaData areaData, String gameType) {
        if (serverLevel != null && gameType != null) {
            com.cdp.codpattern.config.storage.ServerMapStorage.get(serverLevel.getServer()).requireAvailable(gameType);
        }
        this.serverLevel = serverLevel;
        this.mapName = mapName;
        this.mapArea = areaData;
        this.mapTeams = new MapTeams(serverLevel, this, gameType);
    }

    public BaseTeam addTeam(String teamName, int playerLimit) {
        return mapTeams.addTeam(teamName, playerLimit);
    }

    public BaseTeam getSpectatorTeam() {
        return mapTeams.getSpectatorTeam();
    }

    public MapTeams getMapTeams() {
        return mapTeams;
    }

    /** Shared team membership, including the spectator roster, without entering any mode callback. */
    public final boolean hasRegisteredMember(Player player) {
        return mapTeams.getSpectatorTeam().hasPlayer(player.getUUID()) || mapTeams.getTeamByPlayer(player).isPresent();
    }

    public abstract com.cdp.codpattern.app.match.runtime.termination.ModeForceEndHandler forceEndHandler();

    public final boolean recoveryBlocked() {
        if (com.cdp.codpattern.app.match.management.MapDeletionCoordinator.get(getServerLevel().getServer())
                .blocks(com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.id(this))) return true;
        if (com.cdp.codpattern.config.storage.ServerMapStorage.get(getServerLevel().getServer()).managementUnavailable(getGameType())) return true;
        return com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.current()
                .map(service -> service.blocked(com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.id(this))).orElse(false);
    }

    public final void mapTick() {
        RoomTickDispatch.tickMap(this);
    }

    public boolean checkGameHasPlayer(Player player) {
        return checkGameHasPlayer(player.getUUID());
    }

    public boolean checkGameHasPlayer(UUID playerId) {
        return mapTeams.getJoinedUUID().contains(playerId);
    }

    public boolean checkSpecHasPlayer(Player player) {
        return mapTeams.getSpecPlayers().contains(player.getUUID());
    }

    public void join(ServerPlayer player) {
        if (!com.cdp.codpattern.config.storage.ServerMapStorage.canUse(getGameType())) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.codpattern.storage.locked"));
            return;
        }
        List<BaseTeam> teams = mapTeams.getTeams();
        teams.stream()
                .min(Comparator.comparingInt(BaseTeam::getPlayerCount))
                .ifPresent(team -> join(team.name, player));
    }

    public void join(String teamName, ServerPlayer player) {
        if (!com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.get(serverLevel.getServer())
                .canJoin(com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.id(this), player.getUUID())) return;
        if (!com.cdp.codpattern.config.storage.ServerMapStorage.canUse(getGameType())) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.codpattern.storage.locked"));
            return;
        }
        FPSMCore.checkAndLeaveTeam(player);
        com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.get(serverLevel.getServer())
                .capture(com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.id(this), player);
        com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.get(serverLevel.getServer()).useAdventureRecovery(player);
        player.setGameMode(GameType.ADVENTURE);
        mapTeams.joinTeam(teamName, player);
        if (checkGameHasPlayer(player)) com.cdp.codpattern.app.match.service.ServerRoomViews.admitted(player,
                com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.id(this));
    }

    public void joinSpec(ServerPlayer player) {
        if (!com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.get(serverLevel.getServer())
                .canJoin(com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.id(this), player.getUUID())) return;
        if (!com.cdp.codpattern.config.storage.ServerMapStorage.canUse(getGameType())) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.codpattern.storage.locked"));
            return;
        }
        FPSMCore.checkAndLeaveTeam(player);
        com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.get(serverLevel.getServer())
                .capture(com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.id(this), player);
        com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.get(serverLevel.getServer()).useAdventureRecovery(player);
        player.setGameMode(GameType.SPECTATOR);
        mapTeams.leaveTeam(player);
        mapTeams.getSpectatorTeam().join(player);
        com.cdp.codpattern.app.match.service.ServerRoomViews.admitted(player,
                com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.id(this));
        mapTeams.getSpectatorTeam().getSpawnPointsData(SpawnPointKind.INITIAL).stream().findFirst()
                .ifPresent(point -> teleportToPoint(player, point));
    }

    public void leave(ServerPlayer player) {
        com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.get(serverLevel.getServer()).leave(player);
        mapTeams.leaveTeam(player);
        com.cdp.codpattern.app.match.service.ServerRoomViews.departed(player,
                com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.id(this));
        player.setGameMode(GameType.ADVENTURE);
        WarmupMovementLockService.unlock(player);
        RoomRespawnStateRegistry.restore(player);
    }

    public void onPlayerLoggedOut(ServerPlayer player) {
        leave(player);
    }

    public void onPlayerLoggedIn(ServerPlayer player) {
    }

    public boolean teleportPlayerToRoundStartPoint(ServerPlayer player) {
        return teleportPlayerToSpawnPoint(player, SpawnSelectionReason.ROUND_START);
    }

    public boolean teleportPlayerToReSpawnPoint(ServerPlayer player) {
        return teleportPlayerToSpawnPoint(player, SpawnSelectionReason.RESPAWN);
    }

    public boolean teleportPlayerToMidMatchJoinPoint(ServerPlayer player) {
        return teleportPlayerToSpawnPoint(player, SpawnSelectionReason.MID_MATCH_JOIN);
    }

    public boolean teleportPlayerToSpawnPoint(ServerPlayer player, SpawnSelectionReason reason) {
        return teleportPlayerToSpawnPoint(player, resolveSpawnPointKind(reason));
    }

    protected boolean teleportPlayerToSpawnPoint(ServerPlayer player, SpawnPointKind pointKind) {
        if (player == null) {
            return false;
        }
        return mapTeams.getTeamByPlayer(player).flatMap(team ->
                team.getPlayerData(player.getUUID()).map(playerData -> {
                    int maxAttempts = Math.max(1, new LinkedHashSet<>(team.getSpawnPointsData(pointKind)).size() + 1);
                    Set<SpawnPointData> attemptedPoints = new LinkedHashSet<>();
                    while (attemptedPoints.size() < maxAttempts) {
                        SpawnPointData currentPoint = pointKind == SpawnPointKind.INITIAL
                                ? playerData.getSpawnPointsData()
                                : null;
                        if (currentPoint != null && attemptedPoints.contains(currentPoint)) {
                            currentPoint = null;
                        }
                        if (currentPoint == null) {
                            currentPoint = resolveSpawnPointForTeleport(player, team, pointKind, attemptedPoints)
                                    .orElse(null);
                        }
                        if (currentPoint == null) {
                            if (pointKind == SpawnPointKind.INITIAL) {
                                playerData.setSpawnPointsData(null);
                            }
                            return false;
                        }

                        attemptedPoints.add(currentPoint);
                        if (!teleportToPoint(player, currentPoint)) {
                            if (pointKind == SpawnPointKind.INITIAL
                                    && Objects.equals(playerData.getSpawnPointsData(), currentPoint)) {
                                playerData.setSpawnPointsData(null);
                            }
                            continue;
                        }
                        RoomRespawnStateRegistry.captureIfAbsent(player);
                        player.setRespawnPosition(currentPoint.getDimension(), currentPoint.getPosition(),
                                currentPoint.getYaw(), true, false);
                        team.markSpawnUsed(player.getUUID(), currentPoint);
                        if (pointKind == SpawnPointKind.INITIAL) {
                            team.assignNextSpawnPoint(player.getUUID(), SpawnPointKind.INITIAL, attemptedPoints);
                        }
                        return true;
                    }
                    if (pointKind == SpawnPointKind.INITIAL) {
                        playerData.setSpawnPointsData(null);
                    }
                    return false;
                })).orElse(false);
    }

    private Optional<SpawnPointData> resolveSpawnPointForTeleport(ServerPlayer player, BaseTeam team,
            SpawnPointKind pointKind, Set<SpawnPointData> attemptedPoints) {
        if (pointKind == SpawnPointKind.DYNAMIC_CANDIDATE) {
            return DynamicRespawnSelector.selectSpawnPoint(player, team, mapTeams, attemptedPoints);
        }
        return team.assignNextSpawnPoint(player.getUUID(), pointKind, attemptedPoints);
    }

    public boolean teleportToPoint(ServerPlayer player, SpawnPointData data) {
        if (!Level.isInSpawnableBounds(data.getPosition())) {
            return false;
        }
        ServerLevel targetLevel = serverLevel.getServer().getLevel(data.getDimension());
        if (targetLevel == null) {
            return false;
        }
        if (!SpawnSafetyValidator.isSafe(targetLevel, player, data)) {
            return false;
        }
        player.teleportTo(
                targetLevel,
                data.getX() + 0.5D,
                data.getY(),
                data.getZ() + 0.5D,
                data.getYaw(),
                0.0F
        );
        player.setDeltaMovement(player.getDeltaMovement().multiply(1.0D, 0.0D, 1.0D));
        player.setOnGround(true);
        return true;
    }

    protected SpawnPointKind resolveSpawnPointKind(SpawnSelectionReason reason) {
        return SpawnPointKind.INITIAL;
    }

    public void clearPlayerInventory(UUID uuid, Predicate<ItemStack> inventoryPredicate) {
        Player player = serverLevel.getPlayerByUUID(uuid);
        if (player instanceof ServerPlayer serverPlayer) {
            clearPlayerInventory(serverPlayer, inventoryPredicate);
        }
    }

    public void clearPlayerInventory(ServerPlayer player, Predicate<ItemStack> predicate) {
        player.getInventory().clearOrCountMatchingItems(predicate, -1, (Container) player.inventoryMenu.getCraftSlots());
        player.containerMenu.broadcastChanges();
        player.inventoryMenu.slotsChanged(player.getInventory());
    }

    public void clearPlayerInventory(ServerPlayer player) {
        clearPlayerInventory(player, itemStack -> true);
    }

    public void givePlayerKits(ServerPlayer player) {
    }

    public ServerLevel getServerLevel() {
        return serverLevel;
    }

    public String getMapName() {
        return mapName;
    }

    public AreaData getMapArea() {
        return mapArea;
    }

    public void tick() {
    }

    public abstract void syncToClient();

    public abstract void startGame();

    public abstract void victory();

    public abstract boolean victoryGoal();

    public abstract void resetGame();

    public abstract String getGameType();

    @SubscribeEvent
    public static void onPlayerLoggedOutEvent(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && FPSMCore.initialized()) {
            FPSMCore.handlePlayerLogout(player);
        }
    }
}
