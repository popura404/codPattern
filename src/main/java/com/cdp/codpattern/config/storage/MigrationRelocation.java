package com.cdp.codpattern.config.storage;

import com.cdp.codpattern.config.storage.MapStorageMigration.Entry;
import com.cdp.codpattern.config.storage.MapStorageMigration.Unit;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Verifies a copied save using local evidence only. The old machine's paths are never opened. */
final class MigrationRelocation {
    private final MapStoragePaths paths;
    private final String prefix;
    private final boolean bound;

    private static Path identity(MapStoragePaths paths) {
        return paths.world().resolve("data/codpattern/map-storage-id");
    }

    /** Stored outside the maps directory so copying a journal alone never transfers ownership. */
    static UUID saveIdentity(MapStoragePaths paths, UUID expected) throws IOException {
        Path file = identity(paths);
        StorageFiles.checkPath(file);
        if (expected == null && Files.notExists(file, LinkOption.NOFOLLOW_LINKS))
            StorageFiles.create(file, UUID.randomUUID().toString());
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) != 36)
            throw new IOException("Missing storage identity");
        UUID value = UUID.fromString(Files.readString(file));
        if (expected != null && !expected.equals(value)) throw new IOException("Storage identity mismatch");
        return value;
    }

    MigrationRelocation(MapStoragePaths paths, String oldWorld, UUID expected) throws IOException {
        this.paths = paths;
        prefix = absolute(oldWorld) + "/";
        bound = expected != null;
        if (bound) saveIdentity(paths, expected);
        checkPending("management", "*.json");
        checkPending("deployment", "*.pending");
        checkPending("deployment-v2/transactions", "*.pending");
        checkPending("deployment-v2/creation", "*.pending");
        checkPending("deletions", "*.json");
    }

    private void checkPending(String directory, String pattern) throws IOException {
        Path root = paths.metadata().resolve(directory);
        StorageFiles.checkPath(root);
        if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) return;
        try (var records = Files.newDirectoryStream(root, pattern)) {
            for (Path path : records) {
                if (directory.equals("deletions")) {
                    StorageFiles.checkPath(path);
                    if (Files.isRegularFile(path) && Files.size(path) <= 1024 * 1024) {
                        var op = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                        if (Set.of("DELETED", "CANCELLED").contains(op.get("stage").getAsString())) continue;
                    }
                }
                throw new IOException("Unfinished map operation in " + directory);
            }
        }
    }

    private static String absolute(String raw) throws IOException {
        String path = raw.replace('\\', '/');
        if (!path.matches("(?:[A-Za-z]:)?/[^/:]+(?:/[^/:]+)*")
                || Arrays.stream(path.split("/")).anyMatch(part -> part.equals(".") || part.equals("..")))
            throw new IOException("Unsafe path in migration record");
        return path;
    }

    private Path local(String old) throws IOException {
        String name = absolute(old);
        if (!name.startsWith(prefix)) throw new IOException("Migration destination outside original world");
        Path path = paths.world().resolve(name.substring(prefix.length())).normalize();
        if (!path.startsWith(paths.root())) throw new IOException("Migration destination outside maps");
        StorageFiles.checkPath(path);
        return path;
    }

    Map<String, Unit> rebase(Map<String, Unit> units) throws IOException {
        if (!bound && units.isEmpty()) throw new IOException("No local migration evidence");
        Map<String, Unit> result = new LinkedHashMap<>();
        for (Unit unit : units.values()) {
            boolean deleted = unit.state().equals("DELETED");
            if (!deleted && (!unit.state().equals("COMPLETE") || unit.files().isEmpty()))
                throw new IOException("Unfinished migration unit: " + unit.id());
            String detail = unit.detail();
            if (deleted) {
                Path archive = local(detail);
                Path directory = archive.getParent();
                if (!paths.metadata().resolve("trash").equals(directory.getParent())
                        || !UUID.fromString(directory.getFileName().toString()).toString().equals(directory.getFileName().toString())
                        || !unit.id().equals(unit.mode() + "/" + archive.getFileName()))
                    throw new IOException("Archive location mismatch");
                Path definition = archive.resolve("map.json");
                StorageFiles.checkPath(definition);
                if (!Files.isRegularFile(definition) || Files.size(definition) > 32L * 1024 * 1024)
                    throw new IOException("Missing local archive");
                var map = JsonParser.parseString(Files.readString(definition)).getAsJsonObject();
                if (!MapStoragePaths.mapDirectory(map.get("mapName").getAsString()).equals(archive.getFileName().toString()))
                    throw new IOException("Archive identity mismatch");
                detail = archive.toString();
            }
            List<Entry> entries = new ArrayList<>();
            for (Entry entry : unit.files()) {
                Path target = local(entry.target());
                if (target.startsWith(paths.metadata())) throw new IOException("Manifest targets storage metadata");
                // Old saves have no identity file. Require a verified local copy of each migrated file.
                if (!deleted && !bound && (!Files.isRegularFile(target) || !StorageFiles.digest(target).equals(entry.sha256())))
                    throw new IOException("Unverified migration target: " + target);
                // The source is immutable audit evidence, never a cleanup instruction for a copy.
                entries.add(new Entry(entry.source(), target.toString(), entry.sha256()));
            }
            result.put(unit.id(), new Unit(unit.id(), unit.mode(), List.copyOf(entries), unit.state(), detail));
        }
        return result;
    }
}
