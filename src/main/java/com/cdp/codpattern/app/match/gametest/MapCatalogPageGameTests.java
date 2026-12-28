package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.deployment.DeploymentSessionService;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.ModeMapPersistenceRegistry;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket.Code;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class MapCatalogPageGameTests {
    @GameTest(template = "empty", batch = "catalog_pagination", timeoutTicks = 200)
    public static void scopedPagesAndLiveWriteChecks(GameTestHelper helper) {
        var core = FPSMCore.getInstance();
        var admin = MapToolGameTests.managementAdmin(helper);
        var other = MapToolGameTests.managementAdmin(helper);
        var session = UUID.randomUUID();
        var maps = new ArrayList<CodTdmMap>();
        String prefix = "page-" + UUID.randomUUID().toString().substring(0, 8);
        var room = RoomId.of("frontline", prefix + "-0");
        var renamed = RoomId.of("frontline", prefix + "-new");
        try {
            for (int i = 0; i < 33; i++) {
                var map = new CodTdmMap(helper.getLevel(), prefix + "-" + i,
                        new AreaData(BlockPos.ZERO, new BlockPos(4, 4, 4)));
                maps.add(map);
                core.registerMap("frontline", map);
            }
            var first = maps.get(0);
            ModeMapPersistenceRegistry.find("frontline").orElseThrow().save(first, core.getFPSMDataManager());
            var next = begin(helper, admin, session, 1);
            empty(helper, next.process(other), Code.STALE, "different administrator");
            empty(helper, MapAdminRequestPacket.list(UUID.randomUUID(), 3, 32, next.expectedFingerprint())
                    .process(admin), Code.STALE, "different correlation");
            CodTdmRoomManager.getInstance().markRoomListDirty();
            helper.assertTrue(!next.process(admin).maps().isEmpty(), "ordinary lobby changes preserve pagination");
            DeploymentSessionService.receive(admin, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                    1, ToolKind.MANAGEMENT, ToolSource.KEY, null));
            empty(helper, next.process(admin), Code.STALE, "replacement grant with same client correlation");
            next = begin(helper, admin, session, 4);
            MapToolGameTests.logout(admin);
            empty(helper, next.process(admin), Code.DENIED, "revoked grant");
            DeploymentSessionService.receive(admin, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                    1, ToolKind.MANAGEMENT, ToolSource.KEY, null));

            next = begin(helper, admin, session, 6);
            String revision = MapManagementService.revision(admin.server, room);
            first.getSpectatorTeam().join(other);
            try {
                var occupied = MapAdminRequestPacket.rename(session, 8, room, revision, renamed.mapName()).process(admin);
                helper.assertTrue("IN_USE".equals(occupied.result()) && core.isRegistered(first),
                        "live occupancy must supersede an idle snapshot: " + occupied.result());
            } finally {
                first.getSpectatorTeam().leave(other);
            }
            var rename = MapAdminRequestPacket.rename(session, 9, room, revision, renamed.mapName()).process(admin);
            helper.assertTrue("RENAMED".equals(rename.result()), "rename invalidation setup: " + rename.result());
            empty(helper, next.process(admin), Code.STALE, "rename");

            next = begin(helper, admin, session, 10);
            var generation = RoomTerminationService.get(admin.server).generation(renamed);
            String current = MapManagementService.revision(admin.server, renamed);
            empty(helper, MapAdminRequestPacket.delete(session, 12, renamed, revision, generation)
                    .process(admin), Code.STALE, "old revision");
            empty(helper, MapAdminRequestPacket.delete(session, 13, renamed, current, UUID.randomUUID())
                    .process(admin), Code.STALE, "wrong generation");
            var delete = MapAdminRequestPacket.delete(session, 14, renamed, current, generation).process(admin);
            helper.assertTrue("DELETED".equals(delete.result()), "delete invalidation setup: " + delete.result());
            empty(helper, next.process(admin), Code.STALE, "delete");
            helper.succeed();
        } finally {
            MapToolGameTests.logout(admin);
            MapToolGameTests.logout(other);
            core.getMapByTypeWithName("frontline", renamed.mapName()).ifPresent(map -> {
                core.unregisterMap(map);
                map.getMapTeams().retireCreatedScoreboardTeams();
            });
            for (var map : maps) {
                core.unregisterMap(map);
                map.getMapTeams().retireCreatedScoreboardTeams();
            }
        }
    }

    private static MapAdminRequestPacket begin(GameTestHelper helper, ServerPlayer admin, UUID session, int request) {
        var page = MapAdminRequestPacket.list(session, request, 0, 0).process(admin);
        helper.assertTrue(page.maps().size() == 32 && page.total() >= 33, "expected a paged catalog: " + page.code());
        return MapAdminRequestPacket.list(session, request + 1, 32, page.fingerprint());
    }

    private static void empty(GameTestHelper helper, MapAdminResponsePacket page, Code code, String reason) {
        helper.assertTrue(page.code() == code && page.maps().isEmpty() && page.modes().isEmpty()
                && page.total() == 0 && page.detail() == null && page.deletion() == null, reason + ": " + page.code());
    }
}
