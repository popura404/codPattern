package com.cdp.codpattern.app.tdm.port;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.port.ModeRoomActionPort;
import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.TeamSpawnProfile;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;
import java.util.UUID;

public interface CodTdmActionPort extends ModeRoomActionPort {
    @Override
    default RoomId roomId() {
        return RoomId.of(gameType(), mapName());
    }

    @Override
    default String gameType() {
        return BuiltInGameModes.FRONTLINE;
    }

    String mapName();

    /** Server thread only. Returns true if this PLAYING match accepted the team as winner. */
    default boolean forceVictory(String teamName) {
        return false;
    }

    default boolean addTeamScore(String teamName, int amount) {
        return false;
    }

    void onPlayerDamaged(ServerPlayer player);

    void onPlayerKill(ServerPlayer killer, ServerPlayer victim);

    void onPlayerDead(ServerPlayer player, ServerPlayer killer);

    void leaveRoom(ServerPlayer player);

    void switchTeam(ServerPlayer player, String teamName);

    void joinTeam(String teamName, ServerPlayer player);

    void joinSpectator(ServerPlayer player);

    void respawnPlayerNow(ServerPlayer player);

    void syncToClient();

    void applyTeamSpawnProfile(String teamName, int playerLimit, TeamSpawnProfile spawnProfile);

    void setMatchEndTeleportPoint(SpawnPointData point);

    boolean initiateStartVote(UUID initiator);

    boolean initiateEndVote(UUID initiator);

    boolean submitVoteResponse(UUID playerId, long voteId, boolean accepted);

    void initializeReadyState(ServerPlayer player);

    boolean setPlayerReady(ServerPlayer player, boolean ready);

    void setSpectatorPreferredTeam(ServerPlayer player, String teamName);

    Optional<String> consumeSpectatorPreferredTeam(ServerPlayer player);

    void requestRosterResync(ServerPlayer player);

    void requestRosterPreview(ServerPlayer player);
}
