package com.cdp.codpattern.client;

import com.cdp.codpattern.app.match.model.MinimapArea;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.model.RoomViewFrame;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.tdm.model.TdmScoreGoal;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomStateEvaluator;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomUiState;
import com.cdp.codpattern.network.match.DeathCamPacket;
import com.cdp.codpattern.network.match.GamePhasePacket;
import com.cdp.codpattern.network.match.ScoreUpdatePacket;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.Map;
import java.util.List;

public final class ClientRoomViewsCompatTest {
    public static void main(String[] args) {
        ClientRosterCompatTest.main(args);
        checkRoomTransfers();
        checkNativeRefitPhases();
        UUID viewer = UUID.randomUUID();
        var a = new RoomViewContext(viewer, RoomId.of("frontline", "a"), UUID.randomUUID(), UUID.randomUUID());
        var b = new RoomViewContext(viewer, RoomId.of("snd", "b"), UUID.randomUUID(), UUID.randomUUID());
        var rejoin = new RoomViewContext(viewer, b.room(), b.generation(), UUID.randomUUID());
        var rematch = new RoomViewContext(viewer, b.room(), UUID.randomUUID(), rejoin.membership());
        String first = a.room().encode(), second = b.room().encode();
        checkDefaultControls(a.room());
        ClientRoomViews.bindViewer(viewer);
        try {
            UUID oldJoin = ClientRoomViews.beginJoin(first);
            UUID newJoin = ClientRoomViews.beginJoin(second);
            require(!ClientRoomViews.joinResult(oldJoin, first, true, a), "superseded join cannot reopen room A");
            require(!ClientRoomViews.accept(new RoomViewFrame(b, 1), "roster"), "unconfirmed room cannot publish its first roster");
            require(ClientRoomViews.joinResult(newJoin, second, true, b), "current join acknowledged");
            require(ClientRoomViews.forRoom(first) == null && b.equals(ClientRoomViews.forRoom(second)), "room controls bind only to their view");

            require(ClientRoomViews.accept(new RoomViewFrame(b, 10), "presentation"), "new vote dialog");
            require(!ClientRoomViews.accept(new RoomViewFrame(a, 20), "presentation"), "A's waiting snapshot cannot close B's dialog");
            require(!ClientRoomViews.accept(new RoomViewFrame(b, 9), "presentation"), "older waiting snapshot cannot close the dialog");
            require(ClientRoomViews.accept(new RoomViewFrame(b, 12), "presentation"), "new spectator target snapshot");
            require(!ClientRoomViews.accept(new RoomViewFrame(b, 11), "presentation"), "late old-target snapshot from the same tick");
            require(ClientRoomViews.accept(new RoomViewFrame(b, 13), "presentation"), "distinct same-tick snapshot for current target");
            require(ClientRoomViews.accept(new RoomViewFrame(b, 2), "roster"), "first roster is independent of presentation messages");

            require(!ClientRoomViews.leaveResult(a, true), "old leave cannot clear current view");
            require(ClientRoomViews.leaveResult(b, true), "current leave acknowledged");
            require(!ClientRoomViews.joinResult(newJoin, second, true, b), "consumed join cannot resurrect departed membership");
            require(!ClientRoomViews.change(null, b, 15), "delayed authoritative join cannot revive departed membership");
            UUID again = ClientRoomViews.beginJoin(second);
            require(ClientRoomViews.joinResult(again, second, true, rejoin), "same-generation re-entry");
            require(!ClientRoomViews.leaveResult(b, true) && !ClientRoomViews.accept(new RoomViewFrame(b, 18), "roster"),
                    "old leave and roster cannot affect same-generation re-entry");
            require(ClientRoomViews.change(rejoin, rematch, 21), "retained lobby moves to a new generation");
            require(!ClientRoomViews.accept(new RoomViewFrame(rejoin, 22), "presentation"), "old generation cannot change rematch");
            require(ClientRoomViews.accept(new RoomViewFrame(rematch, 23), "presentation"), "rematch view is active");
            checkOptionalWireTails(new RoomViewFrame(rematch, 24));
            checkPhaseActionsWire(new RoomViewFrame(rematch, 25));
            checkMinimapWire(new RoomViewFrame(a, 26));

            var foreign = new RoomViewContext(UUID.randomUUID(), a.room(), a.generation(), a.membership());
            require(!ClientRoomViews.change(rematch, foreign, 24), "server message for a different viewer");
            ClientRoomViews.clear();
            require(!ClientRoomViews.change(null, rematch, 25), "disconnected client rejects previous connection");
        } finally {
            ClientRoomViews.clear();
        }
        System.out.println("PASS room view membership, acknowledgements and per-viewer ordering");
    }

    private static void checkNativeRefitPhases() {
        UUID viewer = UUID.randomUUID();
        var current = new RoomViewContext(viewer, RoomId.of("frontline", "a"), UUID.randomUUID(), UUID.randomUUID());
        String room = current.room().encode();
        ClientRoomViews.bindViewer(viewer);
        try {
            var fight = new ModeRuntimeStateSnapshot("zombies|preview", "WAVE_ACTIVE", 0, List.of(), Map.of(), List.of(), 20);
            ClientModeRuntimeState.update(fight);
            require(!ClientModeRuntimeState.restrictsNativeRefit(), "a room preview cannot restrict the native screen outside a match");
            require(ClientRoomViews.change(null, current, 1), "entered the current room");
            require(!ClientModeRuntimeState.restrictsNativeRefit(), "only the current room can restrict the native screen");
            for (String phase : List.of("WAITING", "START_VOTE", "", "CUSTOM_LOBBY")) {
                ClientModeRuntimeState.applyPhaseActions(new ModeRuntimeStateSnapshot(room, phase, 0, List.of(), Map.of(), List.of(), 1));
                require(!ClientModeRuntimeState.restrictsNativeRefit(), "native refit available in " + phase);
            }
            for (String phase : List.of("COUNTDOWN", "WARMUP", "PLAYING", "ENDED", "ROUND_RESOLVED", "ROUND_END",
                    "OPENING_COUNTDOWN", "INTERMISSION", "WAVE_ACTIVE", "VICTORY", "FAILED", "ENDING")) {
                ClientModeRuntimeState.applyPhaseActions(new ModeRuntimeStateSnapshot(room, phase, 0, List.of(), Map.of(), List.of(), 2));
                require(ClientModeRuntimeState.restrictsNativeRefit(), "active phase restricts native refit: " + phase);
            }
            require(!ClientModeRuntimeState.updateIfFresh(ModeRuntimeStateSnapshot.empty(current.room()))
                    && ClientModeRuntimeState.restrictsNativeRefit(), "an obsolete snapshot cannot unlock native refit");
            ClientRoomViews.beginJoin(fight.roomKey());
            require(ClientModeRuntimeState.restrictsNativeRefit(), "pending switch still uses the source room phase");
            require(ClientRoomViews.leaveResult(current, true) && !ClientModeRuntimeState.restrictsNativeRefit(),
                    "leaving releases the screen even while a phase snapshot is cached");
        } finally {
            ClientModeRuntimeState.clearAll();
            ClientRoomViews.clear();
        }
    }

    private static void checkRoomTransfers() {
        UUID viewer = UUID.randomUUID();
        var a = new RoomViewContext(viewer, RoomId.of("frontline", "a"), UUID.randomUUID(), UUID.randomUUID());
        var b = new RoomViewContext(viewer, RoomId.of("frontline", "b"), UUID.randomUUID(), UUID.randomUUID());
        var c = new RoomViewContext(viewer, RoomId.of("snd", "c"), UUID.randomUUID(), UUID.randomUUID());
        String first = a.room().encode(), sameMode = b.room().encode(), otherMode = c.room().encode();
        ClientRoomViews.bindViewer(viewer);
        try {
            require(ClientRoomViews.joinResult(ClientRoomViews.beginJoin(first), first, true, a), "first join is immediate");
            UUID dropped = ClientRoomViews.beginJoin(sameMode);
            require(ClientRoomViews.cancelJoin(dropped), "closing before READY cancels");
            require(!ClientRoomViews.acceptTransferReady(dropped, a, sameMode, false), "late READY cannot reopen closed screen");

            UUID id = ClientRoomViews.beginJoin(sameMode);
            require(!ClientRoomViews.submitTransfer(id, sameMode), "no commit before READY");
            require(!ClientRoomViews.acceptTransferReady(id, c, sameMode, false), "source view must still match");
            require(ClientRoomViews.acceptTransferReady(id, a, sameMode, false), "same-mode transfer starts");
            require(!ClientRoomViews.acceptTransferReady(id, a, sameMode, false), "duplicate READY cannot reset timer");
            var timer = new ModeRoomUiState();
            timer.startSwitchConfirm(sameMode, 1000, 3000);
            require(timer.confirmSecondsRemaining(1000) == 3 && timer.confirmSecondsRemaining(3999) == 1
                    && timer.consumeExpiredConfirm(3999) == ModeRoomUiState.ConfirmAction.NONE, "three cancellable seconds");
            timer.clearConfirm();
            require(ClientRoomViews.cancelJoin(id), "selecting another target cancels the countdown");
            require(timer.consumeExpiredConfirm(4000) == ModeRoomUiState.ConfirmAction.NONE
                    && !ClientRoomViews.submitTransfer(id, sameMode)
                    && !ClientRoomViews.joinResult(id, sameMode, true, b), "cancelled request cannot commit or change membership");

            UUID external = UUID.randomUUID();
            require(ClientRoomViews.acceptTransferReady(external, a, otherMode, true), "server-initiated cross-mode transfer");
            require(ClientRoomViews.cancelJoin(external)
                    && !ClientRoomViews.acceptTransferReady(external, a, otherMode, true), "cancelled server request cannot reopen");
            UUID fresh = ClientRoomViews.beginJoin(otherMode);
            require(!ClientRoomViews.acceptTransferReady(UUID.randomUUID(), a, sameMode, true), "another offer cannot replace local choice");
            require(ClientRoomViews.acceptTransferReady(fresh, a, otherMode, false), "cross-mode transfer starts");
            timer.startSwitchConfirm(otherMode, 5000, 3000);
            require(timer.consumeExpiredConfirm(8000) == ModeRoomUiState.ConfirmAction.SWITCH_ROOM
                    && timer.consumeExpiredConfirm(8001) == ModeRoomUiState.ConfirmAction.NONE, "one switch at the deadline");
            require(ClientRoomViews.submitTransfer(fresh, otherMode) && !ClientRoomViews.submitTransfer(fresh, otherMode),
                    "only one COMMIT");
            require(!ClientRoomViews.cancelJoin(fresh), "removing the screen after COMMIT cannot cancel");
            ClientRoomViews.beginJoin(sameMode);
            require(ClientRoomViews.transferSubmitted() && first.equals(ClientRoomViews.currentRoomKey()),
                    "source remains current while commit or respawn is outstanding");
            require(ClientRoomViews.change(a, null, 1) && ClientRoomViews.transferSubmitted(),
                    "an authoritative intermediate lobby view preserves the committed request");
            require(ClientRoomViews.joinResult(fresh, otherMode, true, c) && !ClientRoomViews.transferSubmitted()
                    && otherMode.equals(ClientRoomViews.currentRoomKey()), "only the confirmed destination replaces the source");

            UUID rejected = ClientRoomViews.beginJoin(sameMode);
            require(ClientRoomViews.joinResult(rejected, sameMode, false, null)
                    && otherMode.equals(ClientRoomViews.currentRoomKey()), "preflight rejection leaves membership intact");
            UUID interrupted = ClientRoomViews.beginJoin(first);
            require(ClientRoomViews.change(c, null, 2)
                    && !ClientRoomViews.acceptTransferReady(interrupted, c, first, false), "lost membership retires the request");
        } finally {
            ClientRoomViews.clear();
        }
    }

    private static void checkDefaultControls(RoomId room) {
        var legacy = ModeRuntimeStateSnapshot.empty(room);
        var player = legacy.withActionAvailability(Map.of(ModeCapability.READY_STATE, true, ModeCapability.START_VOTE, false));
        var spectator = legacy.withActionAvailability(Map.of(ModeCapability.READY_STATE, false));
        require(ModeRoomStateEvaluator.actionAllowed(ModeCapability.READY_STATE, "SUPPLY_BREAK", player),
                "mode can enable ready during its own phase");
        require(!ModeRoomStateEvaluator.actionAllowed(ModeCapability.READY_STATE, "SUPPLY_BREAK", spectator),
                "another viewer in the same phase can be denied");
        require(!ModeRoomStateEvaluator.actionAllowed(ModeCapability.START_VOTE, "WAITING", player),
                "a viewer hint can disable a normally available action");
        require(ModeRoomStateEvaluator.actionAllowed(ModeCapability.START_VOTE, "WAITING", legacy)
                        && !ModeRoomStateEvaluator.actionAllowed(ModeCapability.READY_STATE, "SUPPLY_BREAK", legacy),
                "omitting action hints preserves the old defaults");
    }

    private static void checkOptionalWireTails(RoomViewFrame frame) {
        var wire = new FriendlyByteBuf(Unpooled.buffer());
        try {
            UUID killer = UUID.randomUUID();
            wire.writeUUID(killer).writeUtf("spectator").writeInt(10);
            var legacyCamera = DeathCamPacket.decode(wire);
            require(legacyCamera.frame() == null && !wire.isReadable(), "legacy short death-camera payload");
            wire.clear();
            legacyCamera.encode(wire);
            require(killer.equals(wire.readUUID()) && "spectator".equals(wire.readUtf())
                            && wire.readInt() == 10 && wire.readInt() == 10 && !wire.isReadable(),
                    "legacy camera uses its duration as the respawn delay without locking rotation");
            wire.clear();
            wire.writeUUID(UUID.randomUUID()).writeUtf("spectator").writeInt(10).writeInt(12);
            wire.writeFloat(Float.NaN).writeFloat(Float.NaN);
            wire.writeNullable(frame, (buf, value) -> value.write(buf));
            var camera = DeathCamPacket.decode(wire);
            require(frame.equals(camera.frame()) && !wire.isReadable(), "camera with no rotation and a viewer frame");
            wire.clear();
            camera.encode(wire);
            require(frame.equals(DeathCamPacket.decode(wire).frame()) && !wire.isReadable(), "scoped camera round-trip");
            wire.clear();
            wire.writeInt(3).writeInt(4).writeInt(100);
            var legacyScore = ScoreUpdatePacket.decode(wire);
            require(legacyScore.frame() == null && !wire.isReadable(), "legacy short score payload");
            wire.clear();
            legacyScore.encode(wire);
            require(wire.readInt() == 3 && wire.readInt() == 4 && wire.readInt() == 100 && wire.readInt() == 2
                            && Map.of(wire.readUtf(), wire.readInt(), wire.readUtf(), wire.readInt())
                                    .equals(Map.of("kortac", 3, "specgru", 4)) && !wire.isReadable(),
                    "legacy scores populate both named teams");
            wire.clear();
            wire.writeInt(3).writeInt(4).writeInt(100).writeInt(1);
            wire.writeUtf("kortac").writeInt(3);
            wire.writeNullable(frame, (buf, value) -> value.write(buf));
            var score = ScoreUpdatePacket.decode(wire);
            require(frame.equals(score.frame()) && !wire.isReadable(), "score map with viewer frame");
            wire.clear();
            score.encode(wire);
            require(frame.equals(ScoreUpdatePacket.decode(wire).frame()) && !wire.isReadable(), "scoped score round-trip");
        } finally {
            wire.release();
        }
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }

    private static void checkMinimapWire(RoomViewFrame frame) {
        var wire = new FriendlyByteBuf(Unpooled.buffer());
        var area = MinimapArea.fromBlockBounds(ResourceLocation.fromNamespaceAndPath("fixture", "city"),
                new AABB(-22, 0, -10, 23, 72, 11));
        try {
            for (var actions : List.of(Map.of(ModeCapability.END_VOTE, true), Map.<ModeCapability, Boolean>of())) {
                wire.clear();
                wire.writeUtf("PLAYING").writeInt(41);
                wire.writeNullable(frame, (buf, value) -> value.write(buf));
                wire.writeMap(actions, FriendlyByteBuf::writeEnum, FriendlyByteBuf::writeBoolean);
                area.write(wire);
                var packet = GamePhasePacket.decode(wire);
                require(!wire.isReadable(), "phase did not consume minimap data");
                wire.clear();
                packet.encode(wire);
                require("PLAYING".equals(wire.readUtf()) && wire.readInt() == 41
                                && frame.equals(wire.readNullable(RoomViewFrame::read))
                                && actions.equals(wire.readMap(buf -> buf.readEnum(ModeCapability.class), FriendlyByteBuf::readBoolean)),
                        "minimap broke previous phase reader");
                require(area.equals(MinimapArea.read(wire)) && !wire.isReadable(), "phase lost minimap bounds");
                checkScoreAndMinimapWire(wire, frame, actions, area);
            }
        } finally {
            wire.release();
        }
    }

    private static void checkScoreAndMinimapWire(FriendlyByteBuf wire, RoomViewFrame frame,
                                                  Map<ModeCapability, Boolean> actions, MinimapArea area) {
        // Two empty winner strings and a one-byte dimension length can mimic a legacy map-only tail.
        int collision = area.dimension().toString().getBytes(StandardCharsets.UTF_8).length + 3;
        for (int limit : List.of(0, 120, 128, collision)) {
            wire.clear();
            wire.writeUtf("PLAYING").writeInt(41);
            wire.writeNullable(frame, (buf, value) -> value.write(buf));
            wire.writeMap(actions, FriendlyByteBuf::writeEnum, FriendlyByteBuf::writeBoolean);
            wire.writeVarInt(limit);
            wire.writeUtf("").writeUtf("");
            area.write(wire);
            var packet = GamePhasePacket.decode(wire);
            var view = packet.roomView();
            require(!wire.isReadable() && frame.equals(packet.frame()) && area.equals(packet.minimap())
                            && packet.forcedWinnerTeam().isEmpty() && view != null
                            && TdmScoreGoal.limit(view) == (limit == 0 ? TdmScoreGoal.DEFAULT_LIMIT : limit),
                    "combined phase lost its map or score target at limit " + limit);

            wire.clear();
            packet.encode(wire);
            require("PLAYING".equals(wire.readUtf()) && wire.readInt() == 41
                            && frame.equals(wire.readNullable(RoomViewFrame::read))
                            && actions.equals(wire.readMap(buf -> buf.readEnum(ModeCapability.class), FriendlyByteBuf::readBoolean)),
                    "combined phase changed its original controls");
            // Zero may be omitted entirely when encoding the legacy map-only form.
            if (limit != 0 || wire.getUnsignedByte(wire.readerIndex()) == 0) {
                require(wire.readVarInt() == limit && wire.readUtf(16).isEmpty() && wire.readUtf().isEmpty(),
                        "legacy score reader would consume part of the minimap");
            }
            require(area.equals(MinimapArea.read(wire)) && !wire.isReadable(), "combined phase changed map bounds");
            wire.readerIndex(0);
            var result = GamePhasePacket.decode(wire);
            require(!wire.isReadable() && frame.equals(result.frame()) && area.equals(result.minimap())
                            && result.forcedWinnerTeam().isEmpty() && view.equals(result.roomView()),
                    "combined phase failed round-trip at limit " + limit);
        }
    }

    private static void checkPhaseActionsWire(RoomViewFrame frame) {
        var wire = new FriendlyByteBuf(Unpooled.buffer());
        var actions = Map.of(ModeCapability.READY_STATE, true, ModeCapability.END_VOTE, false);
        try {
            new GamePhasePacket("WAITING", 37).encode(wire);
            require(GamePhasePacket.decode(wire).frame() == null && !wire.isReadable(), "legacy unscoped phase");
            wire.clear();
            wire.writeUtf("WAITING").writeInt(37);
            wire.writeNullable(frame, (buf, value) -> value.write(buf));
            var previous = GamePhasePacket.decode(wire);
            require(frame.equals(previous.frame()) && !wire.isReadable(), "protocol 19 phase without actions");
            wire.clear();
            previous.encode(wire);
            wire.writeMap(actions, FriendlyByteBuf::writeEnum, FriendlyByteBuf::writeBoolean);
            var current = GamePhasePacket.decode(wire);
            require(frame.equals(current.frame()) && !wire.isReadable(), "complete phase and action view decoded");
            wire.clear();
            current.encode(wire);
            require("WAITING".equals(wire.readUtf()) && wire.readInt() == 37
                            && frame.equals(wire.readNullable(RoomViewFrame::read)), "older reader sees the same phase and frame");
            require(wire.readableBytes() == 5 && actions.equals(wire.readMap(
                    buf -> buf.readEnum(ModeCapability.class), FriendlyByteBuf::readBoolean)) && !wire.isReadable(),
                    "compact action hints preserve both enabled and disabled values");
            require(TdmScoreGoal.limit(current.roomView()) == 75, "older servers retain the default score target");
            wire.clear();
            current.encode(wire);
            wire.writeVarInt(120);
            var withGoal = GamePhasePacket.decode(wire);
            require(!wire.isReadable() && TdmScoreGoal.limit(withGoal.roomView()) == 120 && withGoal.forcedWinnerTeam().isEmpty(),
                    "a custom target travels with the phase");
            wire.clear();
            withGoal.encode(wire);
            var view = GamePhasePacket.decode(wire).roomView();
            require(!wire.isReadable() && view.actionAvailability(ModeCapability.READY_STATE).orElse(false)
                    && TdmScoreGoal.limit(view) == 120, "score target preserves room controls on round-trip");
            require(TdmScoreGoal.progress(30, 120) == 0.25f && TdmScoreGoal.progress(60, 120) == 0.5f
                    && TdmScoreGoal.progress(-1, 120) == 0 && TdmScoreGoal.progress(121, 120) == 1,
                    "each score uses the full target and stays inside its own track");

            require(new GamePhasePacket(view, 120, "kortac").forcedWinnerTeam().isEmpty(),
                    "an award cannot leak into a non-settlement phase");
            for (String team : List.of("kortac", "specgru", "third_very_long_team", "TIE")) {
                wire.clear();
                wire.writeUtf("ENDED").writeInt(250);
                wire.writeNullable(frame, (buf, value) -> value.write(buf));
                wire.writeMap(actions, FriendlyByteBuf::writeEnum, FriendlyByteBuf::writeBoolean);
                wire.writeVarInt(120);
                if (team.length() > 16) wire.writeUtf("");
                wire.writeUtf(team);
                var ended = GamePhasePacket.decode(wire);
                require(!wire.isReadable() && team.equals(ended.forcedWinnerTeam()), "awarded team decoded");
                wire.clear();
                ended.encode(wire);
                var result = GamePhasePacket.decode(wire);
                require(!wire.isReadable() && frame.equals(result.frame()) && team.equals(result.forcedWinnerTeam())
                        && TdmScoreGoal.limit(result.roomView()) == 120, "award survives phase packet round-trip");
            }
        } finally {
            wire.release();
        }
    }
}
