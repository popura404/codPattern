package com.cdp.codpattern.config.storage;

import com.google.gson.JsonObject;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Real temporary files; no Minecraft server or user saves are touched. */
public final class MapStorageMigrationCompatTest {
    private static int checks;
    private record Fixture(Path base, MapStoragePaths paths, MapStorageMigration migration) {}
    public static void main(String[] args) throws Exception {
        testReadOnlyAndMove();
        testCopiedSave();
        testLegacyArchiveCopy();
        testReversibleArchiveMetadata();
        testConflict();
        testInterruptedResume();
        testRestartBeforeConfirm();
        testInterruptedCleanup();
        testDeletedMapDoesNotReturn();
        testRulesAndAddonIsolation();
        testMissingRulesAndCollision();
        testCorruptJournal();
        testMarkerFailure();
        testSourceChanged();
        testCommittedTargetRemoved();
        testSafeNames();
        testCommonRules();
        testOtherSaveClaims();
        testGlobalDataIgnored();
        testAutomaticReminders();
        testSymlinks();
        System.out.println("PASS map storage filesystem suite (" + checks + " assertions)");
    }
    private static Fixture fixture() throws Exception {
        Path base = Files.createTempDirectory("codpattern-storage-");
        MapStoragePaths paths = new MapStoragePaths(base.resolve("save"), base.resolve("game"));
        MapStorageMigration migration = engine(paths, false);
        return new Fixture(base, paths, migration);
    }
    private static MapStorageMigration engine(MapStoragePaths paths, boolean addon) {
        MapStorageMigration migration = new MapStorageMigration(paths, "World");
        migration.register(new MapStorageRegistration("frontline", "codpattern", "builtin/frontline", List.of("frontline", "cdptdm"), MapStorageMigrationCompatTest::validate, null));
        if (addon) migration.register(new MapStorageRegistration("zombies", "test-addon", "zombies", List.of("zombies"), MapStorageMigrationCompatTest::validate,
                new MapStorageRegistration.LegacyRules("serverconfig/codpattern/zombies_rules", name -> name.replace(':', '_'), root -> {
                    if (!Files.isRegularFile(root.resolve("room.json"))) throw new IllegalStateException("Missing room.json");
                })));
        return migration;
    }
    private static void validate(JsonObject json) {
        if (!json.has("mapName") || !json.has("levelName")) throw new IllegalArgumentException("Invalid map");
    }
    private static Path oldMap(Fixture f, String mode, String file, String name) throws Exception {
        Path source = f.paths.legacy().resolve("World/" + mode + "/" + file + ".json");
        write(source, "{\"mapName\":\"" + name + "\",\"levelName\":\"minecraft:overworld\"}");
        return source;
    }
    private static void write(Path file, String text) throws Exception { Files.createDirectories(file.getParent()); Files.writeString(file, text); }
    private static MapStorageMigration.Result execute(MapStorageMigration engine) { return engine.execute(engine.inspect(), Map.of("codpattern", "test"), () -> false); }
    private static void require(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }

    private static void testReversibleArchiveMetadata() throws Exception {
        Fixture f = fixture();
        oldMap(f, "frontline", "archive", "archive");
        require(execute(f.migration).failed() == 0, "prepare existing migration metadata");
        Path source = f.paths.map("builtin/frontline", "archive");
        write(source.resolve("rules/custom.json"), "custom rules");
        String key = "frontline/" + MapStoragePaths.mapDirectory("archive");
        var marker = com.google.gson.JsonParser.parseString(Files.readString(f.migration.markerPath())).getAsJsonObject();
        marker.addProperty("unrelated", "preserve me");
        marker.getAsJsonObject("units").remove(key);
        Files.writeString(f.migration.markerPath(), marker.toString());
        var receipt = f.migration.prepareArchive("frontline", "archive");
        f.migration.archive(receipt);
        require(!Files.exists(source) && Files.readString(Path.of(receipt.target()).resolve("rules/custom.json")).equals("custom rules"),
                "reversible archive includes nested rules");
        MapStorageMigration restarted = engine(f.paths, false);
        restarted.restoreArchive(receipt);
        require(Files.isRegularFile(source.resolve("map.json")), "receipt restores files after reload");
        var restoredMarker = com.google.gson.JsonParser.parseString(Files.readString(restarted.markerPath())).getAsJsonObject();
        require(restoredMarker.equals(marker), "restore exact previous marker entry absence and unrelated metadata");
        var restoredJournal = com.google.gson.JsonParser.parseString(Files.readString(restarted.journalPath())).getAsJsonObject();
        require(restoredJournal.getAsJsonObject("units").getAsJsonObject(key).get("state").getAsString().equals("COMPLETE"),
                "restore prior journal state independently of marker state");
        restarted.restoreArchive(receipt);
        require(Files.exists(source), "receipt compensation is idempotent");
        Fixture fresh = fixture();
        Path freshSource = fresh.paths.map("builtin/frontline", "fresh");
        write(freshSource.resolve("map.json"), "{\"mapName\":\"fresh\",\"levelName\":\"minecraft:overworld\"}");
        var freshReceipt = fresh.migration.prepareArchive("frontline", "fresh");
        fresh.migration.archive(freshReceipt);
        fresh.migration.restoreArchive(freshReceipt);
        var freshJournal = com.google.gson.JsonParser.parseString(Files.readString(fresh.migration.journalPath())).getAsJsonObject();
        require(freshJournal.getAsJsonObject("units").size() == 0 && !Files.exists(fresh.migration.markerPath()),
                "compensation preserves prior journal entry and marker absence");
    }

    private static void testReadOnlyAndMove() throws Exception {
        Fixture f = fixture();
        Path source = oldMap(f, "frontline", "Arena", "Arena");
        String bytes = Files.readString(source);
        require(f.migration.detect().pending(), "detect legacy map");
        require(f.migration.inspect().units().size() == 1, "one map unit");
        require(!Files.exists(f.paths.root()), "detection and check must not write");
        var result = execute(f.migration);
        Path target = f.paths.map("builtin/frontline", "Arena").resolve("map.json");
        require(result.completed() == 1 && result.failed() == 0 && result.markerWritten(), result.toString());
        require(Files.readString(target).equals(bytes), "JSON bytes unchanged");
        require(!Files.exists(source), "successful source moved");
        require(Files.exists(f.migration.markerPath()), "old-root marker exists");
        require(!f.migration.detect().pending() && !f.migration.detect().uncertain(), "empty old roots and marker do not warn");
        require(f.migration.inspect().units().isEmpty(), "repeated command is no-op");
        var restarted = engine(f.paths, false);
        require(!restarted.blocksMap("frontline", "Arena") && restarted.inspect().problems().isEmpty(),
                "same-path migration restart remains usable");
        var moved = new MapStoragePaths(f.base.resolve("copy"), f.base.resolve("game"));
        Path copy = moved.metadata().resolve("migration.json");
        Files.createDirectories(copy.getParent());
        Files.copy(f.migration.journalPath(), copy);
        var relocated = engine(moved, false);
        require(relocated.blocksMap("frontline", "Arena") && relocated.commonRulesPending()
                        && relocated.inspect().problems().stream().anyMatch(p -> p.contains("relocated migration journal")),
                "copying migration metadata cannot rebind it to another world");
        require(Files.mismatch(f.migration.journalPath(), copy) == -1 && Files.readString(target).equals(bytes),
                "relocation protection leaves both journals and source world intact");
    }
    private static MapStoragePaths copySave(Fixture f) throws Exception {
        var copy = new MapStoragePaths(f.base.resolve("copy"), f.base.resolve("game"));
        try (var entries = Files.walk(f.paths.world())) {
            for (Path item : entries.toList()) Files.copy(item, copy.world().resolve(f.paths.world().relativize(item)));
        }
        return copy;
    }
    private static void testCopiedSave() throws Exception {
        Fixture f = fixture();
        oldMap(f, "frontline", "Arena", "Arena");
        require(execute(f.migration).completed() == 1, "migrate copy fixture");
        Path original = f.paths.map("builtin/frontline", "Arena").resolve("map.json");
        String marker = Files.readString(f.migration.markerPath());
        String journal = Files.readString(f.migration.journalPath());
        var paths = copySave(f);
        Path manifest = paths.metadata().resolve("migration.json");
        Path map = paths.map("builtin/frontline", "Arena").resolve("map.json");
        var json = com.google.gson.JsonParser.parseString(journal).getAsJsonObject();
        String key = "frontline/" + MapStoragePaths.mapDirectory("Arena");
        var unit = json.getAsJsonObject("units").getAsJsonObject(key);
        json.addProperty("futureRoot", "kept");
        unit.addProperty("futureUnit", 42);
        unit.getAsJsonArray("files").get(0).getAsJsonObject().addProperty("futureEntry", true);
        write(manifest, json.toString());
        write(map, "{\"mapName\":\"Arena\",\"levelName\":\"minecraft:overworld\",\"edited\":true}");
        var moved = engine(paths, false);
        require(!moved.blocksMap("frontline", "Arena") && !moved.detect().uncertain()
                && moved.inspect().problems().isEmpty(), "complete world copy survives later edits");
        require(Files.readString(manifest).equals(json.toString()) && Files.notExists(moved.markerPath()), "copy inspection is read only");
        for (String record : List.of("management/job.json", "deployment/job.pending", "deployment-v2/creation/job.pending",
                "deployment-v2/transactions/job.pending", "deletions/job.json")) {
            Path pending = paths.metadata().resolve(record);
            write(pending, "{\"stage\":\"DELETING\"}");
            require(engine(paths, false).blocksMap("frontline", "Arena"), "do not relocate pending " + record);
            Files.delete(pending);
        }
        for (String state : List.of("PREPARED", "COMMITTED", "INCOMPLETE")) {
            unit.addProperty("state", state);
            write(manifest, json.toString());
            require(engine(paths, false).blocksMap("frontline", "Arena"), "cannot transfer cleanup rights for " + state);
        }
        unit.addProperty("state", "COMPLETE");
        write(manifest, json.toString());
        write(moved.markerPath(), marker);
        require(engine(paths, false).blocksMap("frontline", "Arena"), "existing destination marker prevents takeover");
        Files.delete(moved.markerPath());
        Path id = paths.world().resolve("data/codpattern/map-storage-id");
        String identity = Files.readString(id);
        write(id, UUID.randomUUID().toString());
        require(engine(paths, false).blocksMap("frontline", "Arena"), "mismatched world identity");
        write(id, identity);
        moved = engine(paths, false);
        var receipt = moved.prepareArchive("frontline", "Arena");
        moved.archive(receipt);
        var after = engine(paths, false);
        require(!after.blocksMap("frontline", "Arena") && !after.detect().uncertain(), "local archive reopens after rebinding");
        after.restoreArchive(receipt);
        var saved = com.google.gson.JsonParser.parseString(Files.readString(manifest)).getAsJsonObject();
        var savedUnit = saved.getAsJsonObject("units").getAsJsonObject(key);
        var file = savedUnit.getAsJsonArray("files").get(0).getAsJsonObject();
        require(saved.get("world").getAsString().equals(paths.world().toString()) && file.get("target").getAsString().equals(map.toString())
                && Files.isRegularFile(map), "receipt restores only into the local save");
        require(saved.has("futureRoot") && savedUnit.has("futureUnit") && file.has("futureEntry"), "unknown journal fields survive rebinding");
        require(Files.readString(f.migration.markerPath()).equals(marker) && Files.readString(f.migration.journalPath()).equals(journal)
                && Files.isRegularFile(original) && Files.notExists(after.markerPath()), "source world and legacy marker unchanged");
        json.remove("saveId");
        write(manifest, json.toString());
        Files.delete(id);
        require(engine(paths, false).blocksMap("frontline", "Arena"), "unbound legacy copy must match manifest digests");
        Files.copy(original, map, StandardCopyOption.REPLACE_EXISTING);
        require(!engine(paths, false).blocksMap("frontline", "Arena"), "verified legacy manifest without storage ID");
    }
    private static void testLegacyArchiveCopy() throws Exception {
        Fixture f = fixture();
        Path source = f.paths.map("builtin/frontline", "Old");
        write(source.resolve("map.json"), "{\"mapName\":\"Old\",\"levelName\":\"minecraft:overworld\"}");
        var receipt = f.migration.prepareArchive("frontline", "Old");
        f.migration.archive(receipt);
        var paths = copySave(f);
        var file = paths.metadata().resolve("migration.json");
        var journal = com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        journal.remove("saveId");
        Files.delete(paths.world().resolve("data/codpattern/map-storage-id"));
        write(file, journal.toString());
        var copy = engine(paths, false);
        require(!copy.blocksMap("frontline", "New") && !copy.commonRulesPending(), "legacy deletion archive opens at copied path");
        var original = Path.of(receipt.target()).resolve("map.json");
        var archived = paths.world().resolve(f.paths.world().relativize(original));
        write(archived, "{\"mapName\":\"Wrong\"}");
        require(engine(paths, false).blocksMap("frontline", "New"), "mismatched archive rejected");
        Files.delete(archived);
        Files.createSymbolicLink(archived, original);
        require(engine(paths, false).blocksMap("frontline", "New") && Files.isRegularFile(original), "cannot read through a copied link");
        Files.delete(archived);
        require(engine(paths, false).blocksMap("frontline", "New"), "missing archive cannot prove a legacy copy");
    }
    private static void testConflict() throws Exception {
        Fixture f = fixture(); Path source = oldMap(f, "frontline", "arena", "arena");
        Path target = f.paths.map("builtin/frontline", "arena").resolve("map.json");
        write(target, "{\"mapName\":\"arena\",\"levelName\":\"other\"}");
        String before = Files.readString(target);
        var plan = f.migration.inspect();
        require(plan.units().isEmpty() && !plan.problems().isEmpty(), "conflict blocks unit");
        execute(f.migration);
        require(Files.exists(source) && Files.readString(target).equals(before), "no overwrite or source removal on conflict");
    }
    private static void testAutomaticReminders() throws Exception {
        Fixture f = fixture();
        oldMap(f, "frontline", "arena", "arena");
        var pending = f.migration.detect();
        require(f.migration.shouldNotifyAutomatically(pending), "unmarked legacy map should remind");
        require(!Files.exists(f.paths.root()), "reminder policy must not write storage metadata");
        require(!f.migration.shouldNotifyAutomatically(new MapStorageMigration.Detection(false, true, "Detection pending")),
                "initial detection should remain silent");
        require(!f.migration.shouldNotifyAutomatically(new MapStorageMigration.Detection(true, true, "Uncertain")),
                "uncertain detection should remain silent even when pending");
        require(!f.migration.shouldNotifyAutomatically(new MapStorageMigration.Detection(false, false, "No pending legacy data")),
                "completed detection without pending data should remain silent");

        var other = engine(new MapStoragePaths(f.base.resolve("other-save"), f.base.resolve("game")), false);
        write(other.markerPath(), "not json");
        require(f.migration.shouldNotifyAutomatically(pending), "another save's marker must not suppress reminders");
        Files.delete(other.markerPath());
        write(f.migration.markerPath(), "not json");
        require(!f.migration.shouldNotifyAutomatically(pending), "dirty mirror suppresses a cached pending reminder");
        require(Files.readString(f.migration.markerPath()).equals("not json"), "reminder policy leaves dirty marker untouched");
        Files.delete(f.migration.markerPath());
        Files.createSymbolicLink(f.migration.markerPath(), f.base.resolve("missing-marker-target"));
        require(!f.migration.shouldNotifyAutomatically(pending), "dangling marker symlink still counts as a marker");
        Files.delete(f.migration.markerPath());
        write(f.migration.journalPath(), "not json");
        require(!f.migration.shouldNotifyAutomatically(pending), "dirty journal suppresses a cached pending reminder");
        Files.delete(f.migration.journalPath());
        require(execute(f.migration).completed() == 1, "prepare completed migration for reminder check");
        oldMap(f, "frontline", "leftover", "leftover");
        MapStorageMigration restarted = engine(f.paths, false);
        var leftover = restarted.detect();
        require(leftover.pending() && !restarted.shouldNotifyAutomatically(leftover), "completed migration suppresses reminders for remaining legacy data");
        require(restarted.inspect().units().size() == 1, "remaining legacy data stays available for manual migration");

        Fixture rules = fixture();
        write(rules.paths.oldCommonRules(), "{\"scoreLimit\":123}");
        var rulesPending = rules.migration.detect();
        require(rulesPending.pending() && !Files.exists(rules.paths.legacy()), "legacy rules can exist without fpsmatch");
        require(!rules.migration.shouldNotifyAutomatically(rulesPending), "missing fpsmatch suppresses reminders");
        require(rules.migration.commonRulesPending() && rules.migration.inspect().units().size() == 1,
                "silent reminders preserve rule protection and manual inspection");
    }
    private static void testInterruptedResume() throws Exception {
        Fixture f = fixture(); Path source = oldMap(f, "frontline", "arena", "arena");
        AtomicInteger checkpoints = new AtomicInteger();
        var result = f.migration.execute(f.migration.inspect(), Map.of(), () -> checkpoints.incrementAndGet() >= 3);
        require(result.failed() > 0 && Files.exists(source), "interrupted source retained");
        MapStorageMigration restarted = engine(f.paths, false);
        require(restarted.blocksMap("frontline", "arena"), "partial target must not load on restart");
        require(!restarted.shouldNotifyAutomatically(restarted.detect()), "recorded interrupted migration should not remind");
        require(Files.exists(source), "restart does not resume");
        var resumed = execute(restarted);
        require(resumed.completed() == 1 && resumed.failed() == 0, "explicit resume completes: " + resumed);
    }
    private static void testInterruptedCleanup() throws Exception {
        Fixture f = fixture(); oldMap(f, "zombies", "arena", "arena");
        Path rules = f.paths.world().resolve("serverconfig/codpattern/zombies_rules/arena");
        write(rules.resolve("room.json"), "{}");
        MapStorageMigration addon = engine(f.paths, true);
        AtomicInteger count = new AtomicInteger();
        addon.execute(addon.inspect(), Map.of(), () -> count.incrementAndGet() >= 7);
        MapStorageMigration restarted = engine(f.paths, true);
        require(restarted.detect().pending(), "partial source cleanup remains pending");
        var result = execute(restarted);
        require(result.failed() == 0 && result.completed() == 1, "cleanup resumes despite missing original map JSON: " + result);
    }
    private static void testRestartBeforeConfirm() throws Exception {
        Fixture f = fixture(); Path old = oldMap(f, "frontline", "arena", "arena");
        MapStorageMigration fresh = engine(f.paths, false);
        fresh.detect(); fresh.inspect();
        require(Files.exists(old) && !Files.exists(f.paths.root()), "restart and check are read-only");
    }
    private static void testDeletedMapDoesNotReturn() throws Exception {
        Fixture f = fixture(); Path old = oldMap(f, "frontline", "arena", "arena");
        String data = Files.readString(old); execute(f.migration);
        f.migration.archive("frontline", "arena");
        require(!Files.exists(f.paths.map("builtin/frontline", "arena")), "archive entire map directory");
        require(!f.migration.detect().pending(), "deleted map not reported as unfinished migration");
        require(!f.migration.blocksMap("frontline", "arena"), "new map of same name allowed after archive");
        write(old, data);
        var plan = engine(f.paths, false).inspect();
        require(plan.units().isEmpty() && !plan.problems().isEmpty(), "old files cannot resurrect deleted map");
    }
    private static void testRulesAndAddonIsolation() throws Exception {
        Fixture f = fixture(); oldMap(f, "zombies", "undead", "undead");
        Path rules = f.paths.world().resolve("serverconfig/codpattern/zombies_rules/undead");
        write(rules.resolve("room.json"), "{\"schemaVersion\":1}");
        write(rules.resolve("waves/1.json"), "{\"wave\":1}");
        require(f.migration.inspect().units().isEmpty(), "missing addon cannot migrate unknown data");
        require(f.migration.detect().pending(), "unknown addon files warn");
        MapStorageMigration addon = engine(f.paths, true);
        require(addon.blocksMap("zombies", "undead"), "unresolved old rules prevent defaults");
        require(execute(addon).completed() == 1, "addon map and rules move together");
        require(Files.exists(f.paths.rules("zombies", "undead").resolve("waves/1.json")), "nested wave relocated");
        require(!Files.exists(rules), "old rule directory removed only when empty");
        MapStorageMigration removedAddon = engine(f.paths, false);
        require(removedAddon.inspect().units().isEmpty(), "new addon files untouched without addon");
    }
    private static void testMissingRulesAndCollision() throws Exception {
        Fixture f = fixture(); oldMap(f, "zombies", "ab", "a:b"); oldMap(f, "zombies", "a_b", "a_b");
        MapStorageMigration addon = engine(f.paths, true);
        require(addon.inspect().units().isEmpty(), "missing rules prevent destructive move");
        write(f.paths.world().resolve("serverconfig/codpattern/zombies_rules/a_b/room.json"), "{}");
        var plan = addon.inspect();
        require(plan.units().isEmpty() && !plan.problems().isEmpty(), "ambiguous old sanitization never combines two maps");
    }
    private static void testSymlinks() throws Exception {
        Fixture f = fixture(); Path old = oldMap(f, "frontline", "arena", "arena");
        Path external = f.base.resolve("outside"); Files.createDirectories(external);
        Files.createDirectories(f.paths.root().resolve("builtin"));
        Files.createSymbolicLink(f.paths.root().resolve("builtin/frontline"), external);
        require(f.migration.inspect().units().isEmpty(), "target symlink blocks migration");
        require(Files.exists(old), "symlink rejection retains source");
    }
    private static void testCorruptJournal() throws Exception {
        Fixture f = fixture(); oldMap(f, "frontline", "arena", "arena");
        write(f.migration.journalPath(), "not json");
        MapStorageMigration broken = engine(f.paths, false);
        require(broken.detect().uncertain(), "corrupt state not treated as no data");
        require(broken.inspect().units().isEmpty(), "corrupt journal must not permit migration");
        require(!broken.shouldNotifyAutomatically(broken.detect()), "corrupt journal should not remind after restart");
        require(broken.blocksMap("frontline", "arena") && broken.commonRulesPending(), "silent reminders preserve corrupt journal protection");
    }
    private static void testMarkerFailure() throws Exception {
        Fixture f = fixture(); oldMap(f, "frontline", "arena", "arena");
        write(f.paths.legacy().resolve(".codpattern-migrations"), "blocked");
        var result = execute(f.migration);
        require(result.completed() == 1 && !result.markerWritten() && result.failed() == 1, "marker failure is distinct from file completion");
        require(Files.exists(f.paths.map("builtin/frontline", "arena").resolve("map.json")), "marker error cannot erase target");
        require(f.migration.inspect().units().isEmpty(), "marker failure cannot duplicate successful move");
        Files.delete(f.paths.legacy().resolve(".codpattern-migrations"));
        var repaired = execute(f.migration);
        require(repaired.completed() == 0 && repaired.markerWritten() && repaired.failed() == 0, "explicit retry can repair marker without moving files again");
    }
    private static void testSourceChanged() throws Exception {
        Fixture f = fixture(); Path old = oldMap(f, "frontline", "arena", "arena");
        var plan = f.migration.inspect(); Files.writeString(old, "changed");
        var result = f.migration.execute(plan, Map.of(), () -> false);
        require(result.failed() == 1 && Files.readString(old).equals("changed"), "revalidate sources before mutation");
        require(!Files.exists(f.paths.map("builtin/frontline", "arena").resolve("map.json")), "changed source not imported");
    }
    private static void testCommittedTargetRemoved() throws Exception {
        Fixture f = fixture(); Path old = oldMap(f, "frontline", "arena", "arena");
        Path target = f.paths.map("builtin/frontline", "arena").resolve("map.json");
        AtomicInteger checkpoints = new AtomicInteger();
        var result = f.migration.execute(f.migration.inspect(), Map.of(), () -> {
            if (checkpoints.incrementAndGet() == 4) {
                try { Files.delete(target); } catch (Exception e) { throw new IllegalStateException(e); }
            }
            return false;
        });
        require(result.failed() == 1 && Files.exists(old), "lost committed target must retain source");
        require(execute(engine(f.paths, false)).completed() == 1, "retained source permits explicit recovery");
    }
    private static void testSafeNames() throws Exception {
        Fixture f = fixture();
        Set<String> encoded = new HashSet<>();
        for (String name : List.of("Arena", "arena", "地图", "CON", "..", "../escape", "a:b", "a_b", "a ", "a.")) {
            String value = MapStoragePaths.mapDirectory(name);
            require(encoded.add(value.toLowerCase(Locale.ROOT)), "case insensitive identity: " + name);
            require(f.paths.map("builtin/frontline", name).startsWith(f.paths.mode("builtin/frontline")), "name stays within mode");
        }
        var other = new MapStoragePaths(f.base.resolve("otherSave"), f.base.resolve("game"));
        require(!other.root().equals(f.paths.root()), "same game does not share storage between saves");
    }
    private static void testCommonRules() throws Exception {
        Fixture f = fixture(); write(f.paths.oldCommonRules(), "{\"scoreLimit\":123}");
        f.migration.detect();
        require(f.migration.commonRulesPending(), "detected legacy rules block default writes");
        require(execute(f.migration).completed() == 1, "shared rules migrated");
        require(Files.readString(f.paths.commonRules()).contains("123"), "common values preserved");
        require(!engine(f.paths, false).commonRulesPending(), "new startup can load common rules");
    }
    private static void testOtherSaveClaims() throws Exception {
        Fixture first = fixture(); Path source = oldMap(first, "cdptdm", "arena", "arena");
        String data = Files.readString(source);
        require(execute(first.migration).completed() == 1, "legacy mode alias can migrate");
        write(source, data);
        var secondPaths = new MapStoragePaths(first.base.resolve("second-save"), first.base.resolve("game"));
        var second = engine(secondPaths, false);
        var plan = second.inspect();
        require(plan.units().isEmpty() && plan.problems().stream().anyMatch(p -> p.contains("another save")),
                "same world display name cannot claim another save's source");
        require(Files.exists(source) && !Files.exists(secondPaths.root()), "ownership conflict is read-only");
    }
    private static void testGlobalDataIgnored() throws Exception {
        Fixture f = fixture();
        write(f.paths.legacy().resolve("global/other/data.json"), "{}");
        write(f.paths.legacy().resolve("DifferentWorld/frontline/arena.json"), "{}");
        var result = f.migration.detect();
        require(!result.pending() && !result.uncertain(), "global and other-world data do not warn for this save");
    }

}
