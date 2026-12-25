package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.verification.MainOnlyVerificationBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.*;

public final class PointDraftTest {
    private static final UUID PLAYER = UUID.randomUUID(), WORLD = UUID.randomUUID();
    private static final String DIM = "minecraft:overworld", A = "red", B = "blue";
    private static final String FTL = "frontline", TDM = "teamdeathmatch";
    private static final AtomicLong NOW = new AtomicLong();

    public static void main(String[] args) throws IOException {
        MainOnlyVerificationBootstrap.install();
        Path sandbox = Files.createTempDirectory("cdp-point-draft-");
        try {
            editing(sandbox.resolve("ftl"));
            dynamic(sandbox.resolve("tdm"));
            conflicts(sandbox.resolve("conflicts"));
            performance(sandbox.resolve("bulk"));
            System.out.println("PASS point drafts: source and pitch, net changes, merge, history, restore and stale targets");
        } finally {
            try (var files = Files.walk(sandbox)) {
                for (var item : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(item);
            }
        }
    }

    private static DraftStore store(Path root) {
        return new DraftStore(root, PLAYER, "test", WORLD, DIM, NOW::get);
    }

    private static DeploymentSnapshot baseline(String mode, String revision, List<Point> points) {
        return new DeploymentSnapshot(RoomId.of(mode, "Port"), revision, DIM, BlockPos.ZERO,
                new BlockPos(100, 20, 100), List.of(A, B), points, "", false);
    }

    private static Hit hit(int x) {
        var p = new BlockPos(x, 3, 2);
        return new Hit(p.getCenter().add(0, 5, 0), new Vec3(0, -1, 0), p, Direction.UP, "");
    }

    private static Point original(int source, String team, int x, float yaw) {
        return new Point(source, team, INITIAL, DIM, hit(x).block().above(), yaw, 43);
    }

    private static void editing(Path root) {
        var start = original(0, A, 9, 12);
        var live = baseline(FTL, "r1", List.of(start));
        var draft = store(root).points(live);
        check(!draft.dirty() && draft.flush() && !Files.exists(root), "no writes on open");
        check(draft.add(A, DYNAMIC_CANDIDATE, hit(1), 0) == null && draft.error().equals("unsupported")
                && !draft.merge() && draft.mergeSummary().isEmpty(), "FTL supports only initial points");
        var wall = new Hit(hit(2).origin(), hit(2).direction(), hit(2).block(), Direction.WEST, "");
        check(draft.add(A, INITIAL, wall, 0) == null && draft.error().equals("top_face"), "wall");
        check(draft.move(start, hit(100)) == null && draft.error().equals("outside_x"), "upper bound");
        check(draft.add(A, INITIAL, hit(9), 12) == null && draft.error().equals("duplicate_point"), "duplicate");
        check(draft.yaw(start, Float.NaN) == null && draft.history().isEmpty(), "invalid angle");
        var rotated = draft.yaw(start, -72);
        check(rotated.pitch() == 43 && draft.count() == 1 && draft.changes().layers().get(0).points().get(0).hit() == null,
                "yaw keeps historical pitch and needs no proof");
        check(draft.move(start, hit(11)) == null, "stale selection");
        var moved = draft.move(rotated, hit(11));
        check(moved.pos().equals(hit(11).block().above()) && draft.count() == 1, "same source changed once");
        check(draft.move(draft.yaw(moved, 12), hit(9)).equals(start) && !draft.dirty(), "restored initial value");
        check(draft.jump(2) && draft.snapshot().points().equals(List.of(moved)) && draft.canRedo(), "history jump");
        var extra = draft.add(A, INITIAL, hit(11), 90);
        check(extra.source() < 0 && extra.pitch() == 0 && !draft.canRedo() && draft.count() == 2, "branch and same-pos yaw");
        check(draft.delete(extra) && draft.count() == 1 && draft.clear(A, INITIAL)
                && draft.changes().layers().get(0).points().isEmpty(), "explicit clear");
        check(draft.undo() && draft.redo() && draft.jump(0) && !draft.dirty() && draft.changes().layers().isEmpty(),
                "baseline after undo");
        check(draft.flush() && !Files.exists(root), "no disk draft for net-zero edits");
    }

    private static void dynamic(Path root) {
        var initial = original(0, A, 5, 0);
        var a = new Point(0, A, DYNAMIC_CANDIDATE, DIM, hit(1).block().above(), 0, 33);
        var b = new Point(0, B, DYNAMIC_CANDIDATE, DIM, hit(2).block().above(), 0, 14);
        var duplicate = new Point(1, B, DYNAMIC_CANDIDATE, DIM, b.pos(), 0, 20);
        var live = baseline(TDM, "r1", List.of(initial, a, b, duplicate));
        var draft = store(root).points(live);
        check(draft.add(A, DYNAMIC_CANDIDATE, hit(2), 90) != null, "new dynamic");
        var before = draft.snapshot();
        check(draft.mergeSummary().size() == 2 && draft.mergeSummary().stream().allMatch(d -> d.after() == 3)
                && draft.snapshot() == before && draft.step() == 1, "preview has no side effects");
        check(draft.merge() && draft.step() == 2 && draft.snapshot().points().size() == 7, "dedupe by dimension, pos and yaw");
        var changes = draft.changes();
        check(changes.layers().size() == 2 && changes.layers().stream().allMatch(l -> l.kind() == DYNAMIC_CANDIDATE),
                "initial layer untouched");
        var blue = changes.layers().stream().filter(l -> l.team().equals(B)).findFirst().orElseThrow();
        check(blue.points().get(0).point().source() < 0 && blue.points().get(0).hit() == null
                && blue.points().get(0).point().pitch() == 33 && blue.points().get(1).hit().equals(hit(2))
                && blue.points().get(2).point().equals(b), "donor proofs and originals");
        check(draft.undo() && draft.snapshot().equals(before) && draft.redo() && !draft.merge(), "atomic merge and idempotence");
        check(draft.flush(), "persist batch");
        var recovered = store(root).points(live);
        check(recovered.restored() && recovered.snapshot().equals(draft.snapshot()) && recovered.changes().equals(changes),
                "all layers and proof rays round trip");
        check(recovered.move(blue.points().get(0).point(), hit(17)).pitch() == 0 && recovered.undo(),
                "moving a shared copy independently produces a new placement");
        check(!store(root).points(baseline(FTL, "r1", List.of(initial))).restored(), "same name, different mode");
        check(recovered.discard() && !recovered.dirty() && recovered.snapshot().equals(live)
                && !store(root).points(live).restored(), "discard only current room");
        var donor = store(root).points(baseline(TDM, "old", List.of(a)));
        check(donor.merge() && donor.flush(), "copy original candidate into empty layer");
        var removed = store(root).points(baseline(TDM, "new", List.of()));
        check(removed.conflict() && !removed.canReapply(), "cannot reapply a copy whose source disappeared");
    }

    private static void conflicts(Path root) {
        var a = original(0, A, 10, 0);
        var b = original(0, B, 20, 0);
        var draft = store(root).points(baseline(FTL, "v1", List.of(a, b)));
        var changed = draft.move(a, hit(12));
        check(draft.flush(), "save old");
        var changedB = original(0, B, 30, 20);
        var v2 = baseline(FTL, "v2", List.of(a, changedB));
        var stale = store(root).points(v2);
        check(stale.conflict() && stale.canReapply() && stale.snapshot().equals(v2) && stale.changes().layers().isEmpty()
                && !stale.clear(A, INITIAL), "never auto-apply stale data");
        check(stale.summary().stream().anyMatch(d -> d.team().equals(B) && d.conflict() && d.changed() == 0),
                "identify independently changed layer");
        check(stale.reapply() && stale.snapshot().points().equals(List.of(changed, changedB))
                && stale.changes().revision().equals("v2") && stale.flush(), "explicit match with unrelated server change");
        var v3 = baseline(FTL, "v3", List.of(original(0, A, 33, 0), changedB));
        var blocked = store(root).points(v3);
        check(blocked.conflict() && !blocked.canReapply() && !blocked.reapply() && blocked.snapshot().equals(v3),
                "same source with new meaning is not reused");
        check(blocked.flush() && store(root).points(v2).restored(), "conflict close keeps earlier draft");
        check(blocked.discard() && !blocked.conflict() && blocked.snapshot().equals(v3), "discard stale content");
    }

    private static void performance(Path root) throws IOException {
        var points = new ArrayList<Point>();
        for (int i = 0; i < 2000; i++) points.add(original(i, A, i % 100, i));
        var live = baseline(TDM, "r1", points);
        var draft = store(root).points(live);
        long start = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            check(draft.add(i % 2 == 0 ? A : B, i % 3 == 0 ? INITIAL : DYNAMIC_CANDIDATE, hit(i), -i - 1) != null, "bulk");
            NOW.addAndGet(20);
            draft.tick();
        }
        long elapsed = System.nanoTime() - start;
        check(draft.count() == 100 && Files.notExists(root), "all changes coalesced");
        NOW.addAndGet(800);
        start = System.nanoTime();
        draft.tick();
        long dispatch = System.nanoTime() - start;
        check(draft.flush(), "wait for background write");
        long write = System.nanoTime() - start;
        long size;
        try (var files = Files.list(root)) {
            var paths = files.toList();
            check(paths.size() == 1, "one draft");
            size = Files.size(paths.get(0));
        }
        check(store(root).points(live).changes().equals(draft.changes()), "bulk round trip");
        System.out.printf("2,000 baseline + 100 edits %.3f ms, enqueue %.3f ms, local draft incl. wait %.3f ms, %d bytes%n",
                elapsed / 1e6, dispatch / 1e6, write / 1e6, size);
        check(draft.undo(), "schedule changes");
        NOW.addAndGet(800);
        draft.tick();
        check(draft.undo() && draft.flush() && store(root).points(live).changes().equals(draft.changes()),
                "edits made during save must survive close");
        check(draft.redo(), "queue redo");
        NOW.addAndGet(800);
        draft.tick();
        check(draft.discard() && !store(root).points(live).restored(), "no late write after discard");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
