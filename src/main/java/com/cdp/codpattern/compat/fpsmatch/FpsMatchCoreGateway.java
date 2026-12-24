package com.cdp.codpattern.compat.fpsmatch;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.GameModeRuntimeRegistry;
import com.cdp.codpattern.app.match.ModeRoomBackedMap;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.model.ModeDescriptor;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.port.ModeCombatEventPort;
import com.cdp.codpattern.app.match.port.ModeEntityCombatEventPort;
import com.cdp.codpattern.app.match.port.ModeEntityLifecyclePort;
import com.cdp.codpattern.app.match.port.ModeInteractableObjectPort;
import com.cdp.codpattern.app.match.port.ModeKitDistributionPort;
import com.cdp.codpattern.app.match.port.ModeRoomLifecyclePort;
import com.cdp.codpattern.app.match.port.ModeRoomReadPort;
import com.cdp.codpattern.app.match.port.ModePlayerRuntimeStatePort;
import com.cdp.codpattern.app.match.port.ModeRespawnPolicyPort;
import com.cdp.codpattern.app.match.port.ModeRosterPort;
import com.cdp.codpattern.app.match.port.ModeRoomSummaryPort;
import com.cdp.codpattern.app.match.port.ModeRoomTickPort;
import com.cdp.codpattern.app.match.port.ModeRuntimeStatePort;
import com.cdp.codpattern.app.match.port.ReadyStatePort;
import com.cdp.codpattern.app.match.port.TeamRoomPort;
import com.cdp.codpattern.app.match.port.VoteControlPort;
import com.cdp.codpattern.app.match.runtime.ModeEntityOwnershipRegistry;
import com.cdp.codpattern.compat.fpsmatch.map.FpsMatchMapRegistry;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class FpsMatchCoreGateway implements FpsMatchGateway {
    @Override
    public boolean isInMatch(UUID playerId) {
        return findRoomHandleByPlayerId(playerId).isPresent();
    }

    @Override
    public Optional<ModeRoomLifecyclePort> findRoomLifecyclePort(RoomId roomId) {
        return findRoomHandle(roomId).map(ModeRoomHandle::lifecyclePort);
    }

    @Override
    public Optional<ModeRoomLifecyclePort> findPlayerRoomLifecyclePort(ServerPlayer player) {
        return findPlayerRoomHandle(player).map(ModeRoomHandle::lifecyclePort);
    }

    @Override
    public Optional<ModeRoomReadPort> findRoomReadPort(RoomId roomId) {
        return findRoomHandle(roomId).flatMap(FpsMatchCoreGateway::legacyReadPort);
    }

    @Override
    public Optional<ModeRoomReadPort> findPlayerRoomReadPort(ServerPlayer player) {
        return findPlayerRoomHandle(player).flatMap(FpsMatchCoreGateway::legacyReadPort);
    }

    @Override
    public Optional<ModeRoomSummaryPort> findParticipantRoom(ServerPlayer player) {
        if (player == null || !FPSMCore.initialized()) {
            return Optional.empty();
        }
        return FPSMCore.getInstance().getMapByPlayer(player)
                .flatMap(FpsMatchCoreGateway::roomHandle)
                .filter(FpsMatchCoreGateway::canMutateMatch)
                .map(ModeRoomHandle::summaryPort);
    }

    @Override
    public Optional<TeamRoomPort> findRoomTeamPort(RoomId roomId) {
        return findRoomHandle(roomId).flatMap(ModeRoomHandle::teamPort);
    }

    @Override
    public Optional<TeamRoomPort> findPlayerTeamRoomPort(ServerPlayer player) {
        return findPlayerRoomHandle(player).flatMap(ModeRoomHandle::teamPort);
    }

    @Override
    public Optional<ReadyStatePort> findPlayerReadyStatePort(ServerPlayer player) {
        return findPlayerRoomHandle(player).flatMap(ModeRoomHandle::readyPort);
    }

    @Override
    public Optional<VoteControlPort> findPlayerVoteControlPort(ServerPlayer player) {
        return findPlayerRoomHandle(player).filter(h -> com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.current()
                .map(service -> !service.blocked(h.roomId())).orElse(true)).flatMap(ModeRoomHandle::votePort);
    }

    @Override
    public Optional<ModeCombatEventPort> findPlayerCombatEventPort(ServerPlayer player) {
        return findPlayerRoomHandle(player).filter(FpsMatchCoreGateway::canMutateMatch).flatMap(ModeRoomHandle::combatEventPort);
    }

    @Override
    public Optional<ModeEntityCombatEventPort> findRoomEntityCombatEventPort(RoomId roomId) {
        return findRoomHandle(roomId).filter(FpsMatchCoreGateway::canMutateMatch).flatMap(ModeRoomHandle::entityCombatEventPort);
    }

    @Override
    public Optional<ModeEntityCombatEventPort> findEntityCombatEventPort(Entity entity) {
        return entityOwnershipRegistry().roomIdOf(entity)
                .flatMap(this::findRoomEntityCombatEventPort);
    }

    @Override
    public Optional<ModeEntityLifecyclePort> findRoomEntityLifecyclePort(RoomId roomId) {
        return findRoomHandle(roomId).flatMap(ModeRoomHandle::entityLifecyclePort);
    }

    @Override
    public Optional<ModeEntityLifecyclePort> findEntityLifecyclePort(Entity entity) {
        return entityOwnershipRegistry().roomIdOf(entity)
                .flatMap(this::findRoomEntityLifecyclePort);
    }

    @Override
    public Optional<ModeRosterPort> findRoomRosterPort(RoomId roomId) {
        return findRoomHandle(roomId).flatMap(ModeRoomHandle::rosterPort);
    }

    @Override
    public Optional<ModeRosterPort> findPlayerRosterPort(ServerPlayer player) {
        return findPlayerRoomHandle(player).flatMap(ModeRoomHandle::rosterPort);
    }

    @Override
    public Optional<ModeKitDistributionPort> findPlayerKitDistributionPort(ServerPlayer player) {
        return findPlayerRoomHandle(player).filter(FpsMatchCoreGateway::canMutateMatch).flatMap(ModeRoomHandle::kitDistributionPort);
    }

    @Override
    public Optional<ModeRuntimeStatePort> findRoomRuntimeStatePort(RoomId roomId) {
        return findRoomHandle(roomId).flatMap(ModeRoomHandle::runtimeStatePort);
    }

    @Override
    public Optional<ModeRuntimeStatePort> findPlayerRuntimeStatePort(ServerPlayer player) {
        return findPlayerRoomHandle(player).flatMap(ModeRoomHandle::runtimeStatePort);
    }

    @Override
    public Optional<ModeInteractableObjectPort> findPlayerInteractableObjectPort(ServerPlayer player) {
        return findPlayerRoomHandle(player).filter(FpsMatchCoreGateway::canMutateMatch).flatMap(ModeRoomHandle::interactableObjectPort);
    }

    @Override
    public Optional<ModePlayerRuntimeStatePort> findRoomStatePort(RoomId roomId) {
        return findRoomHandle(roomId).flatMap(ModeRoomHandle::playerRuntimeStatePort);
    }

    @Override
    public Optional<ModePlayerRuntimeStatePort> findPlayerStatePort(ServerPlayer player) {
        return findPlayerRoomHandle(player).flatMap(ModeRoomHandle::playerRuntimeStatePort);
    }

    @Override
    public Optional<ModeRespawnPolicyPort> findPlayerRespawnPolicyPort(ServerPlayer player) {
        return findPlayerRoomHandle(player).filter(FpsMatchCoreGateway::canMutateMatch).flatMap(ModeRoomHandle::respawnPolicyPort);
    }

    @Override
    public List<ModeRoomSummaryPort> listRoomSummaryPorts() {
        List<ModeRoomSummaryPort> ports = new ArrayList<>();
        for (ModeRoomHandle handle : listRoomHandles()) {
            ports.add(handle.summaryPort());
        }
        return List.copyOf(ports);
    }

    @Override
    public List<ModeRoomReadPort> listRoomReadPorts() {
        List<ModeRoomReadPort> ports = new ArrayList<>();
        for (ModeRoomHandle handle : listRoomHandles()) {
            legacyReadPort(handle).ifPresent(ports::add);
        }
        return List.copyOf(ports);
    }

    @Override
    public List<ModeRoomTickPort> listRoomTickPorts() {
        List<ModeRoomTickPort> ports = new ArrayList<>();
        for (ModeRoomHandle handle : listRoomHandles()) {
            handle.tickPort().ifPresent(ports::add);
        }
        return List.copyOf(ports);
    }

    @Override
    public List<ModePlayerRuntimeStatePort> listRoomStatePorts() {
        List<ModePlayerRuntimeStatePort> ports = new ArrayList<>();
        for (ModeRoomHandle handle : listRoomHandles()) {
            handle.playerRuntimeStatePort().ifPresent(ports::add);
        }
        return List.copyOf(ports);
    }

    @Override
    public ModeEntityOwnershipRegistry entityOwnershipRegistry() {
        return ModeEntityOwnershipRegistry.instance();
    }

    @Override
    public void leaveCurrentMapIfDifferent(ServerPlayer player, String targetMapName) {
        var source = findPlayerRoomHandle(player);
        if (source.isEmpty()) return;
        var targets = FpsMatchMapRegistry.namedMaps(targetMapName)
                .flatMap(map -> roomHandle(map).stream())
                .map(handle -> handle.summaryPort().roomId())
                .filter(room -> room.mapName().equals(targetMapName)).distinct().limit(2).toList();
        // Old callers provide a map name only. Ambiguous names cannot identify a destination across modes.
        if (targets.size() == 1 && !targets.get(0).equals(source.get().roomId()))
            com.cdp.codpattern.app.match.service.ModeRoomInteractionService.joinRoom(player, targets.get(0).encode(), null);
    }

    @Override
    public Optional<String> leaveCurrentMapIncludingSpectator(ServerPlayer player) {
        Optional<ModeRoomHandle> handleOptional = findPlayerRoomHandle(player);
        handleOptional.ifPresent(handle -> handle.lifecyclePort().leave(player));
        return handleOptional.map(handle -> handle.roomId().mapName());
    }

    private static boolean canMutateMatch(ModeRoomHandle handle) {
        return com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.current()
                .map(service -> !service.terminated(handle.roomId())).orElse(true);
    }

    private static Optional<ModeRoomHandle> findRoomHandle(RoomId roomId) {
        if (roomId == null || !FPSMCore.initialized()) {
            return Optional.empty();
        }
        String canonicalGameType = GameModeRegistry.canonicalize(roomId.gameType());
        // Re-resolve the current registration, then use its own cached handle and the existing storage guard.
        return FPSMCore.getInstance().getMapByTypeWithName(canonicalGameType, roomId.mapName())
                .flatMap(FpsMatchCoreGateway::roomHandle)
                .filter(handle -> roomId.mapName().equals(handle.roomId().mapName())
                        && canonicalGameType.equals(GameModeRegistry.canonicalize(handle.roomId().gameType())));
    }

    private static Optional<ModeRoomHandle> findPlayerRoomHandle(ServerPlayer player) {
        if (player == null || !FPSMCore.initialized()) {
            return Optional.empty();
        }
        return FPSMCore.getInstance()
                .getMapByPlayerWithSpec(player)
                .flatMap(FpsMatchCoreGateway::roomHandle);
    }

    private static Optional<ModeRoomHandle> findRoomHandleByPlayerId(UUID playerId) {
        if (playerId == null || !FPSMCore.initialized()) {
            return Optional.empty();
        }
        return FPSMCore.getInstance()
                .getPlayerByUUID(playerId)
                .flatMap(FpsMatchCoreGateway::findPlayerRoomHandle);
    }

    private static List<ModeRoomHandle> listRoomHandles() {
        if (!FPSMCore.initialized()) {
            return List.of();
        }
        Map<String, List<BaseMap>> allMaps = FPSMCore.getInstance().getAllMaps();
        List<ModeRoomHandle> handles = new ArrayList<>();
        Set<String> handledGameTypes = new LinkedHashSet<>();
        for (ModeDescriptor descriptor : GameModeRegistry.orderedModes()) {
            String canonicalGameType = GameModeRegistry.canonicalize(descriptor.gameType());
            handledGameTypes.add(canonicalGameType);
            appendRoomHandles(allMaps.getOrDefault(canonicalGameType, List.of()), handles);
        }
        for (Map.Entry<String, List<BaseMap>> entry : allMaps.entrySet()) {
            String canonicalGameType = GameModeRegistry.canonicalize(entry.getKey());
            if (handledGameTypes.add(canonicalGameType)) {
                appendRoomHandles(entry.getValue(), handles);
            }
        }
        return List.copyOf(handles);
    }

    private static void appendRoomHandles(List<BaseMap> maps, List<ModeRoomHandle> handles) {
        for (BaseMap map : maps) {
            roomHandle(map).ifPresent(handles::add);
        }
    }

    public static Optional<ModeRoomHandle> roomHandle(BaseMap map) {
        if (map != null && !com.cdp.codpattern.config.storage.ServerMapStorage.canUse(map.getGameType())) return Optional.empty();
        return recoveryHandle(map);
    }

    /** Recovery must still reach the mode while management blocks admission to the map. */
    public static Optional<ModeRoomHandle> recoveryHandle(BaseMap map) {
        if (map != null) {
            Optional<ModeRoomHandle> providerHandle = GameModeRuntimeRegistry.find(map.getGameType())
                    .flatMap(provider -> provider.roomHandle(map));
            if (providerHandle.isPresent()) {
                return providerHandle;
            }
        }
        if (map instanceof ModeRoomBackedMap backedMap) {
            return Optional.ofNullable(backedMap.roomHandle());
        }
        return Optional.empty();
    }

    private static Optional<ModeRoomReadPort> legacyReadPort(ModeRoomHandle handle) {
        if (handle != null && handle.summaryPort() instanceof ModeRoomReadPort readPort) {
            return Optional.of(readPort);
        }
        return Optional.empty();
    }

}
