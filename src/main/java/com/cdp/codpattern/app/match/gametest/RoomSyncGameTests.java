package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.model.MinimapArea;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.tdm.model.TdmScoreGoal;
import com.cdp.codpattern.compat.fpsmatch.map.CodTacticalTdmMap;
import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.cdp.codpattern.network.match.CombatMarkerConfigPacket;
import com.cdp.codpattern.network.match.GamePhasePacket;
import com.cdp.codpattern.network.match.ScoreUpdatePacket;
import com.cdp.codpattern.network.match.TeamPlayerListPacket;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.Map;
import java.util.UUID;

import static com.cdp.codpattern.app.match.gametest.MapDeletionGameTests.online;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class RoomSyncGameTests {
    @GameTest(template = "empty", batch = "room_sync")
    public static void waitingHeartbeatAndLiveChanges(GameTestHelper helper) throws Exception {
        var map = new CodTdmMap(helper.getLevel(), "sync-" + UUID.randomUUID(),
                new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8)));
        var config = CodTdmConfig.getConfig();
        int grace = config.getMarkerVisibleGraceTicks(), limit = config.getScoreLimit();
        var player = MapDeletionGameTests.player(helper);
        var wire = new Capture(player);
        FPSMCore.getInstance().registerMap(map.getGameType(), map);
        online(player, true);
        helper.getLevel().players().add(player);
        try {
            var teams = map.getMapTeams().getTeams();
            map.join(teams.get(0).name, player);
            map.mapTick();
            helper.assertTrue(wire.rosters == 1 && "WAITING".equals(wire.phase), "first room update");
            wire.expect(helper, "entry", 1, 1, 1);
            for (int i = 0; i < 2; i++) {
                map.syncToClient();
                wire.expect(helper, "explicit refresh", 1, 1, 1);
            }
            for (int i = 0; i < 19; i++) map.mapTick();
            wire.expect(helper, "unchanged waiting room", 0, 0, 0);
            map.mapTick();
            wire.expect(helper, "20th tick", 1, 1, 1);

            // All calls happen inside one server tick. Both the change and its reversal must arrive.
            config.setMarkerVisibleGraceTicks(grace + 1);
            map.mapTick();
            wire.expect(helper, "marker config", 0, 0, 1);
            helper.assertTrue(wire.grace == grace + 1, "modified grace transmitted");
            config.setMarkerVisibleGraceTicks(grace);
            config.setScoreLimit(limit + 1);
            map.mapTick();
            wire.expect(helper, "marker restored and score limit changed", 0, 1, 1);
            helper.assertTrue(wire.grace == grace, "restored grace transmitted");
            config.setScoreLimit(limit);
            map.mapTick();
            wire.expect(helper, "restored score limit", 0, 1, 0);

            map.getMapTeams().joinTeam(teams.get(1).name, player);
            map.mapTick();
            helper.assertTrue(wire.rosters == 1, "team change must send full roster");
            wire.expect(helper, "team changed", 1, 1, 1);
            player.setServerLevel(player.server.getLevel(Level.NETHER));
            map.mapTick();
            wire.expect(helper, "dimension changed", 1, 1, 1);
            player.setServerLevel(helper.getLevel());
            map.mapTick();
            wire.expect(helper, "dimension restored", 1, 1, 1);

            map.startGame();
            for (int i = 1; i <= 3; i++) {
                map.mapTick();
                helper.assertTrue("COUNTDOWN".equals(wire.phase)
                        && wire.remaining == MatchOpeningTiming.beforeTeleportTicks() - i,
                        "countdown must advance every tick");
                wire.clear();
            }
            var old = ServerRoomViews.current(player);
            FPSMCore.handlePlayerLogout(player);
            ServerRoomViews.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
            online(player, false);
            helper.getLevel().players().remove(player);
            map.mapTick();
            player = new ServerPlayer(player.server, helper.getLevel(), player.getGameProfile());
            wire = new Capture(player);
            online(player, true);
            helper.getLevel().players().add(player);
            var current = ServerRoomViews.refresh(player);
            FPSMCore.handlePlayerLogin(player);
            helper.assertTrue(current != null && !current.equals(old) && current.equals(wire.view)
                    && "COUNTDOWN".equals(wire.phase) && wire.rosters == 1, "fresh reconnect snapshot");
            wire.expect(helper, "reconnected", 1, 1, 1);
        } finally {
            config.setScoreLimit(limit);
            config.setMarkerVisibleGraceTicks(grace);
            player.setServerLevel(helper.getLevel());
            map.resetGame();
            if (map.hasRegisteredMember(player)) map.leave(player);
            helper.getLevel().players().remove(player);
            online(player, false);
            FPSMCore.getInstance().unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "room_sync")
    public static void minimapAndScoreShareOnePhase(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var bounds = new AreaData(new BlockPos(6, 8, -7), new BlockPos(-4, 0, 9));
        var expected = new MinimapArea(level.dimension().location(), -4, -7, 7, 10);
        var config = CodTdmConfig.getConfig();
        int previousLimit = config.getScoreLimit();
        try {
            config.setScoreLimit(128);
            for (boolean tactical : new boolean[]{false, true}) {
                String name = "area-" + UUID.randomUUID();
                CodTdmMap map = tactical ? new CodTacticalTdmMap(level, name, bounds) : new CodTdmMap(level, name, bounds);
                FPSMCore.getInstance().registerMap(map.getGameType(), map);
                try {
                    assertNextRound(helper, map, expected, 128);
                } finally {
                    FPSMCore.getInstance().unregisterMap(map);
                    map.getMapTeams().retireCreatedScoreboardTeams();
                }
            }
        } finally {
            config.setScoreLimit(previousLimit);
        }
        helper.succeed();
    }

    public static void assertNextRound(GameTestHelper helper, CodTdmMap map, MinimapArea expected, int limit) throws Exception {
        var level = helper.getLevel();
        var player = MapDeletionGameTests.player(helper);
        var wire = new Capture(player);
        online(player, true);
        level.players().add(player);
        try {
            map.join(player);
            map.mapTick();
            helper.assertTrue("WAITING".equals(wire.phase) && wire.bounds == null, "no map before play");
            map.startGame();
            int opening = MatchOpeningTiming.beforeTeleportTicks() + MatchOpeningTiming.afterTeleportTicks();
            for (int i = 0; i < opening; i++) map.mapTick();
            wire.clear();
            map.syncToClient();
            helper.assertTrue(wire.phases == 1 && "PLAYING".equals(wire.phase)
                    && expected.equals(wire.bounds) && wire.scoreLimit == limit,
                    "one phase must carry arena and score goal in " + map.getGameType());
            map.victory();
            map.syncToClient();
            helper.assertTrue("ENDED".equals(wire.phase) && wire.bounds == null, "no map at settlement");
        } finally {
            map.resetGame();
            if (map.hasRegisteredMember(player)) map.leave(player);
            level.players().remove(player);
            online(player, false);
        }
    }

    /** Observe Forge payloads at the transport boundary and resolve IDs through the live channel. */
    private static final class Capture extends Connection {
        private final int scoreId = id(new ScoreUpdatePacket(0, 0, 0));
        private final int phaseId = id(new GamePhasePacket("WAITING", 0));
        private final int markerId = id(new CombatMarkerConfigPacket(1, 1, 1, 1));
        private final int rosterId = id(new TeamPlayerListPacket("", 0, Map.of()));
        private int scores, phases, markers, rosters, grace, remaining;
        private String phase;
        private MinimapArea bounds;
        private int scoreLimit;
        private RoomViewContext view;

        Capture(ServerPlayer player) {
            super(PacketFlow.SERVERBOUND);
            player.connection = new ServerGamePacketListenerImpl(player.server, this, player) {
                @Override public void send(Packet<?> packet) { Capture.this.send(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { send(packet); }
            };
        }

        private static int id(Object example) {
            var data = new FriendlyByteBuf(Unpooled.buffer());
            try {
                ModNetworkChannel.channel().encodeMessage(example, data);
                return data.readUnsignedByte();
            } finally { data.release(); }
        }

        @Override public void send(Packet<?> packet, PacketSendListener listener) { send(packet); }
        @Override public void send(Packet<?> packet) {
            if (!(packet instanceof ClientboundCustomPayloadPacket custom)
                    || !custom.getIdentifier().toString().equals("codpattern:main")) return;
            var data = custom.getData();
            try {
                int id = data.readUnsignedByte();
                if (id == scoreId) {
                    scores++;
                    view = ScoreUpdatePacket.decode(data).frame().context();
                } else if (id == phaseId) {
                    phases++;
                    var packetPhase = GamePhasePacket.decode(data);
                    var snapshot = packetPhase.roomView();
                    phase = snapshot == null ? null : snapshot.phaseKey();
                    remaining = snapshot == null ? 0 : snapshot.remainingTimeTicks();
                    scoreLimit = snapshot == null ? 0 : TdmScoreGoal.limit(snapshot);
                    bounds = packetPhase.minimap();
                } else if (id == markerId) {
                    markers++;
                    data.skipBytes(Float.BYTES + Integer.BYTES + Double.BYTES);
                    grace = data.readInt();
                } else if (id == rosterId) {
                    rosters++;
                }
            } finally { data.release(); }
        }

        void clear() { scores = phases = markers = rosters = 0; }

        void expect(GameTestHelper helper, String label, int score, int state, int marker) {
            helper.assertTrue(scores == score && phases == state && markers == marker,
                    label + " got score/phase/marker " + scores + "/" + phases + "/" + markers);
            clear();
        }
    }
}
