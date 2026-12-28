package com.cdp.codpattern.app.match.management;

import com.cdp.codpattern.app.match.deployment.DeploymentSessionService;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.gametest.GameTestHolder;

import java.util.*;

/** Optional isolated Forge server probe. Real registered rooms, no persisted map files created.
 * One page request per tick. Excludes registration, initial refresh and cleanup from tick samples. */
@Mod.EventBusSubscriber(modid = "codpattern")
@GameTestHolder("codpattern")
public final class MapCatalogPerformanceGameTests {
    private static final boolean ENABLED = Boolean.getBoolean("codpattern.qa.catalog");
    private static final int[] SIZES = {32, 33, 256, 1024};
    private static final int SAMPLES = 64;
    private static long start, lastTick;

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void start(TickEvent.ServerTickEvent event) {
        if (ENABLED && event.phase == TickEvent.Phase.START) start = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void end(TickEvent.ServerTickEvent event) {
        if (ENABLED && event.phase == TickEvent.Phase.END) lastTick = System.nanoTime() - start;
    }

    @GameTestGenerator
    public static List<TestFunction> generate() {
        if (!ENABLED) return List.of();
        return List.of(new TestFunction("catalog_performance", "catalog_page_ticks", "codpattern:empty",
                1600, 0L, true, helper -> helper.onEachTick(new MapCatalogPerformanceGameTests(helper)::sample)));
    }

    private final GameTestHelper helper;
    private final FPSMCore core = FPSMCore.getInstance();
    private final List<CodTdmMap> maps = new ArrayList<>();
    private final String prefix = "bench-" + UUID.randomUUID().toString().substring(0, 8) + "-";
    private final UUID session = UUID.randomUUID();
    private final long[] tickTimes = new long[SAMPLES], pageTimes = new long[SAMPLES];
    private ServerPlayer viewer;
    private int scenario, count, requests, offset, fingerprint, existing;
    private boolean warmup = true, collecting;
    private long summaries;

    private MapCatalogPerformanceGameTests(GameTestHelper helper) {
        this.helper = helper;
        open();
        existing = MapManagementService.listWithErrors(viewer.server,
                mode -> DeploymentSessionService.visible(viewer, mode)).maps().size();
        helper.assertTrue(existing <= SIZES[0], "catalog measurement requires an isolated test world");
    }

    private void open() {
        if (viewer != null) DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(viewer));
        viewer = MapToolGameTests.player(helper, true, new ArrayList<>());
        DeploymentSessionService.receive(viewer, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                1, ToolKind.MANAGEMENT, ToolSource.KEY, null));
        requests = 0;
    }

    private void sample() {
        try {
            if (collecting) {
                collecting = false;
                helper.assertTrue(lastTick > 0, "missing Forge tick events");
                tickTimes[count++] = lastTick;
                if (count == SAMPLES) {
                    report();
                    if (++scenario == SIZES.length) {
                        cleanup();
                        helper.succeed();
                        return;
                    }
                    count = 0;
                    warmup = true;
                }
            }
            int size = SIZES[scenario];
            if (maps.size() + existing < size) {
                for (int i = 0; i < 32 && maps.size() + existing < size; i++) {
                    var map = new CodTdmMap(helper.getLevel(), prefix + maps.size(),
                            new AreaData(BlockPos.ZERO, new BlockPos(4, 4, 4)));
                    maps.add(map);
                    core.registerMap("frontline", map);
                }
                return;
            }
            // Accelerated GameTest ticks can hit the wall-clock rate limit. Start a fresh
            // authorized viewer only between complete refreshes, never midway through one.
            int pages = (size + 31) / 32;
            if (offset == 0 && requests + pages > 32) open();
            long before = MapManagementService.summaryCalls();
            long began = System.nanoTime();
            var reply = MapAdminRequestPacket.list(session, ++requests, offset, fingerprint).process(viewer);
            long elapsed = System.nanoTime() - began;
            long calls = MapManagementService.summaryCalls() - before;
            helper.assertTrue(reply.code() == MapAdminResponsePacket.Code.OK && reply.total() == size
                    && reply.maps().size() == Math.min(32, size - offset), "catalog size/code: " + reply.total() + "/" + reply.code());
            helper.assertTrue(calls == (offset == 0 ? size : 0), "unexpected summaries: " + calls + " offset=" + offset);
            if (!warmup) {
                pageTimes[count] = elapsed;
                summaries += calls;
                collecting = true;
            }
            fingerprint = reply.fingerprint();
            offset += reply.maps().size();
            if (offset == size) {
                offset = fingerprint = 0;
                warmup = false;
            }
        } catch (RuntimeException | Error failure) {
            cleanup();
            throw failure;
        }
    }

    private void report() {
        int size = SIZES[scenario], pages = (size + 31) / 32;
        int p95 = (int) Math.ceil(SAMPLES * .95) - 1;
        Arrays.sort(tickTimes);
        Arrays.sort(pageTimes);
        helper.assertTrue(summaries == (long) size * (SAMPLES / pages), "summary count per refresh");
        System.out.printf(Locale.ROOT, "CDP-QA catalog maps=%d pages=%d summariesPerRefresh=%d refreshes=%d ticks=%d "
                        + "tickP95Ms=%.3f tickMaxMs=%.3f pageP95Ms=%.3f pageMaxMs=%.3f%n",
                size, pages, summaries / (SAMPLES / pages), SAMPLES / pages, SAMPLES,
                tickTimes[p95] / 1e6, tickTimes[SAMPLES - 1] / 1e6, pageTimes[p95] / 1e6, pageTimes[SAMPLES - 1] / 1e6);
        summaries = 0;
    }

    private void cleanup() {
        DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(viewer));
        for (var map : maps) {
            core.unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
        }
        maps.clear();
    }
}
