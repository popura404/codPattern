package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.config.tdm.CodTdmConfig;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

final class CodTdmTeamMembershipCoordinator {
    private static final int RECONNECT_GRACE_TICKS = 180 * 20;

    private final CodTdmTeamMembershipPort port;
    private final Consumer<ServerPlayer> leaveFromMapAction;
    private final Runnable resetGameAction;
    private final CodTdmLeaveRoomEffects leaveRoomEffects;

    CodTdmTeamMembershipCoordinator(
            CodTdmTeamMembershipPort port,
            Consumer<ServerPlayer> leaveFromMapAction,
            Runnable resetGameAction
    ) {
        this.port = port;
        this.leaveFromMapAction = leaveFromMapAction;
        this.resetGameAction = resetGameAction;
        this.leaveRoomEffects = new CodTdmLeaveRoomEffects(port.serverLevel(), port::mapName);
    }

    void evictRecoveredMember(UUID playerId) {
        port.clearTransientPlayerState(playerId);
        port.clearPlayerCombatStats(playerId);
        port.removePlayerFromVote(playerId);
        port.clearSpectatorPreferredTeam(playerId);
        port.clearDisconnected(playerId);
    }

    void leaveRoom(ServerPlayer player) {
        UUID playerId = player.getUUID();
        port.clearTransientPlayerState(playerId);
        port.clearPlayerCombatStats(playerId);
        port.removePlayerFromVote(playerId);
        port.clearSpectatorPreferredTeam(playerId);
        port.clearDisconnected(playerId);

        // Only ordinary active-room departures visit the match-end point and play its sound.
        if (!port.isWaitingPhase() && !RoomTerminationService.get(player.server).transferring(playerId)) {
            if (!port.hasMatchEndTeleportPoint()) {
                leaveRoomEffects.notifyMissingEndTeleport(player);
            } else if (!port.teleportPlayerToMatchEndPoint(player)) {
                leaveRoomEffects.notifyUnusableEndTeleport(player);
            } else {
                leaveRoomEffects.playTeleportSound(player);
            }
        }
        leaveRoomEffects.sendLeaveStatePackets(player);
        port.clearPlayerInventory(player);
        leaveFromMapAction.accept(player);
        if (!port.isWaitingPhase() && !port.hasJoinedPlayers()) {
            resetGameAction.run();
        }
        port.syncToClient();
    }

    void handleUnexpectedDisconnect(ServerPlayer player) {
        if (player == null) {
            return;
        }
        UUID playerId = player.getUUID();
        port.clearTransientPlayerState(playerId);
        port.markDisconnected(playerId, RECONNECT_GRACE_TICKS);
        port.syncToClient();
    }

    boolean handleReconnect(ServerPlayer player) {
        if (player == null || !port.disconnectedGraceTimers().containsKey(player.getUUID())) return false;
        port.clearDisconnected(player.getUUID());
        return port.findTeamNameByPlayer(player).isPresent();
    }

    void tickDisconnectedPlayers() {
        Iterator<Map.Entry<UUID, Integer>> iterator = port.disconnectedGraceTimers().entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Integer> entry = iterator.next();
            int nextTicks = entry.getValue() - 1;
            if (nextTicks > 0) {
                entry.setValue(nextTicks);
                continue;
            }

            UUID playerId = entry.getKey();
            if (!port.expireDisconnectedMember(playerId)) {
                entry.setValue(100);
                continue;
            }
            iterator.remove();
            port.clearTransientPlayerState(playerId);
            port.clearPlayerCombatStats(playerId);
            port.removePlayerFromVote(playerId);
            port.clearSpectatorPreferredTeam(playerId);
            if (!port.isWaitingPhase() && !port.hasJoinedPlayers()) {
                resetGameAction.run();
                return; // reset also clears any other (e.g. spectator) grace timers
            }
            port.syncToClient();
        }
    }

    void switchTeam(ServerPlayer player, String teamName) {
        if (!port.isWaitingPhase()) {
            player.sendSystemMessage(Component.translatable("message.codpattern.game.team_switch_locked"));
            return;
        }
        if (!port.hasTeam(teamName)) {
            player.sendSystemMessage(Component.translatable("message.codpattern.team.not_found", teamName));
            return;
        }

        Optional<String> currentTeamOpt = port.findTeamNameByPlayer(player);
        if (currentTeamOpt.isEmpty()) {
            player.sendSystemMessage(Component.translatable("message.codpattern.team.not_joined"));
            return;
        }

        String currentTeam = currentTeamOpt.get();
        if (currentTeam.equals(teamName)) {
            return;
        }
        if (port.isTeamFull(teamName)) {
            player.sendSystemMessage(Component.translatable("message.codpattern.team.full"));
            return;
        }

        int maxTeamDiff = CodTdmConfig.getConfig().getMaxTeamDiff();
        if (!port.canSwitchWithBalance(currentTeam, teamName, maxTeamDiff)) {
            player.sendSystemMessage(Component.translatable("message.codpattern.team.balance_exceeded"));
            return;
        }

        // MapTeams replaces the previous membership only after map admission succeeds.
        port.joinTeam(teamName, player);
        if (port.findTeamNameByPlayer(player).filter(teamName::equals).isEmpty()) return;
        port.clearTransientPlayerState(player.getUUID());
        port.clearSpectatorPreferredTeam(player.getUUID());
        port.syncToClient();
    }

    void setSpectatorPreferredTeam(ServerPlayer player, String teamName) {
        if (player == null || teamName == null || teamName.isBlank()) {
            return;
        }
        port.setSpectatorPreferredTeam(player.getUUID(), teamName);
    }

    Optional<String> consumeSpectatorPreferredTeam(ServerPlayer player) {
        if (player == null) {
            return Optional.empty();
        }
        UUID playerId = player.getUUID();
        Optional<String> preferredTeam = port.getSpectatorPreferredTeam(playerId);
        port.clearSpectatorPreferredTeam(playerId);
        return preferredTeam;
    }
}
