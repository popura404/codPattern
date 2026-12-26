package com.cdp.codpattern.client.gui.map.admin;

import com.cdp.codpattern.app.match.management.MapDeletionCoordinator;
import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary;
import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary.Count;
import com.cdp.codpattern.network.map.DeploymentSummaryWire;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapSelectionModel;
import com.cdp.codpattern.network.map.MapAdminData;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation.*;
import static com.cdp.codpattern.network.map.MapAdminResponsePacket.Code.*;

public final class MapAdminControllerTest {
    public static void main(String[] args) {
        var out = new ArrayDeque<MapAdminRequestPacket>();
        var time = new AtomicLong(2000);
        var admin = new MapAdminController(new MapSelectionModel("server/player"), out::add, time::get);
        var id = RoomId.of("frontline", "north");
        var generation = UUID.randomUUID();
        var row = new MapAdminData.MapRow(id, "ftl", "idle", true, true, "");
        var detail = new MapAdminData.DetailRow(row, "minecraft:overworld", "idle", BlockPos.ZERO,
                new BlockPos(2, 2, 2), 3, 3, 3, Optional.empty(), true, generation, "r1");
        summaries(detail);
        admin.refresh();
        admin.accept(MapAdminResponsePacket.list(out.remove(), List.of(new MapAdminData.ModeRow("frontline", "ftl")),
                List.of(row), 1, 1, 0));
        admin.accept(MapAdminResponsePacket.detail(out.remove(), detail));
        for (int i = 0; i < 400; i++) admin.tick();
        check(out.isEmpty() && admin.ready());
        admin.editName("south");
        admin.rename();
        var rename = out.remove();
        check(rename.operation() == RENAME && rename.room().equals(id) && rename.expectedRevision().equals("r1"));
        admin.accept(MapAdminResponsePacket.status(rename, STALE, "STALE"));
        check(admin.name().equals("south"));
        admin.accept(MapAdminResponsePacket.list(out.remove(), List.of(new MapAdminData.ModeRow("frontline", "ftl")),
                List.of(row), 1, 1, 0));
        admin.accept(MapAdminResponsePacket.detail(out.remove(), detail));
        check(admin.dirtyName());
        admin.discardName();
        check(admin.prepare(DELETE));
        admin.confirm(false);
        check(out.isEmpty() && admin.prepare(DELETE));
        admin.confirm(true);
        var delete = out.remove();
        check(delete.operation() == DELETE && generation.equals(delete.generation()));
        time.addAndGet(15_001);
        admin.tick();
        check(out.remove().equals(delete));
        var view = new MapDeletionCoordinator.View(UUID.randomUUID(), id, MapDeletionCoordinator.Stage.WAITING_RECOVERY,
                "", 2, 0, 1, 1, 0);
        admin.accept(MapAdminResponsePacket.status(delete, OK, "WAITING_RECOVERY").withDeletion(view));
        admin.accept(MapAdminResponsePacket.detail(out.remove(), detail).withDeletion(view));
        for (int i = 0; i < 39; i++) admin.tick();
        check(out.isEmpty());
        admin.tick();
        var poll = out.remove();
        check(poll.operation() == DELETE_STATUS && poll.generation().equals(view.id()));
        for (int i = 0; i < 100; i++) admin.tick();
        check(out.isEmpty());
        admin.accept(MapAdminResponsePacket.status(poll, OK, "NO_DELETION"));
        check(!"CANCELLED".equals(admin.actionResult()));
        var refresh = out.remove();
        if (refresh.operation() == LIST) {
            admin.accept(MapAdminResponsePacket.list(refresh, List.of(new MapAdminData.ModeRow("frontline", "ftl")),
                    List.of(row), 1, 1, 0));
            refresh = out.remove();
        }
        admin.accept(MapAdminResponsePacket.detail(refresh, detail));
        check(admin.prepare(FORCE_END));
        admin.confirm(true);
        var force = out.remove();
        check(force.operation() == FORCE_END && force.generation().equals(generation));
        check(!admin.accept(MapAdminResponsePacket.status(delete, OK, "DELETED")));
        admin.accept(MapAdminResponsePacket.action(force, OK, "PENDING", null, 1, 2, 3));
        admin.accept(MapAdminResponsePacket.list(out.remove(), List.of(new MapAdminData.ModeRow("frontline", "ftl")),
                List.of(row), 1, 1, 0));
        admin.accept(MapAdminResponsePacket.detail(out.remove(), detail));
        check(admin.recovery().offline() == 2 && admin.recovery().entities() == 3);
        for (int i = 0; i < 59; ++i) admin.tick();
        check(out.isEmpty());
        admin.tick();
        var query = out.remove();
        check(query.operation() == END_STATUS && query.generation().equals(generation));
        admin.accept(MapAdminResponsePacket.action(query, OK, "COMPLETED", null, 0, 0, 0));
        check(admin.recovery() == null);
        admin.accept(MapAdminResponsePacket.list(out.remove(), List.of(new MapAdminData.ModeRow("frontline", "ftl")),
                List.of(row), 1, 1, 0));
        admin.accept(MapAdminResponsePacket.detail(out.remove(), detail));
        for (int i = 0; i < 120; ++i) admin.tick();
        check(out.isEmpty());
        System.out.println("PASS map admin confirmation, stale input, replay and task polling");
    }

    private static void summaries(MapAdminData.DetailRow first) {
        var received = new ArrayDeque<BiConsumer<DeploymentSummary, String>>();
        MapDeploymentSummary.Request request = (room, revision, callback) -> received.add(callback);
        var prompts = new AtomicLong();
        var summary = new MapDeploymentSummary();
        var second = new MapAdminData.DetailRow(new MapAdminData.MapRow(RoomId.of("other", "north"),
                "other", "idle", false, false, ""), first.dimensionId(), "idle", first.pos1(), first.pos2(),
                3, 3, 3, Optional.empty(), true, UUID.randomUUID(), "r2");
        var data = new DeploymentSummary(List.of(new Count("entry", "one", 0),
                new Count("entry", "two", 3), new Count("reserve", "shared", 2)), "not_ready");
        var wire = DeploymentSummaryWire.encode(data);
        check(data.equals(DeploymentSummaryWire.decode(wire)));
        reject(() -> DeploymentSummaryWire.decode(Arrays.copyOf(wire, wire.length - 1)));
        reject(() -> DeploymentSummaryWire.decode(Arrays.copyOf(wire, wire.length + 1)));
        reject(() -> DeploymentSummaryWire.encode(new DeploymentSummary(
                List.of(new Count("entry", "one", 0), new Count("entry", "one", 1)), "")));
        reject(() -> DeploymentSummaryWire.encode(new DeploymentSummary(List.of(new Count("entry", "one", 8193)), "")));
        var rows = new ArrayList<Count>();
        for (int i = 0; i < 8192; i++) rows.add(new Count("layer" + i / 128, "項".repeat(125) + (i % 128), 1));
        var maximum = new DeploymentSummary(rows, "");
        check(maximum.equals(DeploymentSummaryWire.decode(DeploymentSummaryWire.encode(maximum))));
        summary.load(first, request, prompts::incrementAndGet);
        summary.load(second, request, prompts::incrementAndGet);
        received.remove().accept(data, "");
        check(prompts.get() == 0 && summary.forDetail(first) == null && summary.forDetail(second).status().equals("loading"));
        received.remove().accept(null, "timeout");
        check(summary.forDetail(second).status().equals("error"));
        summary.load(first, request, prompts::incrementAndGet);
        summary.load(first, request, prompts::incrementAndGet);
        received.remove().accept(null, "stale");
        check(summary.forDetail(first).status().equals("loading"));
        received.remove().accept(data, "");
        check(summary.forDetail(first).equals(data));
        summary.load(first, (room, revision, reply) -> false, prompts::incrementAndGet);
        check(summary.forDetail(first).status().equals("unavailable"));
        summary.load(first, request, prompts::incrementAndGet);
        summary.clear();
        received.remove().accept(data, "");
        check(prompts.get() == 2 && summary.forDetail(first) == null);
        System.out.println("PASS T06 summary counts, 8192 rows, malformed payloads, refresh and stale callbacks");
    }

    private static void reject(Runnable test) {
        try {
            test.run();
            throw new AssertionError("Invalid summary accepted");
        } catch (IllegalArgumentException expected) { }
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
