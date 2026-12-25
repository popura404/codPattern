package com.cdp.codpattern.fpsmatch.room;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomSummarySnapshots;
import com.cdp.codpattern.app.match.port.ModeRoomReadPort;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.network.match.RoomListSyncPacket;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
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
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.cdp.codpattern.app.match.gametest.MapDeletionGameTests.online;
import static com.cdp.codpattern.app.match.gametest.MapDeletionGameTests.player;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class LobbyPushGameTests {
    private LobbyPushGameTests() {}

    @GameTest(template = "empty", batch = "lobby_push", timeoutTicks = 100)
    public static void lobbyVersionsSubscriptionsAndCadence(GameTestHelper helper) throws Exception {
        var room = new MeasuredRoom(helper, "lobby-" + UUID.randomUUID().toString().substring(0, 8));
        var core = FPSMCore.getInstance();
        var clients = new ArrayList<Capture>();
        core.registerMap(room.getGameType(), room);
        try {
            for (int i = 0; i < 4; i++) {
                var client = new Capture(player(helper));
                clients.add(client);
                online(client.player, true);
            }
            checkSubscriptions(helper, room, clients.get(0), clients.get(1));
            // One retained participant keeps this waiting room on the original ordinary sync path.
            room.getMapTeams().getTeams().get(0).join(clients.get(0).player);
            for (int round = 1; round <= 3; round++) {
                for (int subscribers : new int[]{0, 1, 4}) {
                    minute(helper, room, clients, subscribers, false, round);
                    minute(helper, room, clients, subscribers, true, round);
                }
            }
            helper.succeed();
        } finally {
            for (var client : clients) {
                room.getMapTeams().leaveTeam(client.player);
                online(client.player, false);
            }
            core.unregisterMap(room);
            room.getMapTeams().retireCreatedScoreboardTeams();
        }
    }

    private static void checkSubscriptions(GameTestHelper helper, MeasuredRoom room, Capture a, Capture b)
            throws Exception {
        long[] now = {0};
        var manager = new CodTdmRoomManager(a.player.server, () -> now[0]);
        var id = room.roomHandle().roomId();
        var teams = room.getMapTeams().getTeams();
        try {
            manager.subscribeLobbySummary(a.player);
            manager.subscribeLobbySummary(b.player);
            helper.assertTrue(a.version == 1 && b.version == 1 && a.rows.get(id).playerCount == 0,
                    "subscribers need an immediate complete snapshot");
            manager.markRoomListDirty();
            now[0] = 350;
            manager.flushPendingRoomPush();
            helper.assertTrue(a.packets == 1 && b.packets == 1, "a hint without changed data is not a broadcast");
            teams.get(0).join(a.player);
            manager.markRoomListDirty();
            manager.syncRoomListToClient(a.player);
            manager.syncRoomListToClient(a.player);
            helper.assertTrue(a.version == 2 && a.rows.get(id).playerCount == 1 && b.version == 1,
                    "manual refresh updates version once and only sends to the requester");
            now[0] = 700;
            manager.flushPendingRoomPush();
            helper.assertTrue(b.version == 2 && b.rows.get(id).playerCount == 1,
                    "a manual refresh must not consume a pending broadcast");
            room.getMapTeams().joinTeam(teams.get(1).name, a.player);
            manager.syncRoomListToClient(b.player);
            helper.assertTrue(b.version == 3 && b.rows.get(id).teamPlayerCounts.get(teams.get(1).name) == 1,
                    "team changes with unchanged total must invalidate the snapshot even inside one tick");
            manager.unsubscribeLobbySummary(b.player);
            int stopped = b.packets;
            online(a.player, false);
            int beforeDisconnect = a.packets;
            now[0] += 1000;
            manager.flushPendingRoomPush();
            manager.subscribeLobbySummary(b.player);
            helper.assertTrue(b.packets == stopped + 1 && b.rows.get(id).playerCount == 1,
                    "reopening must include reserved offline players");
            online(a.player, true);
            now[0] += 1000;
            manager.flushPendingRoomPush();
            helper.assertTrue(a.packets == beforeDisconnect && b.packets == stopped + 2,
                    "an offline subscriber cannot silently resubscribe on reconnect");
            long prior = b.version;
            room.setMatchEndTeleportPoint(new SpawnPointData(Level.NETHER, new BlockPos(0, 70, 0), 0, 0));
            manager.syncRoomListToClient(b.player);
            helper.assertTrue(b.version > prior && b.rows.get(id).hasMatchEndTeleportPoint, "end point change");
            int capacity = b.rows.get(id).maxPlayers;
            var firstTeam = teams.get(0);
            firstTeam.restoreSettings(firstTeam.getPlayerLimit() + 1, firstTeam.getSpawnProfile());
            manager.syncRoomListToClient(b.player);
            helper.assertTrue(b.rows.get(id).maxPlayers == capacity + 1, "capacity-only edit must be visible");
            room.getMapTeams().leaveTeam(a.player);
            var core = FPSMCore.getInstance();
            core.unregisterMap(room);
            var renamed = new MeasuredRoom(helper, room.mapName + "-new");
            try {
                core.registerMap(renamed.getGameType(), renamed);
                manager.syncRoomListToClient(b.player);
                helper.assertTrue(!b.rows.containsKey(id) && b.rows.containsKey(renamed.roomHandle().roomId()),
                        "a replacement registration must publish its new name immediately on refresh");
                core.unregisterMap(renamed);
                manager.syncRoomListToClient(b.player);
                helper.assertTrue(!b.rows.containsKey(renamed.roomHandle().roomId()), "removed map must disappear");
            } finally {
                core.unregisterMap(renamed);
                renamed.getMapTeams().retireCreatedScoreboardTeams();
            }
            core.registerMap(room.getGameType(), room);
            manager.clear();
            stopped = b.packets;
            now[0] += 1000;
            manager.flushPendingRoomPush();
            helper.assertTrue(b.packets == stopped, "world cleanup drops the old subscriber");
            manager.subscribeLobbySummary(a.player);
            helper.assertTrue(a.version == 1 && a.rows.get(id).playerCount == 0,
                    "new session must start with fresh data and version");
        } finally {
            manager.clear();
        }
    }

    private static void minute(GameTestHelper helper, MeasuredRoom room, List<Capture> clients,
                               int subscribers, boolean churn, int round) {
        long[] clock = {0};
        var manager = new CodTdmRoomManager(clients.get(0).player.server, () -> clock[0]);
        var first = clients.get(0);
        var participant = clients.get(1).player;
        var team = room.getMapTeams().getTeams().get(1);
        var id = room.roomHandle().roomId();
        for (int i = 0; i < subscribers; i++) manager.subscribeLobbySummary(clients.get(i).player);
        clients.forEach(Capture::resetCounts);
        room.builds = 0;
        int hints = 0, pending = -1, maxDelay = 0, oldPending = -1, oldMax = 0, oldBroadcasts = 0;
        int audience = 1;
        for (int tick = 1; tick <= 1200; tick++) {
            clock[0] = tick * 50L;
            if (churn && tick % 12 == 1) {
                if (team.hasPlayer(participant.getUUID())) team.leave(participant);
                else team.join(participant);
                audience = 1 + team.getPlayerCount();
                manager.markRoomListDirty();
                hints++;
                if (subscribers > 0) pending = oldPending = tick;
            }
            // Stage 4 dirtied each ordinary occupied-room sync. Model its 350 ms gate.
            if (subscribers > 0 && tick % 7 == 0) {
                oldBroadcasts++;
                if (oldPending >= 0) oldMax = Math.max(oldMax, (tick - oldPending) * 50);
                oldPending = -1;
            }
            int packets = first.packets;
            manager.flushPendingRoomPush();
            if (pending >= 0 && first.packets > packets && first.rows.get(id).playerCount == audience) {
                maxDelay = Math.max(maxDelay, (tick - pending) * 50);
                pending = -1;
            }
            helper.assertTrue(pending < 0 || (tick - pending) * 50 < 350, "room change missed dirty deadline");
        }
        int bytes = 0;
        for (int i = 0; i < clients.size(); i++) {
            var client = clients.get(i);
            helper.assertTrue(client.packets == (i < subscribers ? first.packets : 0),
                    "multicast must reach all and only current subscribers");
            bytes += client.bytes;
        }
        if (subscribers == 0) {
            helper.assertTrue(room.builds == 0 && bytes == 0, "unobserved lobby must not collect summaries");
        } else {
            helper.assertTrue(first.packets == (churn ? 100 : 60) && pending == -1, "unexpected lobby cadence");
            helper.assertTrue(room.builds == (churn ? 100 : 0), "rebuild once per actual change: " + room.builds);
            helper.assertTrue(bytes == first.packetSize * first.packets * subscribers, "payload size changed");
        }
        LogUtils.getLogger().info("LOBBY round={} subscribers={} churn={} ticks=1200 "
                        + "hints={} builds={} broadcasts={} bytes={} maxDelayMs={} "
                        + "legacyModelHints=1200 legacyBuildsAndBroadcasts={} legacyBytes={} legacyMaxDelayMs={}",
                round, subscribers, churn, hints, room.builds, first.packets, bytes, maxDelay,
                oldBroadcasts, oldBroadcasts * subscribers * first.packetSize, oldMax);
        manager.clear();
    }

    /** Count actual constructions without a production counter. Delegate the cache key to the real port. */
    private static final class MeasuredRoom extends CodTdmMap {
        private ModeRoomHandle measured;
        private int builds;

        MeasuredRoom(GameTestHelper helper, String name) {
            super(helper.getLevel(), name, new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8)));
        }

        @Override public ModeRoomHandle roomHandle() {
            if (measured == null) {
                var real = super.roomHandle();
                var port = (ModeRoomReadPort) Proxy.newProxyInstance(ModeRoomReadPort.class.getClassLoader(),
                        new Class<?>[]{ModeRoomReadPort.class, RoomSummarySnapshots.Keyed.class},
                        (proxy, method, args) -> {
                            if ("metrics".equals(method.getName())) builds++;
                            return method.invoke(real.summaryPort(), args);
                        });
                measured = ModeRoomHandle.builder(real.roomId(), port, real.lifecyclePort())
                        .withMapEdit(real.mapEditPort().orElseThrow()).build();
            }
            return measured;
        }
    }

    private static final class Capture extends Connection {
        final ServerPlayer player;
        final Map<RoomId, RoomListSyncPacket.RoomInfo> rows = new HashMap<>();
        final int lobbyId;
        long version;
        int packets, bytes, packetSize;

        Capture(ServerPlayer player) {
            super(PacketFlow.SERVERBOUND);
            this.player = player;
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                ModNetworkChannel.channel().encodeMessage(new RoomListSyncPacket(0, Map.of()), buf);
                lobbyId = buf.readUnsignedByte();
            } finally {
                buf.release();
            }
            player.connection = new ServerGamePacketListenerImpl(player.server, this, player) {
                @Override public void send(Packet<?> packet) { Capture.this.send(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { send(packet); }
            };
        }

        @Override public void send(Packet<?> packet, PacketSendListener listener) { send(packet); }
        @Override public void send(Packet<?> packet) {
            if (!(packet instanceof ClientboundCustomPayloadPacket custom)
                    || !"codpattern:main".equals(custom.getIdentifier().toString())) return;
            var data = custom.getData();
            try {
                int length = data.readableBytes();
                if (data.readUnsignedByte() != lobbyId) return;
                packets++;
                bytes += length;
                packetSize = length;
                version = data.readLong();
                rows.clear();
                for (int left = data.readInt(); left > 0; left--) {
                    rows.put(RoomId.read(data), RoomListSyncPacket.RoomInfo.read(data));
                }
            } finally {
                data.release();
            }
        }

        void resetCounts() { packets = bytes = 0; }
    }
}
