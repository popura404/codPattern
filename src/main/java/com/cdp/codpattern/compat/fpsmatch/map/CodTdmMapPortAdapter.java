package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.app.tdm.service.TeamPlayerSnapshotService;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

record CodTdmMapPortAdapter(CodTdmMap map)
        implements CodTdmCoordinatorComposition.MapPort, CodTdmHooksComposition.MapPort {

    @Override
    public boolean hasMembers() {
        // A custom subclass may project members outside the built-in teams.
        if (map.getClass() != CodTdmMap.class && map.getClass() != CodTacticalTdmMap.class) return true;
        return map.getMapTeams().hasMembers();
    }

    @Override
    public boolean containsJoinedPlayer(UUID playerId) {
        return map.checkGameHasPlayer(playerId);
    }

    @Override
    public void syncToClient() {
        map.syncToClient();
    }

    @Override
    public List<TeamRules.TeamSnapshot> teamBalanceSnapshots() {
        return CodTdmMapTeamViews.teamBalanceSnapshots(map);
    }

    @Override
    public boolean hasTeam(String teamName) {
        return map.getMapTeams().checkTeam(teamName);
    }

    @Override
    public boolean isTeamFull(String teamName) {
        return map.getMapTeams().testTeamIsFull(teamName);
    }

    @Override
    public Optional<String> findTeamNameByPlayer(ServerPlayer player) {
        return CodTdmMapTeamViews.findTeamNameByPlayer(map, player);
    }

    @Override
    public void joinTeam(String teamName, ServerPlayer player) {
        map.join(teamName, player);
    }

    @Override
    public void clearDepartureInventory(ServerPlayer player) {
        RoomTerminationService.get(serverLevel().getServer()).clearDepartureInventory(map, player);
    }

    @Override
    public boolean expireDisconnectedMember(UUID playerId) {
        var server = serverLevel().getServer();
        var recovery = RoomTerminationService.get(server);
        if (!recovery.prepareOfflineDeparture(map, playerId)) return false;
        map.getMapTeams().removePlayer(playerId);
        // Login can overlap a retry after a failed ledger write.
        var player = server.getPlayerList().getPlayer(playerId);
        if (player != null) recovery.recoverOnLogin(player);
        return true;
    }

    @Override
    public String gameType() {
        return map.getGameType();
    }

    @Override
    public ServerLevel serverLevel() {
        return map.getServerLevel();
    }

    @Override
    public AreaData mapArea() {
        return map.getMapArea();
    }

    @Override
    public Player findPlayerById(UUID playerId) {
        return serverLevel().getPlayerByUUID(playerId);
    }

    @Override
    public List<ServerPlayer> joinedPlayers() {
        return CodTdmMapTeamViews.joinedPlayers(map);
    }

    @Override
    public List<ServerPlayer> spectatorPlayers() {
        return CodTdmMapTeamViews.spectatorPlayers(map);
    }

    @Override
    public List<String> randomizeAllTeamSpawnsAndCollectMissingTeams() {
        return CodTdmMapTeamViews.randomizeAllTeamSpawnsAndCollectMissingTeams(map);
    }

    @Override
    public boolean teleportPlayerToRoundStartPoint(ServerPlayer player) {
        return map.teleportPlayerToRoundStartPoint(player);
    }

    @Override
    public void givePlayerKits(ServerPlayer player) {
        map.givePlayerKits(player);
    }

    @Override
    public void givePlayerKitsSilently(ServerPlayer player) {
        map.givePlayerKitsSilently(player);
    }

    @Override
    public List<TeamPlayerSnapshotService.TeamRoster> teamRosters() {
        return CodTdmMapTeamViews.teamRosters(map);
    }
}
