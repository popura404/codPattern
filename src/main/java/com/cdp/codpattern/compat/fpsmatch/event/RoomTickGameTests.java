package com.cdp.codpattern.compat.fpsmatch.event;

import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.app.match.model.ModeObjectInteractionContext;
import com.cdp.codpattern.app.match.model.ModeObjectState;
import com.cdp.codpattern.app.match.model.ModeRoomTickContext;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.result.ModeOperationResult;
import com.cdp.codpattern.app.match.port.ModeInteractableObjectPort;
import com.cdp.codpattern.app.match.port.ModeRoomTickPort;
import com.cdp.codpattern.app.match.port.ModeRuntimeStatePort;
import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndContext;
import com.cdp.codpattern.app.match.runtime.termination.ModeForceEndHandler;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.tdm.service.TdmSettlementTiming;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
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

    @GameTest(template = "empty", batch = "room_dispatch")
    public static void skipUnavailableViewersAndRetiredTicks(GameTestHelper helper) {
        var core = FPSMCore.getInstance();
        var server = helper.getLevel().getServer();
        var service = RoomTerminationService.get(server);
        var viewer = MapDeletionGameTests.player(helper);
        var noView = new TestRoom(helper.getLevel(), true, false, viewer);
        noView.viewerPort = false;
        var removed = new TestRoom(helper.getLevel(), true, false, viewer);
        var restarted = new TestRoom(helper.getLevel(), true, false, viewer);
        var legacy = new TestRoom(helper.getLevel(), false, false, viewer);
        List<BaseMap> maps = List.of(noView, removed, restarted, legacy);
        try {
            maps.forEach(map -> core.registerMap(map.getGameType(), map));
            var generation = service.begin(restarted.roomId(), List.of(), null);
            removed.afterTick = () -> core.unregisterMap(removed);
            legacy.afterTick = () -> core.unregisterMap(legacy);
            restarted.afterTick = () -> {
                service.finishNormally(restarted);
                service.begin(restarted.roomId(), List.of(), null);
            };
            maps.forEach(BaseMap::mapTick);
            helper.assertTrue(legacy.order.equals(List.of("victoryGoal", "victory", "tick")),
                    "legacy rules that remove their own room must not publish a later sync");
            ModeRoomTickEventHandler.tickRooms(server, 10, maps, List.of(viewer));
            helper.assertTrue(noView.portTicks == 1 && noView.viewerChecks == 0 && noView.snapshots == 0,
                    "a room without either viewer port still advances but never queries viewers");
            helper.assertTrue(removed.portTicks == 1 && removed.snapshots == 0 && legacy.snapshots == 0,
                    "a stale registration cannot publish");
            helper.assertTrue(restarted.portTicks == 1 && !generation.equals(service.generation(restarted.roomId()))
                    && restarted.snapshots == 0, "a retiring tick must not publish for its successor");
            helper.succeed();
        } finally {
            service.finishNormally(restarted);
            maps.forEach(core::unregisterMap);
        }
    }

    @GameTest(template = "empty", batch = "room_dispatch")
    public static void idleRoomStillStartsAndFinishesOnTime(GameTestHelper helper) throws Exception {
        var core = FPSMCore.getInstance();
        var service = RoomTerminationService.get(helper.getLevel().getServer());
        var map = new CodTdmMap(helper.getLevel(), "empty-" + UUID.randomUUID(),
                new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8)));
        var room = RoomTerminationService.id(map);
        var member = MapDeletionGameTests.player(helper);
        core.registerMap(map.getGameType(), map);
        try {
            map.mapTick();
            helper.assertTrue(map.readPort().isWaitingPhase() && !map.getMapTeams().hasMembers(), "initial empty room");
            map.startGame();
            int[] cleanup = {0};
            service.registerTask(room, service.generation(room), UUID.randomUUID(), () -> ++cleanup[0]);
            for (int i = 1; i < MatchOpeningTiming.beforeTeleportTicks(); i++) map.mapTick();
            helper.assertTrue("COUNTDOWN".equals(map.readPort().phaseName()), "countdown lasts its full duration");
            map.mapTick();
            for (int i = 1; i < MatchOpeningTiming.afterTeleportTicks(); i++) map.mapTick();
            helper.assertTrue("WARMUP".equals(map.readPort().phaseName()), "warmup lasts its full duration");
            map.mapTick();
            helper.assertTrue(map.readPort().isPlayingPhase(), "empty room can advance to play");
            map.victory();
            for (int i = 1; i < TdmSettlementTiming.TOTAL_TICKS; i++) map.mapTick();
            helper.assertTrue("ENDED".equals(map.readPort().phaseName()) && cleanup[0] == 0, "settlement retained");
            map.mapTick();
            helper.assertTrue(map.readPort().isWaitingPhase() && cleanup[0] == 1, "cleanup happens at the original deadline");
            MapDeletionGameTests.online(member, true);
            map.join(member);
            helper.assertTrue(core.getMapByPlayer(member).orElseThrow() == map, "first member after idle reset");
            helper.succeed();
        } finally {
            if (map.hasRegisteredMember(member)) map.leave(member);
            map.resetGame();
            core.unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
            MapDeletionGameTests.online(member, false);
        }
    }

    @GameTest(template = "empty", batch = "room_dispatch")
    public static void objectOnlyPortReceivesOnlineSpectatorsAndParticipants(GameTestHelper helper) throws Exception {
        var core = FPSMCore.getInstance();
        var server = helper.getLevel().getServer();
        var room = new ObjectRoom(helper.getLevel());
        var member = MapDeletionGameTests.player(helper);
        var viewer = MapDeletionGameTests.player(helper);
        var offline = MapDeletionGameTests.player(helper);
        var outsider = MapDeletionGameTests.player(helper);
        var online = List.of(outsider, viewer, member);
        core.registerMap(room.getGameType(), room);
        try {
            for (var player : online) MapDeletionGameTests.online(player, true);
            var team = room.getMapTeams().getTeams().get(0);
            team.join(member);
            team.join(offline);
            room.getSpectatorTeam().join(viewer);
            ModeRoomTickEventHandler.tickRooms(server, 9, List.of(room), online);
            helper.assertTrue(room.recipients.isEmpty(), "no periodic publication before tick ten");
            ModeRoomTickEventHandler.tickRooms(server, 10, List.of(room), online);
            helper.assertTrue(room.recipients.size() == 2 && room.recipients.containsAll(List.of(viewer, member)),
                    "object-only port receives both online roles once, excluding nonmembers and offline seats");
            room.recipients.clear();
            room.getMapTeams().leaveTeam(member);
            ModeRoomTickEventHandler.tickRooms(server, 20, List.of(room), online);
            helper.assertTrue(room.recipients.equals(List.of(viewer)), "a departed member no longer receives state");
            helper.succeed();
        } finally {
            for (var player : List.of(member, viewer, offline, outsider)) {
                room.getMapTeams().leaveTeam(player);
                MapDeletionGameTests.online(player, false);
            }
            core.unregisterMap(room);
            room.getMapTeams().retireCreatedScoreboardTeams();
        }
    }

    private static final class ObjectRoom extends CodTdmMap implements ModeInteractableObjectPort {
        final List<ServerPlayer> recipients = new ArrayList<>();
        ObjectRoom(ServerLevel level) {
            super(level, "objects-" + UUID.randomUUID(), new AreaData(BlockPos.ZERO, new BlockPos(5, 5, 5)));
        }
        @Override public RoomId roomId() { return RoomTerminationService.id(this); }
        @Override public String gameType() { return getGameType(); }
        @Override public String mapName() { return getMapName(); }
        @Override public String modeDisplayNameKey() { return "test"; }
        @Override public ModeRoomHandle roomHandle() {
            var base = super.roomHandle();
            return ModeRoomHandle.builder(roomId(), base.summaryPort(), base.lifecyclePort())
                    .withMapEdit(base.mapEditPort().orElseThrow()).withInteractableObjects(this).build();
        }
        @Override public InteractionResult interact(ServerPlayer player, ModeObjectInteractionContext context) {
            return InteractionResult.PASS;
        }
        @Override public List<ModeObjectState> objectStatesForClient(ServerPlayer player) {
            recipients.add(player);
            return List.of();
        }
    }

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
        int viewerChecks;
        boolean viewerPort = true;
        Runnable afterTick = () -> {};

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
                    .withMapEdit(builtIn.mapEditPort().orElseThrow());
            if (viewerPort) builder.withRuntimeState(this);
            if (usePort) builder.withTick(this);
            return builder.build();
        }

        @Override public void tick(ModeRoomTickContext current) {
            portTicks++;
            context = current;
            if (failRules) throw new IllegalStateException("fixture rule failure");
            afterTick.run();
        }
        @Override public boolean victoryGoal() { order.add("victoryGoal"); return true; }
        @Override public void victory() { order.add("victory"); }
        @Override public void tick() { order.add("tick"); afterTick.run(); }
        @Override public void syncToClient() { order.add("sync"); }
        @Override public boolean checkGameHasPlayer(Player player) { viewerChecks++; return player == viewer; }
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
