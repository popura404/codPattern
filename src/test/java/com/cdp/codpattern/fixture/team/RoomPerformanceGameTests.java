package com.cdp.codpattern.fixture.team;

import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.event.RoomFoodLockEventHandler;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Include the room handlers that run after Minecraft writes its tickTimes ring. */
@Mod.EventBusSubscriber(modid = TeamTestAddon.MOD_ID)
@GameTestHolder(TeamTestAddon.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoomPerformanceGameTests {
    private static long tickStart, lastTick;

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void start(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) tickStart = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void end(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) lastTick = System.nanoTime() - tickStart;
    }

    private static final boolean PLAYING = Boolean.getBoolean("codpattern.qa.playing");
    private static final int WARMUP = PLAYING ? 60 : 20;
    private static final int SAMPLES = PLAYING ? 200 : 40;
    private static final int ROUNDS = 3;
    private static final int[] ROOMS = PLAYING ? new int[]{1, 8, 16} : new int[]{0, 10, 50, 50, 8, 0, 10};
    private final List<CodTdmMap> rooms = new ArrayList<>();
    private final List<ServerPlayer> members = new ArrayList<>();
    private final UUID outsider = new UUID(1234, 5678);
    private final long[] ticks = new long[SAMPLES];
    private final GameTestHelper helper;
    private final FPSMCore core = FPSMCore.getInstance();
    private final com.sun.management.ThreadMXBean memory = ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
    private int scenario;
    private int elapsed;
    private long started, allocated, bytes, packets, startBytes, startPackets;
    private ServerPlayer viewer;

    private RoomPerformanceGameTests(GameTestHelper helper) { this.helper = helper; }

    @GameTest(template = "empty", batch = "room_measurement", timeoutTicks = 2400)
    public static void measureRooms(GameTestHelper helper) throws Exception {
        var run = new RoomPerformanceGameTests(helper);
        var level = helper.getLevel();
        System.out.printf("CDP-QA seed=%d view=%d simulation=%d maxHeap=%d%n", level.getSeed(),
                level.getServer().getPlayerList().getViewDistance(), level.getServer().getPlayerList().getSimulationDistance(),
                Runtime.getRuntime().maxMemory());
        helper.onEachTick(run::sample);
    }

    private ServerPlayer fake() throws Exception {
        var player = MapDeletionGameTests.player(helper);
        var wire = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) { player.connection.send(packet); }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { player.connection.send(packet); }
        };
        player.connection = new ServerGamePacketListenerImpl(player.server, wire, player) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom) {
                    ++packets;
                    var data = custom.getData();
                    try { bytes += data.readableBytes(); } finally { data.release(); }
                }
            }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { send(packet); }
        };
        MapDeletionGameTests.online(player, true);
        return player;
    }

    private void setup() throws Exception {
        for (int i = 0; i < ROOMS[scenario]; i++) {
            var room = new CodTdmMap(helper.getLevel(), "qa" + scenario + "-" + i,
                    new AreaData(BlockPos.ZERO, new BlockPos(10, 10, 10)));
            rooms.add(room);
            core.registerMap(room.getGameType(), room);
            if (PLAYING || scenario == 4) {
                int seats = PLAYING && scenario == 0 ? 8 : 4;
                for (int j = 0; j < seats; j++) {
                    var player = fake();
                    members.add(player);
                    if (j == seats - 1) room.getSpectatorTeam().join(player);
                    else room.getMapTeams().getTeams().get(j % 2).join(player);
                    ServerRoomViews.admitted(player, RoomTerminationService.id(room));
                }
                if (PLAYING) {
                    for (var team : room.getMapTeams().getTeams()) {
                        for (int p = 0; p < seats; p++) {
                            team.addSpawnPointData(new SpawnPointData(helper.getLevel().dimension(),
                                    helper.absolutePos(new BlockPos(1 + p, 2, 1)), 0, 0));
                        }
                    }
                    room.startGame();
                    int opening = MatchOpeningTiming.beforeTeleportTicks() + MatchOpeningTiming.afterTeleportTicks();
                    for (int tick = 0; tick < opening; tick++) room.tick();
                    helper.assertTrue(room.readPort().isPlayingPhase(), "opening failed");
                }
            }
        }
        helper.assertTrue(core.registeredMaps().size() == rooms.size(), "use a fresh isolated QA world");
        if (scenario == 3 || scenario >= 5) {
            viewer = fake();
            onlineList().add(viewer);
            CodTdmRoomManager.getInstance().subscribeLobbySummary(viewer);
        }
    }

    @SuppressWarnings("unchecked")
    private List<ServerPlayer> onlineList() throws ReflectiveOperationException {
        var list = viewer.server.getPlayerList();
        for (var field : net.minecraft.server.players.PlayerList.class.getDeclaredFields()) {
            if (field.getType() != List.class || !field.getGenericType().getTypeName().contains("ServerPlayer")) continue;
            field.setAccessible(true);
            if (field.get(list) != list.getPlayers()) return (List<ServerPlayer>) field.get(list);
        }
        throw new IllegalStateException("Mutable player list not found");
    }

    private void close() throws Exception {
        if (viewer != null) {
            CodTdmRoomManager.getInstance().unsubscribeLobbySummary(viewer);
            onlineList().remove(viewer);
            MapDeletionGameTests.online(viewer, false);
            viewer = null;
        }
        if (PLAYING) for (var room : rooms) room.resetGame();
        for (var member : members) {
            var room = core.getMapByPlayerWithSpec(member);
            if (!PLAYING || room.isPresent()) {
                room.orElseThrow().getMapTeams().leaveTeam(member);
                ServerRoomViews.departed(member, RoomTerminationService.id(room.orElseThrow()));
            }
            MapDeletionGameTests.online(member, false);
        }
        members.clear();
        for (var room : rooms) {
            core.unregisterMap(room);
            room.getMapTeams().retireCreatedScoreboardTeams();
        }
        rooms.clear();
    }

    private long allocation() {
        return memory == null ? 0 : memory.getThreadAllocatedBytes(Thread.currentThread().getId());
    }

    private void sample() {
        try {
            if (elapsed == 0) setup();
            int count = elapsed++ - WARMUP;
            if (count < 0) return;
            if (count == 0) {
                started = System.nanoTime();
                allocated = allocation();
                startBytes = bytes;
                startPackets = packets;
                return;
            }
            helper.assertTrue(lastTick > 0, "missing Forge tick events");
            ticks[(count - 1) % SAMPLES] = lastTick;
            if (count % SAMPLES != 0) return;
            long now = System.nanoTime();
            long heap = allocation();
            Arrays.sort(ticks);
            System.out.printf(Locale.ROOT, "CDP-QA rooms=%d members=%d sub=%d round=%d n=%d mean=%.3f p95=%.3f p99=%.3f max=%.3f tps=%.2f B/tick=%d packets=%d payload=%d%n",
                    rooms.size(), members.size(), viewer == null ? 0 : 1, count / SAMPLES, SAMPLES,
                    Arrays.stream(ticks).average().orElseThrow()/1e6, ticks[(int) Math.ceil(SAMPLES * .95) - 1]/1e6,
                    ticks[(int) Math.ceil(SAMPLES * .99) - 1]/1e6, ticks[SAMPLES - 1]/1e6,
                    SAMPLES*1e9/(now-started), (heap-allocated)/SAMPLES, packets-startPackets, bytes-startBytes);
            started = now;
            allocated = heap;
            startBytes = bytes;
            startPackets = packets;
            if (count == SAMPLES * ROUNDS) {
                if (PLAYING) {
                    for (var room : rooms) helper.assertTrue(room.readPort().isPlayingPhase(), "premature end");
                    for (var player : members) {
                        helper.assertTrue(core.getMapByPlayerWithSpec(player).isPresent(), "lost a member during sampling");
                    }
                } else if (scenario == 2) saveBurst();
                if (scenario == 4) lookups();
                close();
                elapsed = 0;
                if (++scenario == ROOMS.length) helper.succeed();
            }
        } catch (Exception failure) {
            throw new IllegalStateException("scenario=" + scenario, failure);
        }
    }

    private void saveBurst() {
        var provider = ModeMapPersistenceRegistry.find("frontline").orElseThrow();
        for (int n = 0; n <= ROUNDS; n++) {
            long start = System.nanoTime();
            for (var room : rooms) provider.save(room, core.getFPSMDataManager());
            System.out.printf(Locale.ROOT, "CDP-QA save50 round=%d ms=%.3f%n", n, (System.nanoTime()-start)/1e6);
        }
    }

    private void lookups() {
        var member = members.get(members.size()-2);
        var tick = new TickEvent.PlayerTickEvent(TickEvent.Phase.END, member);
        for (int round = 0; round <= ROUNDS; round++) {
            int found = 0;
            long before = System.nanoTime();
            for (int i = 0; i < 20000; i++) {
                if (core.getMapByPlayer(member.getUUID()).isPresent()) found++;
                if (core.getMapByPlayer(outsider).isPresent()) found++;
            }
            long middle = System.nanoTime();
            for (int i = 0; i < 20000; i++) RoomFoodLockEventHandler.onPlayerTick(tick);
            long after = System.nanoTime();
            helper.assertTrue(found == 20000, "last-room lookup or miss changed");
            System.out.printf(Locale.ROOT, "CDP-QA round=%d query40k=%.3f food20k=%.3f%n",
                    round, (middle-before)/1e6, (after-middle)/1e6);
        }
    }
}
