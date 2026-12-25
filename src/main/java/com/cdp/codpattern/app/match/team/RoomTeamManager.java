package com.cdp.codpattern.app.match.team;

import com.cdp.codpattern.app.match.ModeRoomBackedMap;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.model.JoinRoomRequest;
import com.cdp.codpattern.app.match.model.JoinRoomResult;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.port.ModeRoomReadPort;
import com.cdp.codpattern.app.match.port.TeamRoomPort;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Server-thread view of an existing room. Membership and score changes go through its mode ports. */
public final class RoomTeamManager {
    private final BaseMap map;
    private final ModeRoomHandle room;
    private final TeamRoomPort teams;

    private RoomTeamManager(BaseMap map, ModeRoomHandle room) {
        this.map = map;
        this.room = room;
        this.teams = room.teamPort().orElseThrow(() -> new IllegalArgumentException("No team port: " + room.roomId()));
    }

    public static <T extends BaseMap & ModeRoomBackedMap> RoomTeamManager of(T map) {
        return new RoomTeamManager(map, map.roomHandle());
    }

    public List<TeamDescriptor> getAllTeams() {
        return teams.teamDescriptors();
    }

    public List<UUID> getPlayers(String teamName) {
        return map.getMapTeams().getTeamByName(teamName).map(team -> List.copyOf(team.getPlayerList())).orElse(List.of());
    }

    public Optional<String> getPlayerTeam(ServerPlayer player) {
        return player == null ? Optional.empty() : teams.findTeamNameByPlayer(player);
    }

    public boolean isEnemy(ServerPlayer first, ServerPlayer second) {
        if (first == null || second == null || first.getUUID().equals(second.getUUID())) return false;
        var rules = TeamRegistry.current().rules(room.roomId().gameType());
        return getPlayerTeam(first).flatMap(a -> getPlayerTeam(second).map(b -> rules.isEnemy(a, b))).orElse(false);
    }

    public Map<String, Integer> scores() {
        return room.summaryPort() instanceof ModeRoomReadPort read ? Map.copyOf(read.getTeamScoresSnapshot()) : Map.of();
    }

    public JoinRoomResult join(ServerPlayer player, String teamName) {
        if (!available() || !validPlayer(player)) return JoinRoomResult.failure(room.roomId(), "ROOM_UNAVAILABLE", "");
        if (teamName == null || teamName.isBlank() || !teams.hasTeam(teamName))
            return JoinRoomResult.failure(room.roomId(), "TEAM_NOT_FOUND", "");
        return room.lifecyclePort().join(player, JoinRoomRequest.team(teamName));
    }

    public JoinRoomResult autoJoin(ServerPlayer player) {
        if (!available() || !validPlayer(player)) return JoinRoomResult.failure(room.roomId(), "ROOM_UNAVAILABLE", "");
        return room.lifecyclePort().join(player, JoinRoomRequest.autoTeam());
    }

    public boolean switchTeam(ServerPlayer player, String teamName) {
        if (!available() || !validPlayer(player) || teamName == null || !teams.hasTeam(teamName)) return false;
        teams.switchTeam(player, teamName);
        return getPlayerTeam(player).filter(teamName::equals).isPresent();
    }

    public boolean addScore(String teamName, int amount) {
        return available() && teamName != null && teams.hasTeam(teamName) && teams.addScore(teamName, amount);
    }

    private boolean validPlayer(ServerPlayer player) {
        return player != null && player.server == map.getServerLevel().getServer();
    }

    private boolean available() {
        return map.getServerLevel().getServer().isSameThread()
                && FPSMCore.getInstance().getMapByTypeWithName(room.roomId().gameType(), room.roomId().mapName())
                .orElse(null) == map && !map.recoveryBlocked();
    }
}
