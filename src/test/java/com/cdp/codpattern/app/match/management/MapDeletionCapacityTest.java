package com.cdp.codpattern.app.match.management;

import com.cdp.codpattern.app.match.management.MapDeletionCoordinator.Operation;
import com.cdp.codpattern.app.match.management.MapDeletionCoordinator.Stage;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;

/** Standalone ledger checks. All files belong to this fixture, never a server or a save. */
public final class MapDeletionCapacityTest {
    private static final long NOW = 2_000_000_000_000L;
    private static final long WEEK = MapDeletionRecords.RETENTION_MS;

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("cdp-deletion-capacity-");
        try {
            historyAndReplay(root.resolve("history"));
            limits(root.resolve("limits"));
            expiryAndRestart(root.resolve("expiry"));
            changedFilesAndRotation(root.resolve("changed"));
            System.out.println("MapDeletionCapacityTest passed");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void historyAndReplay(Path path) throws IOException {
        var records = new MapDeletionRecords(path);
        check(!Files.exists(path) && records.capacity(false).active() == 0 && !Files.exists(path), "read-only counters");
        for (int i = 0; i < 128; i++) {
            Operation op = operation(i, i % 2 == 0 ? Stage.DELETED : Stage.CANCELLED);
            records.persist(op);
            records.add(op);
        }
        records = restart(path);
        check(records.active().isEmpty() && records.capacity(false).retained() == 128, "history consumes no active slots");
        records.checkCapacity(NOW);
        var op = operation(128, Stage.PREPARING);
        records.persist(op);
        records.add(op);
        check(records.capacity(false).active() == 1, "129th submission");
        op.stage = Stage.CANCELLED;
        op.completedAt = NOW;
        records.persist(op);
        records.complete(op);
        records = restart(path);
        check(records.capacity(false).retained() == 129 && records.active().isEmpty(), "129 receipts after restart");
        check(records.replay(op.actor, op.session, op.request, op.room(), op.revision, op.generation) == records.get(op.id),
                "duplicate returns original operation");
        check(records.replay(UUID.randomUUID(), op.session, op.request, op.room(), op.revision, op.generation) == null,
                "actor isolation");
        try {
            records.replay(op.actor, op.session, op.request, op.room(), "changed", op.generation);
            throw new AssertionError("changed replay");
        } catch (MapDeletionCoordinator.Stale expected) { }
    }

    private static void limits(Path path) {
        var records = new MapDeletionRecords(path);
        for (int i = 0; i < 128; i++) {
            records.checkCapacity(NOW);
            records.add(operation(i, Stage.FAILED));
        }
        rejected(records, "deletion_active_limit");
        check(records.capacity(true).corrupt() && records.active().size() == 128, "diagnostic leaves pending intact");
        records = new MapDeletionRecords(path);
        for (int i = 1; i < MapDeletionRecords.HISTORY_LIMIT; i++) records.add(operation(i, Stage.DELETED));
        records.checkCapacity(NOW);
        Operation last = operation(0, Stage.DELETING);
        records.add(last);
        rejected(records, "deletion_history_limit");
        last.stage = Stage.DELETED;
        records.complete(last);
        check(records.capacity(false).retained() == MapDeletionRecords.HISTORY_LIMIT, "completion slot reserved");
        rejected(records, "deletion_history_limit");
    }

    private static void expiryAndRestart(Path path) throws IOException {
        var records = new MapDeletionRecords(path);
        Operation pending = operation(1, Stage.WAITING_RECOVERY), uncertain = operation(2, Stage.DELETING);
        Operation done = operation(3, Stage.DELETED), old = operation(4, Stage.CANCELLED);
        pending.created = uncertain.created = done.created = NOW - 2 * WEEK;
        records.persist(pending);
        records.persist(uncertain);
        records.persist(done);
        var legacy = JsonParser.parseString(MapDeletionCoordinator.JSON.toJson(old)).getAsJsonObject();
        legacy.remove("completedAt");
        Files.writeString(path.resolve(old.id + ".json"), legacy.toString());
        Path receipts = Files.createDirectories(path.resolve("receipts"));
        Path committed = Files.writeString(receipts.resolve(done.id + ".json"), "fixture");
        Path interrupted = Files.writeString(receipts.resolve(uncertain.id + ".json"), "fixture");
        records = restart(path);
        check(records.get(uncertain.id).stage == Stage.DELETING && records.get(pending.id).stage == Stage.RECONFIRM_REQUIRED,
                "unresolved/uncertain records retained across restart");
        records.checkCapacity(NOW + WEEK - 1);
        check(records.capacity(false).retained() == 2 && Files.exists(committed), "last millisecond protected");
        records.checkCapacity(NOW + WEEK);
        check(records.get(done.id) == null && records.get(old.id) == null && !Files.exists(committed),
                "completed and legacy receipts expire at seven days");
        check(records.replay(done.actor, done.session, done.request, done.room(), done.revision, done.generation) == null,
                "expired request removed from replay index");
        records = restart(path);
        check(records.active().size() == 2 && Files.exists(interrupted), "never expire an uncertain archive");
    }

    private static void changedFilesAndRotation(Path path) throws IOException {
        var records = new MapDeletionRecords(path);
        for (int i = 0; i < 9; i++) {
            var op = operation(i, Stage.DELETED);
            records.persist(op);
            records.add(op);
            if (i == 8) break;
            var file = path.resolve(op.id + ".json");
            var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            json.addProperty(i == 0 ? "identity" : "unknown", "external edit");
            Files.writeString(file, json.toString());
        }
        records.checkCapacity(NOW + WEEK);
        check(records.capacity(false).retained() == 9, "only eight cleanup attempts, all changed files retained");
        records.checkCapacity(NOW + WEEK);
        check(records.capacity(false).retained() == 8 && restart(path).capacity(false).retained() == 8,
                "failed candidates rotate and do not starve later receipts");
    }

    private static MapDeletionRecords restart(Path path) throws IOException {
        var records = new MapDeletionRecords(path);
        records.load();
        return records;
    }
    private static Operation operation(int i, Stage stage) {
        var op = new Operation();
        op.id = UUID.randomUUID(); op.actor = UUID.randomUUID();
        op.generation = UUID.randomUUID(); op.session = UUID.randomUUID(); op.request = i;
        op.mode = "tdm"; op.name = "test" + i;
        op.revision = "revision"; op.definition = "definition"; op.identity = "identity";
        op.stage = stage; op.created = NOW;
        if (op.terminal()) op.completedAt = NOW;
        return op;
    }
    private static void rejected(MapDeletionRecords records, String reason) {
        try {
            records.checkCapacity(NOW);
            throw new AssertionError("accepted " + reason);
        } catch (MapDeletionCoordinator.CapacityExceeded expected) {
            check(reason.equals(expected.getMessage()), "rejection reason");
        }
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
