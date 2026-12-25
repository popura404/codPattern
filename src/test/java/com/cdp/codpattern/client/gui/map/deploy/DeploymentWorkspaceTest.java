package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.map.shared.MapSelectionModel;
import com.cdp.codpattern.network.map.MapAdminData;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.cdp.codpattern.verification.MainOnlyVerificationBootstrap;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.*;

public final class DeploymentWorkspaceTest {
    public static void main(String[] args) {
        MainOnlyVerificationBootstrap.install();
        var ftl = RoomId.of("frontline", "Port");
        var tdm = RoomId.of("teamdeathmatch", "Port");
        var modes = List.of(new MapAdminData.ModeRow(ftl.gameType(), "ftl"), new MapAdminData.ModeRow(tdm.gameType(), "tdm"));
        var rows = List.of(new MapAdminData.MapRow(ftl, "ftl", "idle", true, true, ""),
                new MapAdminData.MapRow(tdm, "tdm", "idle", true, true, ""));
        String dimension = "minecraft:overworld";
        var grant = new ToolGrant(UUID.randomUUID(), ToolKind.DEPLOYMENT, ToolSource.KEY, dimension, UUID.randomUUID());
        var requests = new ArrayList<MapAdminRequestPacket>();
        var reads = new ArrayList<RoomId>();
        var now = new AtomicLong();
        var catalog = new MapCatalogController(new MapSelectionModel("deployment"), requests::add, false);
        var model = new DeploymentWorkspace(grant, catalog, (token, room) -> {
            check(grant.equals(token), "grant");
            reads.add(room);
            return (long) reads.size();
        }, now::get);
        model.refresh();
        model.accept(MapAdminResponsePacket.list(requests.get(0), modes, rows, 2, 1, 0));
        check(reads.equals(List.of(ftl)) && requests.size() == 1, "One snapshot without duplicate admin detail");
        model.select(tdm);
        check(!model.receive(1, ftl, null, "stale") && !model.receive(2, ftl, null, "error"), "Late or unrelated reply");
        var one = new DeploymentSnapshot.Point(0, "one", INITIAL, dimension, BlockPos.ZERO, 0, 0);
        var two = new DeploymentSnapshot.Point(0, "two", DYNAMIC_CANDIDATE, dimension, BlockPos.ZERO, 90, 30);
        var data = new DeploymentSnapshot(tdm, "revision", dimension, BlockPos.ZERO, new BlockPos(5, 5, 5),
                List.of("one", "two"), List.of(one, two), "", true);
        check(model.receive(2, tdm, data, "") && model.layer().equals(List.of(one)), "TDM initial");
        model.layer("two", DYNAMIC_CANDIDATE);
        model.selectPoint(one);
        check(model.layer().equals(List.of(two)) && model.selected() == null, "No cross-layer selection");
        model.selectPoint(two);
        check(model.selected().equals(two), "Point selection");
        for (int i = 0; i < 200; i++) model.tick();
        check(reads.size() == 2 && requests.size() == 1, "No idle requests");
        model.mode("frontline");
        var base = new DeploymentSnapshot(ftl, "ftl", dimension, data.first(), data.second(),
                data.teams(), List.of(one), "occupied", true);
        check(model.receive(3, ftl, base, ""), "FTL baseline");
        model.layer("one", DYNAMIC_CANDIDATE);
        check(!model.dynamic() && model.kind() == INITIAL && model.selected() == null, "FTL has no dynamic layer");
        model.select(ftl);
        now.set(15_000);
        model.tick();
        check("timeout".equals(model.error()) && !model.receive(4, ftl, base, ""), "Timeout invalidates read");
        model.refresh();
        model.accept(MapAdminResponsePacket.list(requests.get(1), modes, List.of(), 0, 2, 0));
        check(catalog.selected() == null && catalog.modes().size() == 2 && reads.size() == 4,
                "Empty modes without fallback read");
        System.out.println("PASS deployment workspace: isolated replies, layers, timeout, empty modes and idle traffic");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
