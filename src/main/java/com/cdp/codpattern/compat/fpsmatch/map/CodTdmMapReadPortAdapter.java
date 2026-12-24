package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.match.model.RoomSummarySnapshots;
import com.cdp.codpattern.app.tactical.port.CodTacticalTdmReadPort;
import com.cdp.codpattern.app.teammatch.TeamMatchPolicy;
import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.app.tdm.model.CodTdmTeamPersistenceSnapshot;
import com.cdp.codpattern.app.tdm.port.CodTdmReadPort;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

class CodTdmMapReadPortAdapter implements CodTdmReadPort, RoomSummarySnapshots.Keyed {
    private final TeamMatchPolicy policy;
    private final CodTdmMap map;
    private final TeamRules rules;
    private final CodTdmMapReadRuntime readRuntime;

    protected CodTdmMapReadPortAdapter(
            TeamMatchPolicy policy,
            CodTdmMap map,
            CodTdmMapReadRuntime readRuntime
    ) {
        this.policy = policy;
        this.map = map;
        this.rules = readRuntime.matchState().rules;
        this.readRuntime = readRuntime;
    }

    static CodTdmReadPort fromMap(
            TeamMatchPolicy policy,
            CodTdmMap map,
            CodTdmMapReadRuntime readRuntime
    ) {
        if (policy.tacticalCompatibilityPorts()) {
            return new TacticalReadPortAdapter(policy, map, readRuntime);
        }
        return new CodTdmMapReadPortAdapter(policy, map, readRuntime);
    }

    // RoomId selects the frozen descriptor and capabilities. Metrics are derived from
    // these same team scores. Both getters return private copies, never live maps.
    private record SummaryKey(String phase, int remainingTicks, int capacity,
                              Map<String, Integer> counts, Map<String, Integer> scores) {}

    @Override
    public Object summaryKey() {
        return new SummaryKey(lifecycleStateKey(), remainingTimeTicks(), maxPlayers(),
                getTeamPlayerCountsSnapshot(), getTeamScoresSnapshot());
    }

    @Override
    public String gameType() {
        return policy.gameType();
    }

    @Override
    public String mapName() {
        return map.mapName;
    }

    @Override
    public boolean containsJoinedPlayer(UUID playerId) {
        return map.checkGameHasPlayer(playerId);
    }

    @Override
    public boolean containsSpectator(ServerPlayer player) {
        return map.checkSpecHasPlayer(player);
    }

    @Override
    public boolean isStarted() {
        return map.isStart;
    }

    @Override
    public String phaseName() {
        return readRuntime.phaseName();
    }

    @Override
    public boolean isPlayingPhase() {
        return readRuntime.isPlayingPhase();
    }

    @Override
    public boolean isWaitingPhase() {
        return readRuntime.isWaitingPhase() && com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService.current()
                .map(service -> !service.blocked(roomId())).orElse(true);
    }

    @Override
    public boolean canDealDamage() {
        return readRuntime.canDealDamage();
    }

    @Override
    public boolean isPlayerInvincible(UUID playerId) {
        return readRuntime.isPlayerInvincible(playerId);
    }

    @Override
    public boolean hasMatchEndTeleportPoint() {
        return readRuntime.hasMatchEndTeleportPoint();
    }

    @Override
    public int getRemainingTimeTicks() {
        return readRuntime.remainingTimeTicks();
    }

    @Override
    public Map<String, Integer> getTeamScoresSnapshot() {
        return readRuntime.teamScoresSnapshot();
    }

    @Override
    public Map<String, Integer> getTeamPlayerCountsSnapshot() {
        return CodTdmMapTeamViews.teamPlayerCountsSnapshot(map);
    }

    @Override
    public int getMaxPlayerCapacity() {
        return CodTdmMapTeamViews.maxPlayerCapacity(map);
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
    public Optional<String> chooseAutoJoinTeam(int maxTeamDiff) {
        return rules.autoJoin(List.copyOf(CodTdmMapTeamViews.teamBalanceSnapshots(map)), this::isTeamFull, maxTeamDiff);
    }

    @Override
    public boolean canJoinWithBalance(String teamName, int maxTeamDiff) {
        return rules.canJoin(List.copyOf(CodTdmMapTeamViews.teamBalanceSnapshots(map)), teamName, maxTeamDiff);
    }

    @Override
    public AreaData mapArea() {
        return map.getMapArea();
    }

    @Override
    public String dimensionId() {
        return map.getServerLevel().dimension().location().toString();
    }

    @Override
    public List<CodTdmTeamPersistenceSnapshot> teamPersistenceSnapshots() {
        return CodTdmMapTeamViews.teamPersistenceSnapshots(map);
    }

    @Override
    public Optional<SpawnPointData> matchEndTeleportPoint() {
        return readRuntime.matchEndTeleportPoint();
    }

    private static final class TacticalReadPortAdapter extends CodTdmMapReadPortAdapter
            implements CodTacticalTdmReadPort {
        private TacticalReadPortAdapter(
                TeamMatchPolicy policy,
                CodTdmMap map,
                CodTdmMapReadRuntime readRuntime
        ) {
            super(policy, map, readRuntime);
        }
    }
}
