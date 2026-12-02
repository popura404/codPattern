package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.model.ModePlayerValue;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.network.match.ModeRuntimeStatePacket;
import com.cdp.codpattern.network.match.TeamPlayerListPacket;
import com.cdp.codpattern.network.match.VoteDialogPacket;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.event.TickEvent;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder("codpattern_room_views")
@PrefixGameTestTemplate(false)
public final class RoomViewGameTests {
    private RoomViewGameTests() { }

    @GameTest(template = "empty", batch = "room_views", timeoutTicks = 100)
    public static void restoredMemberGetsOnlyFreshRosterFrames(GameTestHelper helper) throws Exception {
        var player = MapDeletionGameTests.player(helper);
        var registry = FPSMCore.getInstance();
        var map = new CodTdmMap(helper.getLevel(), "restored-view-" + UUID.randomUUID(),
                new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8)));
        registry.registerMap(map.getGameType(), map);
        MapDeletionGameTests.online(player, true);
        var room = RoomTerminationService.id(map);
        try {
            var oldPacket = new TeamPlayerListPacket(room.encode(), 1, Map.of());
            helper.assertTrue(!ServerRoomViews.prepareRosterPublication(player, room.encode()),
                    "an online nonmember cannot obtain a room view");
            map.getMapTeams().getSpectatorTeam().join(player);
            helper.assertTrue(!ServerRoomViews.prepareRosterPublication(player, room.encode() + "-other")
                            && ServerRoomViews.current(player) == null,
                    "an unrelated room cannot establish a membership");
            var oldConnection = new net.minecraft.server.level.ServerPlayer(player.server, helper.getLevel(), player.getGameProfile());
            helper.assertTrue(!ServerRoomViews.prepareRosterPublication(oldConnection, room.encode()),
                    "another connection for the same UUID cannot receive the new membership");
            helper.assertTrue(ServerRoomViews.prepareRosterPublication(player, room.encode())
                            && ServerRoomViews.current(player).room().equals(room),
                    "directly restored roster member is admitted before construction of its first full roster");
            helper.assertTrue(oldPacket.forViewer(player) == null
                            && new TeamPlayerListPacket(room.encode(), 2, Map.of()).forViewer(player) != null,
                    "a fresh resync does not authorize a packet created before admission");
            helper.succeed();
        } finally {
            map.leave(player);
            registry.unregisterMap(map);
            MapDeletionGameTests.online(player, false);
        }
    }

    @GameTest(template = "empty", batch = "room_views", timeoutTicks = 100)
    public static void brokenHandleCannotInterruptMemberRefresh(GameTestHelper helper) throws Exception {
        var viewer = MapDeletionGameTests.player(helper);
        var registry = FPSMCore.getInstance();
        var recovery = RoomTerminationService.get(viewer.server);
        boolean[] broken = { false };
        int[] attempts = { 0 };
        var room = new CodTdmMap(helper.getLevel(), "broken-view-" + UUID.randomUUID(),
                new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8))) {
            @Override public ModeRoomHandle roomHandle() {
                if (broken[0]) {
                    attempts[0]++;
                    throw new IllegalStateException("fixture handle failure");
                }
                return super.roomHandle();
            }
        };
        registry.registerMap(room.getGameType(), room);
        MapDeletionGameTests.online(viewer, true);
        try {
            room.joinSpec(viewer);
            var entry = ServerRoomViews.refresh(viewer);
            broken[0] = true;
            helper.assertTrue(entry != null && entry.equals(ServerRoomViews.refresh(viewer)) && attempts[0] == 0,
                    "the real spectator roster can confirm membership without invoking a broken handle");
            ServerRoomViews.tick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, viewer));
            helper.assertTrue(attempts[0] > 0 && recovery.tickFaulted(entry.room()),
                    "the initial publication is isolated to the faulty room and returns to the player tick");
            broken[0] = false;
            recovery.forceEnd(viewer.server.createCommandSourceStack(), entry.room(), entry.generation());
            room.leave(viewer);
            helper.assertTrue(ServerRoomViews.refresh(viewer) == null, "absent roster returns empty");
            helper.succeed();
        } finally {
            broken[0] = false;
            recovery.finishNormally(room);
            MapDeletionGameTests.online(viewer, false);
            registry.unregisterMap(room);
        }
    }

    @GameTest(template = "empty", batch = "room_views", timeoutTicks = 100)
    public static void oldActionsAndFramesCannotFollowThePlayer(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var core = FPSMCore.getInstance();
        var area = new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8));
        var first = new CodTdmMap(helper.getLevel(), "view-a-" + UUID.randomUUID(), area);
        var second = new CodTdmMap(helper.getLevel(), "view-b-" + UUID.randomUUID(), area);
        var player = MapDeletionGameTests.player(helper);
        var recovery = RoomTerminationService.get(server);
        var room = RoomTerminationService.id(first);
        core.registerMap(first.getGameType(), first);
        core.registerMap(second.getGameType(), second);
        MapDeletionGameTests.online(player, true);
        try {
            first.joinSpec(player);
            var old = ServerRoomViews.refresh(player);
            helper.assertTrue(old != null && ServerRoomViews.accepts(player, old), "first entry is actionable");
            var replacement = new net.minecraft.server.level.ServerPlayer(server, helper.getLevel(), player.getGameProfile());
            ServerRoomViews.cloned(new net.minecraftforge.event.entity.player.PlayerEvent.Clone(replacement, player, true));
            helper.assertTrue(ServerRoomViews.current(player) == null && old.equals(ServerRoomViews.refresh(replacement)),
                    "a respawn transfers the confirmed membership and retires the previous player entity");
            ServerRoomViews.cloned(new net.minecraftforge.event.entity.player.PlayerEvent.Clone(player, replacement, false));
            var delayed = new ModeRuntimeStatePacket(ModeRuntimeStateSnapshot.empty(room));
            first.leave(player);
            first.joinSpec(player);
            var rejoined = ServerRoomViews.refresh(player);
            helper.assertTrue(rejoined.generation().equals(old.generation()) && !rejoined.membership().equals(old.membership()),
                    "same-generation re-entry grants a fresh membership");
            helper.assertTrue(!ServerRoomViews.accepts(player, old) && delayed.forViewer(player) == null,
                    "previous entry's ready/vote/leave authority and delayed frame expire together");
            // Old addons create the dialog first but actually send it after the matching START_VOTE snapshot.
            var vote = new VoteDialogPacket(first.getMapName(), 7, "START", "fixture", 1, 1);
            var initial = new ModeRuntimeStatePacket(voteSnapshot(room, 7)).forViewer(player);
            var popup = vote.forViewer(player);
            helper.assertTrue(popup != null && popup.frame().sequence() > initial.frame().sequence(), "matching legacy dialog follows its state");
            new ModeRuntimeStatePacket(voteSnapshot(room, 8)).forViewer(player);
            helper.assertTrue(vote.forViewer(player) == null, "a superseded vote cannot reopen its dialog");
            var oldGeneration = new ModeRuntimeStatePacket(ModeRuntimeStateSnapshot.empty(room));
            var delayedSnapshot = ModeRuntimeStateSnapshot.empty(room);
            recovery.finishNormally(first);
            first.joinSpec(player);
            var next = ServerRoomViews.refresh(player);
            helper.assertTrue(!rejoined.generation().equals(next.generation()) && !ServerRoomViews.accepts(player, rejoined)
                    && oldGeneration.forViewer(player) == null
                    && new ModeRuntimeStatePacket(delayedSnapshot.withActionAvailability(Map.of())).forViewer(player) == null,
                    "a previous generation cannot act or publish, including snapshots wrapped after rematch");
            first.leave(player);
            second.joinSpec(player);
            var other = ServerRoomViews.refresh(player);
            helper.assertTrue(other.room().equals(RoomTerminationService.id(second)) && ServerRoomViews.accepts(player, other)
                    && !ServerRoomViews.accepts(player, next) && delayed.forViewer(player) == null, "only B can act and publish after transfer");
            helper.succeed();
        } finally {
            recovery.finishNormally(first);
            recovery.finishNormally(second);
            if (ServerRoomViews.current(player) != null) ServerRoomViews.departed(player, ServerRoomViews.current(player).room());
            MapDeletionGameTests.online(player, false);
            core.unregisterMap(first);
            core.unregisterMap(second);
        }
    }

    private static ModeRuntimeStateSnapshot voteSnapshot(RoomId room, long id) {
        return new ModeRuntimeStateSnapshot(room.encode(), "START_VOTE", 300, List.of(),
                Map.of("startVoteId", ModePlayerValue.ofLong(id)), List.of(), 19);
    }
}
