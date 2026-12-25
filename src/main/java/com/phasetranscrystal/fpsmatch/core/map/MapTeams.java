package com.phasetranscrystal.fpsmatch.core.map;

import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.PlayerData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public class MapTeams {
    protected final ServerLevel level;
    protected final BaseMap map;
    private final String constructionGameType;

    private final Map<String, BaseTeam> teams = new LinkedHashMap<>();
    private final Map<UUID, PlayerData> unteamed = new LinkedHashMap<>();
    private final java.util.Set<String> createdScoreboardTeams = new java.util.LinkedHashSet<>();
    private final BaseTeam spectatorTeam;

    public MapTeams(ServerLevel level, BaseMap map) {
        this(level, map, null);
    }

    public MapTeams(ServerLevel level, BaseMap map, String gameType) {
        this.level = level;
        this.map = map;
        this.constructionGameType = gameType;
        this.spectatorTeam = addTeam("spectator", -1, false);
        BlockPos center = BlockPos.containing(map.mapArea.getAABB().getCenter());
        this.spectatorTeam.addSpawnPointData(new SpawnPointData(map.getServerLevel().dimension(), center, 0.0F, 0.0F));
    }

    private String scoreboardName(String gameType, String teamName) {
        // Preserve existing faction keys. A suffix such as red_kortac must not alias another map's kortac.
        return gameType + "_" + map.getMapName() + "_" + teamName.replace("%", "%25").replace("_", "%5F");
    }

    public BaseTeam addTeam(String teamName, int limit, boolean addToSystem) {
        String gameType = constructionGameType != null ? constructionGameType : map.getGameType();
        String fixedName = scoreboardName(gameType, teamName);
        PlayerTeam playerTeam = level.getScoreboard().getPlayerTeam(fixedName);
        if (playerTeam == null) {
            com.cdp.codpattern.app.match.management.MapMutationResources.beforeCreateScoreboardTeam(fixedName);
            playerTeam = level.getScoreboard().addPlayerTeam(fixedName);
            createdScoreboardTeams.add(fixedName);
        } else {
            com.cdp.codpattern.app.match.management.MapMutationResources.reusedScoreboardTeam(fixedName);
        }
        BaseTeam team = new BaseTeam(gameType, map.getMapName(), teamName, limit, playerTeam,
                this::teamMembershipChanged);
        if (addToSystem) {
            BaseTeam previous = teams.put(teamName, team);
            if (previous != null) {
                for (UUID id : previous.getPlayerList()) FPSMCore.membershipChanged(map, id);
            }
            if (FPSMCore.initialized() && FPSMCore.getInstance().isRegistered(map)) {
                CodTdmRoomManager.getInstance().markRoomListDirty();
            }
        }
        return team;
    }

    private void teamMembershipChanged(BaseTeam team, UUID id) {
        if (team == spectatorTeam || teams.get(team.name) == team) FPSMCore.membershipChanged(map, id);
    }

    public BaseTeam addTeam(String teamName, int limit) {
        return addTeam(teamName, limit, true);
    }

    /** Explicit opt-in for modes using the catalog. Existing addon constructors can keep using addTeam. */
    public List<BaseTeam> createRegisteredTeams() {
        String gameType = constructionGameType != null ? constructionGameType : map.getGameType();
        List<BaseTeam> registered = new ArrayList<>();
        for (var definition : TeamRegistry.current().forMode(gameType)) {
            BaseTeam team = teams.get(definition.name());
            if (team == null) team = addTeam(definition.name(), definition.maxPlayers());
            registered.add(team);
        }
        return List.copyOf(registered);
    }

    /** Removes only teams acquired by this instance, after all players have left. */
    public void retireCreatedScoreboardTeams() {
        if (hasMembers()) throw new IllegalStateException("Map still has players");
        for (String name : createdScoreboardTeamNames()) {
            PlayerTeam team = level.getScoreboard().getPlayerTeam(name);
            if (team == null) continue;
            if (!team.getPlayers().isEmpty()) throw new IllegalStateException("Scoreboard team still has players: " + name);
            level.getScoreboard().removePlayerTeam(team);
        }
        createdScoreboardTeams.clear();
    }

    public java.util.Set<String> createdScoreboardTeamNames() {
        java.util.Set<String> exclusive = new java.util.HashSet<>(createdScoreboardTeams);
        if (com.phasetranscrystal.fpsmatch.core.FPSMCore.initialized()) {
            com.phasetranscrystal.fpsmatch.core.FPSMCore.getInstance().getAllMaps().values().stream()
                    .flatMap(java.util.Collection::stream).filter(other -> other != map).forEach(other -> {
                        var roster = other.getMapTeams();
                        roster.getTeams().forEach(team -> exclusive.remove(team.getPlayerTeam().getName()));
                        exclusive.remove(roster.getSpectatorTeam().getPlayerTeam().getName());
                    });
        }
        return java.util.Set.copyOf(exclusive);
    }

    /** Snapshot actual scoreboard identities. A pre-existing team loaded from a world is borrowed, never adopted. */
    public Map<String, PlayerTeam> replacementTeams() {
        if (hasMembers()) throw new IllegalStateException("Occupied room");
        var entries = new LinkedHashMap<String, PlayerTeam>();
        var all = getTeams();
        all.add(spectatorTeam);
        for (var team : all) {
            String name = scoreboardName(map.getGameType(), team.name);
            var entry = team.getPlayerTeam();
            if (entry != level.getScoreboard().getPlayerTeam(name) || !entry.getPlayers().isEmpty()
                    || entries.put(name, entry) != null)
                throw new IllegalStateException("Unavailable scoreboard entry: " + name);
        }
        if (!entries.keySet().containsAll(createdScoreboardTeams))
            throw new IllegalStateException("Unaccounted scoreboard ownership");
        var core = FPSMCore.getInstance();
        if (core.isRegistered(map)) {
            for (BaseMap other : core.registeredMaps()) {
                if (other == map) continue;
                var roster = other.getMapTeams();
                if (entries.containsKey(roster.spectatorTeam.getPlayerTeam().getName())
                        || roster.teams.values().stream().anyMatch(team -> entries.containsKey(team.getPlayerTeam().getName())))
                    throw new IllegalStateException("Shared scoreboard ownership");
            }
        }
        return Map.copyOf(entries);
    }

    /** After an indexed exchange move only the original instance's retirement responsibility. */
    public void transferScoreboardTeamsTo(MapTeams target) {
        var core = FPSMCore.getInstance();
        if (!level.getServer().isSameThread() || level != target.level || core.isRegistered(map)
                || !core.isRegistered(target.map) || !map.getGameType().equals(target.map.getGameType())
                || !map.getMapName().equals(target.map.getMapName()) || !target.createdScoreboardTeams.isEmpty()
                || !com.cdp.codpattern.config.storage.ServerMapStorage.get(level.getServer()).managementReserved(map.getGameType())
                || !replacementTeams().equals(target.replacementTeams()))
            throw new IllegalStateException("Invalid scoreboard exchange");
        target.createdScoreboardTeams.addAll(createdScoreboardTeams);
        createdScoreboardTeams.clear();
    }

    public Optional<BaseTeam> getTeamByPlayer(Player player) {
        UUID id = player.getUUID();
        for (BaseTeam team : teams.values()) {
            if (team.hasPlayer(id)) return Optional.of(team);
        }
        return Optional.empty();
    }

    public Optional<BaseTeam> getTeamByName(String teamName) {
        return Optional.ofNullable(teams.get(teamName));
    }

    boolean hasParticipant(UUID playerId) {
        if (unteamed.containsKey(playerId)) return true;
        for (BaseTeam team : teams.values()) {
            if (team.hasPlayer(playerId)) return true;
        }
        return false;
    }

    /** Includes independent spectators and retained offline members. */
    public boolean hasMembers() {
        if (!unteamed.isEmpty() || spectatorTeam.getPlayerCount() != 0) return true;
        for (BaseTeam team : teams.values()) {
            if (team.getPlayerCount() != 0) return true;
        }
        return false;
    }

    public List<PlayerData> getJoinedPlayers() {
        List<PlayerData> data = new ArrayList<>(unteamed.values());
        teams.values().forEach(team -> data.addAll(team.getPlayersData()));
        return data;
    }

    public List<UUID> getJoinedUUID() {
        List<UUID> data = new ArrayList<>(unteamed.keySet());
        teams.values().forEach(team -> data.addAll(team.getPlayerList()));
        return data;
    }

    public List<UUID> getJoinedPlayersWithSpec() {
        List<UUID> data = getJoinedUUID();
        data.addAll(spectatorTeam.getPlayerList());
        return data;
    }

    public List<UUID> getSpecPlayers() {
        return spectatorTeam.getPlayerList();
    }

    public boolean checkTeam(String teamName) {
        return teams.containsKey(teamName);
    }

    public boolean testTeamIsFull(String teamName) {
        BaseTeam team = teams.get(teamName);
        return team != null && team.getPlayerLimit() != -1 && team.getPlayerCount() >= team.getPlayerLimit();
    }

    public List<BaseTeam> getTeams() {
        return new ArrayList<>(teams.values());
    }

    public BaseTeam getSpectatorTeam() {
        return spectatorTeam;
    }

    public void joinTeam(String teamName, ServerPlayer player) {
        BaseTeam team = teams.get(teamName);
        if (team == null || testTeamIsFull(teamName)) {
            return;
        }
        leaveTeam(player);
        team.join(player);
    }

    void joinUnteamed(ServerPlayer player) {
        if (unteamed.containsKey(player.getUUID())) return;
        leaveTeam(player);
        unteamed.put(player.getUUID(), new PlayerData(player));
        FPSMCore.membershipChanged(map, player.getUUID());
    }

    public void leaveTeam(ServerPlayer player) {
        if (unteamed.remove(player.getUUID()) != null) FPSMCore.membershipChanged(map, player.getUUID());
        if (spectatorTeam.hasPlayer(player.getUUID())) {
            spectatorTeam.leave(player);
            return;
        }
        teams.values().forEach(team -> team.leave(player));
    }

    public boolean removePlayer(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        if (unteamed.remove(playerId) != null) {
            FPSMCore.membershipChanged(map, playerId);
            return true;
        }
        if (removePlayerFromTeam(spectatorTeam, playerId)) return true;
        for (BaseTeam team : teams.values()) {
            if (removePlayerFromTeam(team, playerId)) {
                return true;
            }
        }
        return false;
    }

    public List<UUID> removeOfflinePlayers() {
        List<UUID> removedPlayers = new ArrayList<>();
        for (var it = unteamed.values().iterator(); it.hasNext();) {
            PlayerData player = it.next();
            if (!player.isOnline()) {
                it.remove();
                FPSMCore.membershipChanged(map, player.getOwner());
                removedPlayers.add(player.getOwner());
            }
        }
        removeOfflinePlayersFromTeam(spectatorTeam, removedPlayers);
        teams.values().forEach(team -> removeOfflinePlayersFromTeam(team, removedPlayers));
        return removedPlayers;
    }

    private void removeOfflinePlayersFromTeam(BaseTeam team, List<UUID> removedPlayers) {
        for (PlayerData playerData : new ArrayList<>(team.getPlayersData())) {
            if (playerData == null || playerData.isOnline()) {
                continue;
            }
            if (removePlayerFromTeam(team, playerData.getOwner())) {
                removedPlayers.add(playerData.getOwner());
            }
        }
    }

    private boolean removePlayerFromTeam(BaseTeam team, UUID playerId) {
        if (team == null || playerId == null) {
            return false;
        }
        Optional<PlayerData> playerDataOptional = team.getPlayerData(playerId);
        if (playerDataOptional.isEmpty()) {
            return false;
        }
        PlayerData playerData = playerDataOptional.get();
        team.delPlayer(playerId);
        String scoreboardName = playerData.scoreboardName();
        if (!scoreboardName.isBlank()) {
            level.getScoreboard().removePlayerFromTeam(scoreboardName, team.getPlayerTeam());
        }
        return true;
    }
}
