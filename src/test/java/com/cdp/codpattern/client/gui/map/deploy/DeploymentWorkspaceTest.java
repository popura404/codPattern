package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentResult;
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
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.*;

public final class DeploymentWorkspaceTest {
    public static void main(String[] args) throws Exception {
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
        var store = new DraftStore(Files.createTempDirectory("cdp-registration-"), UUID.randomUUID(), "local",
                grant.world(), grant.dimension(), now::get);
        var catalog = new MapCatalogController(new MapSelectionModel("deployment"), requests::add, false);
        var model = new DeploymentWorkspace(grant, catalog, (token, room) -> {
            check(grant.equals(token), "grant");
            reads.add(room);
            return (long) reads.size();
        }, now::get, store, (token, packet, consumer) -> false);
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
        var callbacks = new ArrayList<Consumer<DeploymentResult>>();
        var creation = new DeploymentWorkspace(grant, catalog, (token, id) -> {
            reads.add(id);
            return (long) reads.size();
        }, now::get, store, (token, packet, consumer) -> {
            check(grant.equals(token) && packet.validate().isEmpty(), "valid registration under current grant");
            callbacks.add(consumer);
            return true;
        });
        check(!creation.newMap("unknown") && creation.newMap(ftl.gameType()), "creation capability");
        var draft = creation.creation();
        draft.name("West");
        draft.pick(corner(BlockPos.ZERO));
        draft.pick(corner(new BlockPos(16, 0, 32)));
        creation.register();
        check(callbacks.isEmpty() && creation.issue().equals("zero_y"), "reject same-level selection");
        draft.heights("-20", "42");
        var transitions = new ArrayList<String>();
        creation.transition(true, () -> transitions.add("failed"));
        creation.register();
        creation.stopCreation(true);
        check(creation.writing() && callbacks.size() == 1 && store.hasCreation(ftl.gameType()), "frozen while writing");
        callbacks.get(0).accept(DeploymentResult.fail("create_failed"));
        check(!creation.writing() && creation.creation() == draft && creation.notice().equals("create_failed"),
                "server failure preserves the draft");
        creation.transition(true, () -> transitions.add("unknown"));
        callbacks.get(1).accept(DeploymentResult.fail("unknown_result"));
        creation.transition(false, () -> transitions.add("discard-unknown"));
        creation.stopCreation(true);
        check(creation.creation() == draft && transitions.isEmpty(), "unknown result never discards or releases navigation");
        creation.register();
        check(callbacks.size() == 2 && creation.issue().equals("unknown_result"), "refresh before retry");
        creation.refresh();
        creation.accept(MapAdminResponsePacket.list(requests.get(2), modes, List.of(), 0, 3, 0));
        creation.transition(true, () -> transitions.add("registered"));
        var west = RoomId.of(ftl.gameType(), "West");
        callbacks.get(2).accept(new DeploymentResult(west, "revision", ""));
        check(creation.creation() == null && !store.hasCreation(ftl.gameType()) && west.equals(catalog.selected()),
                "only a matching confirmation clears the draft");
        creation.accept(MapAdminResponsePacket.list(requests.get(3), modes,
                List.of(new MapAdminData.MapRow(west, "ftl", "idle", true, true, "")), 1, 4, 0));
        check(reads.size() == 5 && west.equals(reads.get(4)) && transitions.isEmpty() && creation.writing(),
                "registration waits for its authoritative read");
        check(!creation.receive(4, west, data, "") && transitions.isEmpty(), "old read never releases new navigation");
        check(creation.receive(5, west, new DeploymentSnapshot(west, "revision", dimension, data.first(), data.second(),
                data.teams(), List.of(), "", true), ""), "new map ready");
        check(transitions.equals(List.of("registered")) && !creation.writing(), "only matching confirmation can navigate");
        points(creation, grant, reads);
        creationTransitions(grant, store, modes, rows, data);
        legacy(grant, modes, rows, store, data);
        System.out.println("PASS deployment workspace: isolated replies, layers, timeout, empty modes, idle traffic, creation, points, conflicts, bounds and legacy tools");
    }

    private static void creationTransitions(ToolGrant grant, DraftStore store, List<MapAdminData.ModeRow> modes,
                                            List<MapAdminData.MapRow> rows, DeploymentSnapshot data) {
        var requests = new ArrayList<MapAdminRequestPacket>();
        var reads = new ArrayList<RoomId>();
        var catalog = new MapCatalogController(new MapSelectionModel("deployment"), requests::add, false);
        var next = new ArrayList<String>();
        var replies = new ArrayList<Consumer<DeploymentResult>>();
        var editor = new DeploymentWorkspace(grant, catalog, (token, room) -> {
            reads.add(room);
            return (long) reads.size();
        }, () -> 0L, store, (token, packet, reply) -> replies.add(reply));
        editor.refresh();
        editor.accept(MapAdminResponsePacket.list(requests.get(0), modes, rows, 2, 1, 0));
        editor.mode(data.room().gameType());
        editor.select(data.room());
        check(editor.receive(reads.size(), data.room(), data, ""), "prepared navigation workspace");
        editor.layer("one", INITIAL);
        editor.clear();
        check(editor.dirty(), "point draft before navigation");
        editor.transition(false, () -> next.add("points"));
        check(next.equals(List.of("points")) && !editor.dirty() && editor.snapshot().equals(data),
                "discard restores the current points before navigating");
        check(editor.newMap(data.room().gameType()), "new creation for discard");
        editor.creation().name("Discard me");
        editor.transition(true, () -> next.add("invalid"));
        check(next.size() == 1 && editor.creation().dirty() && replies.isEmpty(), "invalid registration keeps draft");
        editor.transition(false, () -> { next.add("discard"); editor.mode(data.room().gameType()); });
        check(next.equals(List.of("points", "discard")) && editor.creation() == null && editor.loading()
                && !store.hasCreation(data.room().gameType()), "discard then load previously selected mode");
        check(editor.receive(reads.size(), data.room(), data, ""), "after creation discard");
        check(editor.newMap(data.room().gameType()), "new creation for stale navigation");
        var draft = editor.creation();
        draft.name("East");
        draft.pick(corner(BlockPos.ZERO));
        draft.pick(corner(new BlockPos(16, 12, 32)));
        editor.transition(true, () -> next.add("stale"));
        var east = RoomId.of(data.room().gameType(), "East");
        replies.get(0).accept(new DeploymentResult(east, "east-v1", ""));
        editor.accept(MapAdminResponsePacket.list(requests.get(1), modes,
                List.of(new MapAdminData.MapRow(east, "tdm", "idle", true, true, "")), 1, 2, 0));
        check(editor.receive(reads.size(), east, new DeploymentSnapshot(east, "east-v2", data.dimension(),
                data.first(), data.second(), data.teams(), List.of(), "", true), ""), "newer map response");
        check(next.size() == 2 && "stale".equals(editor.notice()) && !editor.writing(),
                "a changed revision must not execute a queued action");
        System.out.println("PASS navigation: failed, unknown, stale and late replies, discards, authoritative registration");
    }

    private static void legacy(ToolGrant grant, List<MapAdminData.ModeRow> modes, List<MapAdminData.MapRow> rows,
                               DraftStore store, DeploymentSnapshot data) {
        var requests = new ArrayList<MapAdminRequestPacket>();
        var reads = new ArrayList<RoomId>();
        var catalog = new MapCatalogController(new MapSelectionModel("legacy"), requests::add, false);
        var editor = new DeploymentWorkspace(grant, catalog, (token, id) -> {
            reads.add(id);
            return (long) reads.size();
        }, System::currentTimeMillis, store, (token, packet, consumer) -> {
            throw new AssertionError("legacy import cannot submit");
        });
        var hit = corner(new BlockPos(1, 1, 1));
        String mode = data.room().gameType();
        editor.legacy(new LegacyDeployment(false, mode, "missing", null, null, "two", INITIAL, hit, 75, ""));
        editor.refresh();
        editor.accept(MapAdminResponsePacket.list(requests.get(0), modes, rows, 2, 1, 0));
        check(reads.isEmpty() && editor.needsLegacyChoice() && editor.notice().equals("legacy_target"),
                "lost map must not default to first");
        editor.legacy(new LegacyDeployment(false, mode, "Port", null, null, "removed", INITIAL, hit, 75, ""));
        editor.refresh();
        editor.accept(MapAdminResponsePacket.list(requests.get(1), modes, rows, 2, 1, 0));
        check(editor.receive(1, data.room(), data, "") && editor.team().isEmpty() && !editor.dirty(),
                "removed team cannot fall back or import");
        editor.legacy(new LegacyDeployment(false, mode, "Port", null, null, "two", DYNAMIC_CANDIDATE, hit, 75, ""));
        editor.refresh();
        editor.accept(MapAdminResponsePacket.list(requests.get(2), modes, rows, 2, 1, 0));
        check(editor.receive(2, data.room(), data, "") && !editor.receive(2, data.room(), data, "")
                && editor.draft().count() == 1 && editor.selected().pos().equals(hit.block().above())
                && editor.selected().yaw() == 75 && editor.kind() == DYNAMIC_CANDIDATE
                && editor.team().equals("two") && editor.notice().equals("legacy_pick"), "one pick, one draft");
        editor.discard(false);
        editor.legacy(new LegacyDeployment(true, mode, "North", hit, null, "", null, null, 0, ""));
        editor.refresh();
        editor.accept(MapAdminResponsePacket.list(requests.get(3), modes, rows, 2, 1, 0));
        check(editor.creation().name().equals("North") && editor.creation().data().first().equals(hit)
                && editor.creation().next() == 2 && reads.size() == 2, "creator imports a partial draft without reading a room");
        check(editor.finishCreation(true), "discard imported draft");
    }

    private static void points(DeploymentWorkspace editor, ToolGrant grant, List<RoomId> reads) {
        var baseline = editor.snapshot();
        check(editor.editable() && editor.place(corner(BlockPos.ZERO)).isEmpty(), "place on first team");
        check(editor.place(corner(BlockPos.ZERO)).equals("duplicate_point"), "duplicate");
        check(editor.rotate(90).isEmpty() && editor.selected().yaw() == 90, "adjust selected point");
        check(editor.move(editor.selected(), corner(new BlockPos(3, 0, 2))).isEmpty(), "move");
        editor.layer("two", INITIAL);
        editor.yaw(120);
        check(editor.place(corner(BlockPos.ZERO)).isEmpty() && editor.selected().yaw() == 120, "independent new yaw");
        editor.clear();
        check(editor.layer().isEmpty(), "clear current team");
        editor.undo();
        check(editor.layer().size() == 1 && editor.draft().summary().size() == 2, "undo across layers");
        var replies = new ArrayList<Consumer<DeploymentResult>>();
        DeploymentWorkspace.Submission submit = (token, data, reply) -> {
            check(token.equals(grant) && data.room().equals(baseline.room()) && data.layers().size() == 2, "one batch");
            replies.add(reply);
            return true;
        };
        editor.save(true, submit);
        editor.save(true, submit);
        editor.refresh();
        check(editor.writing() && replies.size() == 1 && !editor.editable(), "freeze writes and selection");
        replies.get(0).accept(new DeploymentResult(null, "", "save_failed", "two #1"));
        check(editor.dirty() && editor.target().equals("two #1") && !editor.finish(), "failed writes never exit");
        editor.save(false, submit);
        replies.get(1).accept(DeploymentResult.fail("stale"));
        check(editor.loading() && reads.size() == 6, "conflict fetches current map");
        var fresh = new DeploymentSnapshot(baseline.room(), "revision2", baseline.dimension(),
                baseline.first(), baseline.second(), baseline.teams(), List.of(), "", true);
        check(editor.receive(6, fresh.room(), fresh, "") && editor.draft().conflict() && !editor.editable(), "stale draft");
        editor.save(false, submit);
        check(replies.size() == 2 && editor.draft().canReapply(), "no automatic submission");
        editor.reapply();
        check(editor.editable() && editor.dirty() && editor.snapshot().points().size() == 2, "explicit reapply");
        editor.save(false, submit);
        replies.get(2).accept(new DeploymentResult(fresh.room(), "revision3", ""));
        check(!editor.dirty() && editor.loading() && reads.size() == 7 && "saved".equals(editor.notice()), "read back");
        bounds(editor, fresh);
    }

    private static void bounds(DeploymentWorkspace editor, DeploymentSnapshot map) {
        var one = new DeploymentSnapshot.Point(0, "one", INITIAL, map.dimension(), new BlockPos(3, 1, 2), 90, 0);
        var two = new DeploymentSnapshot.Point(0, "two", INITIAL, map.dimension(), new BlockPos(0, 1, 0), 120, 0);
        var data = new DeploymentSnapshot(map.room(), "revision3", map.dimension(), map.first(), map.second(),
                map.teams(), List.of(one, two), "", true);
        check(editor.receive(7, map.room(), data, "") && editor.beginRange() && !editor.editable(), "begin bound changes");
        check(editor.corner() == 0 && editor.range().first().equals(data.first()) && !editor.dirty(), "starts locked and unchanged");
        editor.selection().reset();
        editor.corner(1, corner(new BlockPos(2, 0, 0)));
        check(editor.corner() == 2 && !editor.applyRange() && editor.resizing(), "incomplete selection stays local");
        editor.select(map.room());
        check(editor.receive(8, map.room(), data, "") && editor.resizing() && editor.corner() == 2, "resume partial selection");
        editor.corner(2, corner(data.second()));
        check(editor.excluded() == 1 && editor.snapshot().first().equals(data.first()), "preview without mutating live draft");
        check(editor.applyRange() && editor.excluded() == 1 && editor.snapshot().points().equals(data.points()),
                "applying bounds never crops points");
        editor.save(false, (grant, changes, done) -> { throw new AssertionError("cannot save with excluded points"); });
        check("outside_range".equals(editor.notice()), "explicit save warning");
        editor.undo();
        check(!editor.dirty() && editor.snapshot().first().equals(map.first()), "undo restores the original bounds");
        editor.redo();
        editor.layer("two", INITIAL);
        check(editor.move(two, corner(new BlockPos(4, 0, 3))).isEmpty() && editor.excluded() == 0, "resolve excluded point");
        check(editor.beginRange(), "reopen selection");
        editor.selection().heights("0", "4");
        editor.cancelRange();
        check(!editor.resizing() && editor.snapshot().second().equals(map.second()), "cancel keeps applied changes");
        editor.save(true, (grant, changes, done) -> {
            check(changes.range() != null && changes.range().firstHit() != null && changes.layers().size() == 1
                    && changes.layers().get(0).team().equals("two"), "one mixed submission");
            done.accept(new DeploymentResult(map.room(), "revision4", ""));
            return true;
        });
        check(editor.finish() && !editor.dirty(), "confirmed mixed save and exit");
    }

    private static Hit corner(BlockPos position) {
        return new Hit(position.getCenter().add(0, 2, 0), new Vec3(0, -1, 0), position, Direction.UP, "");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
