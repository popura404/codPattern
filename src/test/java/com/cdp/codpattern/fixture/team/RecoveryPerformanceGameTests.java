package com.cdp.codpattern.fixture.team;

import com.cdp.codpattern.app.match.gametest.MapDeletionGameTests;
import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.RoomTransferService;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.app.tdm.service.TdmSettlementTiming;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static com.cdp.codpattern.app.match.gametest.MapDeletionGameTests.online;

/** Opt-in, isolated world. Start/stop JFR, stage players and clean up outside the measured server ticks. */
@GameTestHolder(TeamTestAddon.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RecoveryPerformanceGameTests {
    private enum Scenario {
        SINGLE(1), MULTI(8), TRANSFER(8), FORCE_1(1), FORCE(8), FORCE_16(16), FORCE_32(32), LOGIN(8);

        final int players;

        Scenario(int players) { this.players = players; }
    }
    private static final int ROUNDS = 3;
    private static final String SOURCE = "qa-recovery-source";
    private final GameTestHelper helper;
    private final MinecraftServer server;
    private final FPSMCore core = FPSMCore.getInstance();
    private final RoomTerminationService service;
    private final RoomTransferService transfers;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final List<UUID> requests = new ArrayList<>();
    private CodTdmMap source, target;
    private Recording recording;
    private int sample, trigger, ticks;
    private long started, first, last, peak;
    private final long[] samples = new long[TdmSettlementTiming.TOTAL_TICKS + 2];
    private boolean measuring;

    private RecoveryPerformanceGameTests(GameTestHelper helper) {
        this.helper = helper;
        server = helper.getLevel().getServer();
        service = RoomTerminationService.get(server);
        transfers = RoomTransferService.get(server);
    }

    @GameTest(template = "empty", batch = "recovery_measurement", timeoutTicks = 2200)
    public static void measureRecovery(GameTestHelper helper) {
        var run = new RecoveryPerformanceGameTests(helper);
        MinecraftForge.EVENT_BUS.register(run);
        helper.onEachTick(run::step);
    }

    // The vanilla tickTimes ring is updated BEFORE Forge's END handlers, where TDM finishes settlement.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void before(TickEvent.ServerTickEvent event) {
        if (event.getServer() == server && event.phase == TickEvent.Phase.START) started = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void after(TickEvent.ServerTickEvent event) {
        if (!measuring || event.getServer() != server || event.phase != TickEvent.Phase.END) return;
        last = System.nanoTime() - started;
        samples[ticks] = last;
        if (ticks++ == 0) first = last;
        peak = Math.max(peak, last);
    }

    private void step() {
        var scenario = Scenario.values()[sample / ROUNDS];
        try {
            if (recording == null) {
                prepare(scenario);
                recording = new Recording();
                for (var event : List.of("jdk.FileWrite", "jdk.FileForce")) {
                    recording.enable(event).withThreshold(Duration.ZERO).withoutStackTrace();
                }
                recording.start();
                trigger = server.getTickCount() + (scenario == Scenario.TRANSFER ? 61 : 1);
                return;
            }
            if (server.getTickCount() < trigger) return;
            if (!measuring) {
                peak = ticks = 0;
                measuring = true;
                switch (scenario) {
                    case SINGLE, MULTI -> source.victory();
                    case FORCE_1, FORCE, FORCE_16, FORCE_32 -> {
                        var id = RoomTerminationService.id(source);
                        var result = service.forceEnd(server.createCommandSourceStack(), id, service.generation(id));
                        helper.assertTrue(result.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "force end " + result);
                    }
                    case TRANSFER -> {
                        for (int i = 0; i < players.size(); i++) transfers.decide(players.get(i), requests.get(i), true);
                    }
                    case LOGIN -> {
                        for (var player : players) {
                            online(player, true);
                            helper.assertTrue(service.recoverOnLogin(player), "offline player must be restored");
                        }
                    }
                }
                return;
            }
            if ((scenario == Scenario.SINGLE || scenario == Scenario.MULTI)
                    && !service.terminated(RoomTerminationService.id(source))) {
                helper.assertTrue(ticks <= TdmSettlementTiming.TOTAL_TICKS, "settlement timer did not finish");
                return;
            }
            measuring = false;
            recording.stop();
            verify(scenario);
            report(scenario);
            recording.close();
            recording = null;
            cleanup();
            if (++sample == Scenario.values().length * ROUNDS) {
                MinecraftForge.EVENT_BUS.unregister(this);
                helper.succeed();
            }
        } catch (Exception | LinkageError failure) {
            measuring = false;
            MinecraftForge.EVENT_BUS.unregister(this);
            if (recording != null) recording.close();
            throw new IllegalStateException("Recovery profiling " + scenario + " round " + (sample % ROUNDS + 1), failure);
        }
    }

    private void prepare(Scenario scenario) throws Exception {
        source = new CodTdmMap(helper.getLevel(), SOURCE, new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8))) {
            @Override public boolean teleportPlayerToRoundStartPoint(ServerPlayer player) { return true; }
            @Override public void givePlayerKitsSilently(ServerPlayer player) {
                service.registerRoundInventory(player);
                player.getInventory().setItem(0, new ItemStack(Items.STICK));
            }
        };
        core.registerMap(source.getGameType(), source);
        // Scale only the synthetic map's roster. All joins, kits and termination still use the real mode.
        if (scenario.players > 8) {
            var teams = source.getMapTeams().getTeams();
            int capacity = (scenario.players + teams.size() - 1) / teams.size();
            for (var team : teams) team.restoreSettings(Math.max(team.getPlayerLimit(), capacity), team.getSpawnProfile());
        }
        for (int i = 0; i < scenario.players; i++) {
            var player = MapDeletionGameTests.player(helper);
            players.add(player);
            online(player, true);
            source.join(player);
            helper.assertTrue(source.hasRegisteredMember(player), "fixture membership " + i);
        }
        source.startGame();
        for (int i = 0; i < MatchOpeningTiming.beforeTeleportTicks() + MatchOpeningTiming.afterTeleportTicks(); i++) {
            source.tick();
        }
        helper.assertTrue(source.readPort().isPlayingPhase(), "real PLAYING round required");
        for (var player : players) helper.assertTrue(player.getInventory().getItem(0).is(Items.STICK), "armed kit");
        if (scenario == Scenario.TRANSFER) {
            target = new CodTdmMap(helper.getLevel(), "qa-recovery-target", new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8)));
            core.registerMap(target.getGameType(), target);
            target.beginAttempt();
            for (var player : players) {
                UUID request = UUID.randomUUID();
                requests.add(request);
                transfers.requestJoin(player, RoomTerminationService.id(target).encode(), null, request);
                helper.assertTrue(transfers.knownRequest(player, request), "offer must exist before the cancel window");
            }
        } else if (scenario == Scenario.LOGIN) {
            for (var player : players) {
                FPSMCore.handlePlayerLogout(player);
                online(player, false);
            }
            source.resetGame();
            for (var player : players) helper.assertTrue(service.playerPending(player.getUUID()), "offline checkpoint");
        }
    }

    private void verify(Scenario scenario) {
        if (scenario != Scenario.TRANSFER) {
            var status = service.status(RoomTerminationService.id(source));
            helper.assertTrue(status.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "settlement " + status);
        }
        for (var player : players) {
            helper.assertTrue(!service.playerPending(player.getUUID()) && player.getInventory().isEmpty()
                    && !service.roomTransfers().containsKey(player.getUUID()), "clean player state");
            if (scenario == Scenario.TRANSFER) {
                helper.assertTrue(!source.hasRegisteredMember(player) && target.hasRegisteredMember(player)
                        && service.activeMember(target, player.getUUID()), "durable handoff");
            }
            if (scenario == Scenario.LOGIN) {
                player.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
                helper.assertTrue(!service.recoverOnLogin(player) && player.getInventory().getItem(0).is(Items.DIAMOND),
                        "duplicate login must not clear the new inventory");
            }
        }
    }

    private void cleanup() throws Exception {
        for (var player : players) {
            if (source.hasRegisteredMember(player)) source.leave(player);
            if (target != null && target.hasRegisteredMember(player)) target.leave(player);
            service.leave(player);
            transfers.logout(player);
            ServerRoomViews.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
            online(player, false);
        }
        players.clear();
        requests.clear();
        retire(source);
        if (target != null) retire(target);
        target = null;
    }

    private void retire(CodTdmMap map) {
        map.resetGame();
        core.unregisterMap(map);
        map.getMapTeams().retireCreatedScoreboardTeams();
    }

    private void report(Scenario scenario) throws Exception {
        var nbt = new Io();
        var ledger = new Io();
        var result = new Io();
        var dump = Files.createTempFile(server.getWorldPath(LevelResource.ROOT), "qa-recovery-", ".jfr");
        try {
            recording.dump(dump);
            try (var file = new RecordingFile(dump)) {
                while (file.hasMoreEvents()) {
                    var event = file.readEvent();
                    if (!event.hasField("path") || event.getThread() == null
                            || event.getThread().getJavaThreadId() != Thread.currentThread().getId()) continue;
                    var path = event.getString("path");
                    if (path == null) continue;
                    String name = path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
                    if (name.contains("-recovery-") && name.endsWith(".dat")) nbt.add(path, event);
                    else if (name.startsWith("recovery-") && name.endsWith(".tmp")) ledger.add(path, event);
                    else if (name.contains("-" + SOURCE + "-") && name.endsWith(".json")) result.add(path, event);
                }
            }
        } finally {
            Files.deleteIfExists(dump);
        }
        java.util.Arrays.sort(samples, 0, ticks);
        double p99 = samples[(int) Math.ceil(ticks * .99) - 1] / 1e6;
        System.out.printf(Locale.ROOT, "CDP-REC case=%s round=%d ok=%d/%d ticks=%d firstMs=%.3f lastMs=%.3f peakMs=%.3f p99Ms=%.3f "
                        + "nbt[%s] ledger[%s] result[%s]%n", scenario, sample % ROUNDS + 1, players.size(), players.size(),
                ticks, first / 1e6, last / 1e6, peak / 1e6, p99, nbt, ledger, result);
        helper.assertTrue(ticks > 0 && nbt.complete() && ledger.complete(), "missing JFR write/force observations");
    }

    private static final class Io {
        private final Set<String> files = new HashSet<>();
        private int writes, forces;
        private long bytes, forceNanos;

        void add(String path, RecordedEvent event) {
            if (event.getEventType().getName().equals("jdk.FileForce")) {
                forces++;
                forceNanos += event.getDuration().toNanos();
            } else if (event.getEventType().getName().equals("jdk.FileWrite")) {
                files.add(path);
                writes++;
                bytes += event.getLong("bytesWritten");
            }
        }

        boolean complete() { return bytes > 0 && files.size() == forces; }

        @Override public String toString() {
            return String.format(Locale.ROOT, "files=%d writes=%d bytes=%d forces=%d forceMs=%.3f",
                    files.size(), writes, bytes, forces, forceNanos / 1e6);
        }
    }
}
