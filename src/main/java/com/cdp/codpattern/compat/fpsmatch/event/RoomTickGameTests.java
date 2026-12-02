package com.cdp.codpattern.compat.fpsmatch.event;

import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.app.match.model.ModeRoomTickContext;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.result.ModeOperationResult;
import com.cdp.codpattern.app.match.port.ModeRoomTickPort;
import com.cdp.codpattern.app.match.port.ModeRuntimeStatePort;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndContext;
import com.cdp.codpattern.app.match.runtime.termination.ModeForceEndHandler;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class RoomTickGameTests {
    private RoomTickGameTests() { }

    @GameTest(template = "empty", batch = "room_termination", timeoutTicks = 100)
    public static void failedRulesAndCleanupDoNotStarveOtherRooms(GameTestHelper helper) {
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(FPSMCore.initialized(), "waiting for room registry"))
                .thenExecute(() -> compareRooms(helper))
                .thenSucceed();
    }

    private static void compareRooms(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var service = RoomTerminationService.get(server);
        var otherDimension = server.getLevel(Level.NETHER);
        helper.assertTrue(otherDimension != null, "fixture requires the Nether");
        var viewer = MapDeletionGameTests.player(helper);
        var failing = new TestRoom(helper.getLevel(), true, true, null);
        var healthy = new TestRoom(otherDimension, true, false, viewer);
        var legacy = new TestRoom(helper.getLevel(), false, false, null);
        List<BaseMap> maps = List.of(failing, healthy, legacy);
        var core = FPSMCore.getInstance();
        try {
            maps.forEach(map -> core.registerMap(map.getGameType(), map));
            UUID failingId = service.begin(failing.roomId(), List.of(), null);
            UUID healthyId = service.begin(healthy.roomId(), List.of(), null);
            long syncTick = (server.overworld().getGameTime() / 10 + 1) * 10;
            maps.forEach(BaseMap::mapTick);
            ModeRoomTickEventHandler.tickRooms(server, syncTick, maps, List.of(viewer));

            helper.assertTrue(service.blocked(failing.roomId()) && service.hasLease(failing.roomId()),
                    "the failed room must remain blocked while its cleanup is pending");
            helper.assertTrue(service.status(failing.roomId()).generation().equals(failingId)
                            && service.status(failing.roomId()).failures().containsKey("cleanup"),
                    "failure belongs to the original generation and records pending cleanup");
            helper.assertTrue(failing.portTicks == 1 && failing.cleanupCalls == 1,
                    "the failed room attempted rules and cleanup once");
            helper.assertTrue(healthy.portTicks == 1 && healthy.order.equals(List.of("sync")) && healthy.snapshots == 1
                            && !service.tickFaulted(healthy.roomId()),
                    "the other room advanced once, retained map sync and published its scheduled viewer snapshot");
            helper.assertTrue(healthy.context.level() == otherDimension && healthy.context.gameTime() == syncTick
                            && healthy.context.generation().orElseThrow().equals(healthyId),
                    "the port sees its real dimension, the shared clock and its protected generation");
            helper.assertTrue(legacy.order.equals(List.of("victoryGoal", "victory", "tick", "sync"))
                            && legacy.portTicks == 0 && service.existingGeneration(legacy.roomId()).isEmpty(),
                    "an idle legacy map retains callback order without creating a recovery record");

            maps.forEach(BaseMap::mapTick);
            ModeRoomTickEventHandler.tickRooms(server, syncTick + 1, maps, List.of(viewer));
            helper.assertTrue(failing.portTicks == 1 && healthy.portTicks == 2 && healthy.snapshots == 1,
                    "pending cleanup skips gameplay, and viewer sync keeps its ten-tick cadence");
            service.forceEnd(server.createCommandSourceStack(), failing.roomId(), failingId);
            helper.assertTrue(!service.blocked(failing.roomId()) && failing.cleanupCalls == 2 && failing.portTicks == 1,
                    "retry completes cleanup without advancing the failed room");
            UUID next = service.begin(failing.roomId(), List.of(), null);
            failing.failRules = false;
            ModeRoomTickEventHandler.tickRooms(server, syncTick + 2, maps, List.of(viewer));
            helper.assertTrue(!next.equals(failingId) && failing.portTicks == 2
                            && failing.context.generation().orElseThrow().equals(next),
                    "the next generation resumes its own gameplay driver");
        } finally {
            service.finishNormally(failing);
            service.finishNormally(healthy);
            maps.forEach(core::unregisterMap);
        }
    }

    private static final class TestRoom extends CodTdmMap implements ModeRoomTickPort, ModeRuntimeStatePort {
        final boolean usePort;
        boolean failRules;
        final ServerPlayer viewer;
        final List<String> order = new ArrayList<>();
        ModeRoomTickContext context;
        int portTicks;
        int snapshots;
        int cleanupCalls;

        TestRoom(ServerLevel level, boolean usePort, boolean failRules, ServerPlayer viewer) {
            super(level, "tick-" + UUID.randomUUID(), new AreaData(BlockPos.ZERO, new BlockPos(5, 5, 5)));
            this.usePort = usePort;
            this.failRules = failRules;
            this.viewer = viewer;
        }

        @Override public RoomId roomId() { return RoomTerminationService.id(this); }
        @Override public String gameType() { return getGameType(); }
        @Override public String mapName() { return getMapName(); }
        @Override public String modeDisplayNameKey() { return "test"; }

        @Override public ModeRoomHandle roomHandle() {
            var builtIn = super.roomHandle();
            var builder = ModeRoomHandle.builder(roomId(), builtIn.summaryPort(), builtIn.lifecyclePort())
                    .withMapEdit(builtIn.mapEditPort().orElseThrow()).withRuntimeState(this);
            if (usePort) builder.withTick(this);
            return builder.build();
        }

        @Override public void tick(ModeRoomTickContext current) {
            portTicks++;
            context = current;
            if (failRules) throw new IllegalStateException("fixture rule failure");
        }
        @Override public boolean victoryGoal() { order.add("victoryGoal"); return true; }
        @Override public void victory() { order.add("victory"); }
        @Override public void tick() { order.add("tick"); }
        @Override public void syncToClient() { order.add("sync"); }
        @Override public boolean checkGameHasPlayer(Player player) { return player == viewer; }
        @Override public ModeRuntimeStateSnapshot runtimeStateSnapshot(ServerPlayer player) {
            snapshots++;
            return ModeRuntimeStateSnapshot.empty(roomId());
        }
        @Override public ModeForceEndHandler forceEndHandler() {
            return new ModeForceEndHandler() {
                public ModeOperationResult<Void> stop(ForceEndContext context) { return ModeOperationResult.success(null); }
                public ModeOperationResult<Void> cleanup(ForceEndContext context) {
                    cleanupCalls++;
                    if (failRules && cleanupCalls == 1) throw new IllegalStateException("fixture cleanup failure");
                    return ModeOperationResult.success(null);
                }
            };
        }
    }
}
