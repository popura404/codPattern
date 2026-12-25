package com.cdp.codpattern.fixture.team;

import com.cdp.codpattern.app.match.ModeRoomBackedMap;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.editor.ModeEndTeleportSupport;
import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.app.match.model.JoinRoomRequest;
import com.cdp.codpattern.app.match.model.JoinRoomResult;
import com.cdp.codpattern.app.match.model.LeaveRoomResult;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomSummaryMetric;
import com.cdp.codpattern.app.match.model.result.ModeOperationResult;
import com.cdp.codpattern.app.match.port.ModeRoomLifecyclePort;
import com.cdp.codpattern.app.match.port.ModeRoomSummaryPort;
import com.cdp.codpattern.app.match.runtime.player.PlayerStateRules;
import com.cdp.codpattern.app.match.runtime.player.PlayerStateRuleService;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndContext;
import com.cdp.codpattern.app.match.runtime.termination.ModeForceEndHandler;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.app.match.team.FreeForAll;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchGatewayProvider;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@GameTestHolder(TeamTestAddon.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FfaMembershipGameTests {
    /** Exercise real map registration without adding any synthetic playing team. */
    private static final class Fixture extends BaseMap implements ModeRoomBackedMap {
        private final Ports ports = new Ports();
        private SpawnPointData endPoint;
        private final ModeRoomHandle handle = ModeRoomHandle.builder(ports.roomId(), ports, ports)
                .withMapEdit(ModeEndTeleportSupport.editor(ports::configuredEndPoint, point -> endPoint = point)).build();

        Fixture(ServerLevel level, String name, AreaData area) {
            super(level, name, area, TeamTestAddon.FFA);
        }

        @Override public String getGameType() { return TeamTestAddon.FFA; }
        @Override public ModeRoomHandle roomHandle() { return handle; }
        @Override public ModeForceEndHandler forceEndHandler() { return ports; }
        @Override public void syncToClient() {}
        @Override public void startGame() {}
        @Override public void victory() {}
        @Override public boolean victoryGoal() { return false; }
        @Override public void resetGame() {}

        private final class Ports implements ModeRoomSummaryPort, ModeRoomLifecyclePort, ModeForceEndHandler {
            @Override public String gameType() { return getGameType(); }
            @Override public String mapName() { return getMapName(); }
            @Override public RoomId roomId() { return RoomId.of(gameType(), mapName()); }
            @Override public String modeDisplayNameKey() { return "mode.team_fixture.ffa"; }
            @Override public String lifecycleStateKey() { return "WAITING"; }
            @Override public boolean isJoinable() { return true; }
            @Override public boolean isRunning() { return false; }
            @Override public int playerCount() { return getMapTeams().getJoinedUUID().size(); }
            @Override public int maxPlayers() { return 8; }
            @Override public int remainingTimeTicks() { return 0; }
            @Override public List<RoomSummaryMetric> metrics() { return List.of(); }
            @Override public AreaData mapArea() { return getMapArea(); }
            @Override public String dimensionId() { return getServerLevel().dimension().location().toString(); }
            @Override public boolean supportsConfiguredEndPoint() { return true; }
            @Override public Optional<SpawnPointData> configuredEndPoint() { return Optional.ofNullable(endPoint); }
            @Override public JoinRoomResult join(ServerPlayer player, JoinRoomRequest request) {
                return joinUnteamed(player) ? JoinRoomResult.success(roomId(), "OK")
                        : JoinRoomResult.failure(roomId(), "REFUSED", "");
            }
            @Override public LeaveRoomResult leave(ServerPlayer player) {
                Fixture.this.leave(player);
                return LeaveRoomResult.success(roomId(), "OK");
            }
            @Override public void syncToClient() {}
            @Override public ModeForceEndHandler forceEndHandler() { return this; }
            @Override public ModeOperationResult<Void> stop(ForceEndContext context) { return ModeOperationResult.success(null); }
            @Override public ModeOperationResult<Void> cleanup(ForceEndContext context) { return ModeOperationResult.success(null); }
        }
    }

    @GameTest(template = "empty", batch = "team_fixture")
    public static void unteamedAdmissionAndIndividualScoring(GameTestHelper helper) throws Exception {
        var area = new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8));
        var core = FPSMCore.getInstance();
        core.registerGameType(TeamTestAddon.FFA, Fixture::new);
        var map = new Fixture(helper.getLevel(), "ffa-" + UUID.randomUUID(), area);
        core.registerMap(map.getGameType(), map);
        var players = List.of(MapDeletionGameTests.player(helper), MapDeletionGameTests.player(helper));
        var scores = new FreeForAll();
        var teams = map.getMapTeams();
        var before = teams.createdScoreboardTeamNames();
        try {
            for (var player : players) {
                MapDeletionGameTests.online(player, true);
                helper.assertTrue(map.joinUnteamed(player) && scores.join(player.getUUID())
                        && map.hasRegisteredMember(player) && ServerRoomViews.current(player) != null, "FFA admission");
                helper.assertTrue(core.getMapByPlayer(player.getUUID()).orElseThrow() == map
                                && core.registeredRoomOf(player).orElseThrow().map() == map
                                && FpsMatchGatewayProvider.gateway().findParticipantRoom(player).orElseThrow()
                                    == map.roomHandle().summaryPort(), "registered FFA participant lookup");
            }
            UUID a = players.get(0).getUUID(), b = players.get(1).getUUID();
            var states = PlayerStateRuleService.get(helper.getLevel().getServer());
            states.setPlayer(map, players.get(0), PlayerStateRules.inherit().lockFood(8));
            helper.assertTrue(states.effective(players.get(0)).orElseThrow().food() == 8
                    && states.effective(players.get(1)).orElseThrow().food() == 20,
                    "FFA state overrides do not require a team");
            states.clearPlayer(map, players.get(0));
            helper.assertTrue(teams.getTeams().isEmpty() && teams.getJoinedUUID().equals(List.of(a, b))
                    && before.equals(teams.createdScoreboardTeamNames()), "No per-player scoreboard teams");
            helper.assertTrue(scores.recordKill(a, b) && scores.recordKill(b, a) && scores.winner().isEmpty(),
                    "Tied individual scores");
            helper.assertTrue(scores.recordKill(b, a) && scores.scores().equals(Map.of(a, 1, b, 2))
                    && scores.winner().orElseThrow().equals(b), "Individual victory");
        } finally {
            for (var player : players) {
                if (map.hasRegisteredMember(player)) map.leave(player);
                scores.leave(player.getUUID());
                MapDeletionGameTests.online(player, false);
            }
            core.unregisterMap(map);
            teams.retireCreatedScoreboardTeams();
        }
        helper.assertTrue(teams.getJoinedPlayersWithSpec().isEmpty() && scores.playerCount() == 0
                && players.stream().allMatch(p -> ServerRoomViews.current(p) == null), "FFA departure");
        helper.succeed();
    }
}
