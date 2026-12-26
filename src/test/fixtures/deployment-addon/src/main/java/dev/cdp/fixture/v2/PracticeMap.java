package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.ModeRoomBackedMap;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.editor.ModeEndTeleportSupport;
import com.cdp.codpattern.app.match.model.*;
import com.cdp.codpattern.app.match.model.result.ModeOperationResult;
import com.cdp.codpattern.app.match.port.ModeRoomEvictionPort;
import com.cdp.codpattern.app.match.port.ModeRoomLifecyclePort;
import com.cdp.codpattern.app.match.port.ModeRoomSummaryPort;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndContext;
import com.cdp.codpattern.app.match.runtime.termination.ModeForceEndHandler;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import com.phasetranscrystal.fpsmatch.core.map.EndTeleportMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** An editor-only room. Roles are geometric scopes and never grant team membership. */
final class PracticeMap extends BaseMap implements ModeRoomBackedMap, EndTeleportMap<PracticeMap>,
        ModeRoomEvictionPort, ModeForceEndHandler {
    private final ModeRoomHandle handle;
    private PracticeData data;

    PracticeMap(ServerLevel level, PracticeData data) {
        super(level, checkedName(level, data), data.area(), PracticeModule.MODE);
        this.data = data;
        Room room = new Room();
        handle = ModeRoomHandle.builder(room.roomId(), room, room)
                .withMapEdit(ModeEndTeleportSupport.editor(room::configuredEndPoint, this::setMatchEndTeleportPoint))
                .build();
    }

    private static String checkedName(ServerLevel level, PracticeData data) {
        if (!level.dimension().location().equals(data.level())) throw new IllegalArgumentException("Wrong dimension");
        return data.name();
    }

    PracticeData data() { return data; }

    void replace(PracticeData next) {
        if (isStart || getMapTeams().hasMembers() || !checkedName(getServerLevel(), next).equals(getMapName())
                || !next.area().equals(getMapArea())) throw new IllegalStateException("Not an idle matching room");
        data = next;
    }

    @Override public PracticeMap getMap() { return this; }
    @Override public String getGameType() { return PracticeModule.MODE; }
    @Override public ModeRoomHandle roomHandle() { return handle; }
    @Override public void setMatchEndTeleportPoint(SpawnPointData point) { replace(data.withEnd(point)); }
    @Override public Set<UUID> deletionMembers() { return Set.copyOf(getMapTeams().getJoinedPlayersWithSpec()); }
    @Override public void evictRecoveredMember(UUID player) { getMapTeams().removePlayer(player); }
    @Override public ModeForceEndHandler forceEndHandler() { return this; }
    @Override public ModeOperationResult<Void> stop(ForceEndContext context) {
        resetGame();
        return ModeOperationResult.success(null);
    }
    @Override public ModeOperationResult<Void> cleanup(ForceEndContext context) {
        if (getMapTeams().hasMembers()) throw new IllegalStateException("Unexpected practice occupants");
        return ModeOperationResult.success(null);
    }

    // No gameplay or player admission. The host owns editor replication and the spectator center.
    @Override public void joinSpec(ServerPlayer player) { }
    @Override public void syncToClient() { }
    @Override public void startGame() { throw new UnsupportedOperationException("Editor-only practice map"); }
    @Override public boolean victoryGoal() { return false; }
    @Override public void victory() { resetGame(); }
    @Override public void resetGame() { isStart = false; }

    private final class Room implements ModeRoomLifecyclePort, ModeRoomSummaryPort {
        @Override public RoomId roomId() { return RoomId.of(gameType(), mapName()); }
        @Override public String gameType() { return getGameType(); }
        @Override public String mapName() { return getMapName(); }
        @Override public String modeDisplayNameKey() { return PracticeModule.TITLE; }
        @Override public String lifecycleStateKey() { return "WAITING"; }
        @Override public boolean isJoinable() { return false; }
        @Override public boolean isRunning() { return isStart; }
        @Override public int playerCount() { return deletionMembers().size(); }
        @Override public int maxPlayers() { return 0; }
        @Override public int remainingTimeTicks() { return 0; }
        @Override public List<RoomSummaryMetric> metrics() { return List.of(); }
        @Override public AreaData mapArea() { return getMapArea(); }
        @Override public String dimensionId() { return data.level().toString(); }
        @Override public boolean supportsConfiguredEndPoint() { return true; }
        @Override public Optional<SpawnPointData> configuredEndPoint() { return data.end(); }
        @Override public JoinRoomResult join(ServerPlayer player, JoinRoomRequest request) {
            return JoinRoomResult.failure(roomId(), "EDITOR_ONLY", "");
        }
        @Override public LeaveRoomResult leave(ServerPlayer player) {
            return LeaveRoomResult.failure(roomId(), "NOT_JOINED", "");
        }
        @Override public void syncToClient() { PracticeMap.this.syncToClient(); }
        @Override public ModeForceEndHandler forceEndHandler() { return PracticeMap.this; }
    }
}
