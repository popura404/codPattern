package com.cdp.codpattern.app.match.management;

import com.cdp.codpattern.app.match.deployment.DeploymentFacilities;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.config.storage.MapStorageMigration;
import com.cdp.codpattern.config.storage.MapStoragePaths;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.scores.PlayerTeam;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Small durable undo record for a single map rename or archive. */
public final class MapManagementJournal {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int VERSION = 1;
    private static final int MANAGED_VERSION = 2;
    private static final int CLAIMED_RENAME = 3;
    private static final int MANAGED_RENAME = 4;
    private static final int MAX_RECORDS = 128;

    public static final class Operation {
        public int version = VERSION;
        public String id;
        public String deletionId;
        public String kind;
        public String state = "PREPARED";
        public String mode;
        public String directory;
        public String owner;
        public String oldName;
        public String newName;
        public String source;
        public String destination;
        public String backup;
        public String retiredBackup;
        public List<String> copiedFiles = new ArrayList<>();
        public List<String> provisionalTeams = new ArrayList<>();
        public List<String> retiringTeams = new ArrayList<>();
        public MapStorageMigration.ArchiveReceipt archiveReceipt;
        public DeploymentFacilities.Approval facilities;
    }

    private final MinecraftServer server;
    private final ServerMapStorage storage;
    private final Path directory;

    public MapManagementJournal(MinecraftServer server, ServerMapStorage storage) {
        this.server = server;
        this.storage = storage;
        directory = storage.paths().metadata().resolve("management");
    }

    public Operation prepareRename(String mode, String oldName, String newName, List<String> copiedFiles,
                                   Set<String> retiringTeams) throws IOException {
        return prepareRename(mode, oldName, newName, copiedFiles, retiringTeams, null);
    }

    public Operation prepareRename(String mode, String oldName, String newName, List<String> copiedFiles,
                                   Set<String> retiringTeams, DeploymentFacilities.Approval facilities) throws IOException {
        Operation op = base("RENAME", mode, oldName, facilities);
        op.version = facilities == null ? CLAIMED_RENAME : MANAGED_RENAME;
        op.newName = newName;
        op.destination = storage.paths().map(storage.migration().registration(mode).directory(), newName).toString();
        op.backup = directory.resolve("backups").resolve(op.id).resolve(MapStoragePaths.mapDirectory(oldName)).toString();
        op.retiredBackup = storage.paths().metadata().resolve("trash").resolve("rename-" + op.id)
                .resolve(MapStoragePaths.mapDirectory(oldName)).toString();
        op.copiedFiles = new ArrayList<>(copiedFiles);
        op.retiringTeams = new ArrayList<>(retiringTeams);
        write(op);
        return op;
    }

    private static Path claim(Operation op) {
        return Path.of(op.destination).resolve(".rename-" + op.id);
    }

    /** Publish the empty directory with its proof of ownership already in place. */
    public Path createRenameDestination(Operation op) throws IOException {
        validate(op);
        if (!"PREPARED".equals(op.state) || op.version < CLAIMED_RENAME)
            throw new IOException("No rename reservation");
        Path staging = Path.of(op.backup).getParent().resolve("staging");
        Path target = Path.of(op.destination);
        StorageFiles.checkPath(staging);
        StorageFiles.checkPath(target);
        Files.createDirectories(staging.getParent());
        Files.createDirectory(staging);
        StorageFiles.create(staging.resolve(claim(op).getFileName()), op.id);
        Files.move(staging, target);
        return target;
    }

    static Path verifyClaim(Operation op) throws IOException {
        Path marker = claim(op);
        StorageFiles.checkPath(marker);
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) || Files.size(marker) != op.id.length()
                || !Files.readString(marker).equals(op.id)) throw new IOException("Unowned rename destination");
        return marker;
    }

    public Operation prepareDelete(String mode, String name, MapStorageMigration.ArchiveReceipt receipt,
                                   Set<String> retiringTeams) throws IOException {
        return prepareDelete(mode, name, receipt, retiringTeams, null);
    }

    public Operation prepareDelete(String mode, String name, MapStorageMigration.ArchiveReceipt receipt,
                                   Set<String> retiringTeams, UUID deletionId) throws IOException {
        return prepareDelete(mode, name, receipt, retiringTeams, deletionId, null);
    }

    public Operation prepareDelete(String mode, String name, MapStorageMigration.ArchiveReceipt receipt,
                                   Set<String> retiringTeams, UUID deletionId,
                                   DeploymentFacilities.Approval facilities) throws IOException {
        Operation op = base("DELETE", mode, name, facilities);
        op.deletionId = deletionId == null ? null : deletionId.toString();
        op.archiveReceipt = receipt;
        op.retiringTeams = new ArrayList<>(retiringTeams);
        write(op);
        return op;
    }

    private Operation base(String kind, String mode, String name, DeploymentFacilities.Approval facilities) {
        Operation op = new Operation();
        if (facilities != null) {
            op.version = MANAGED_VERSION;
            op.facilities = facilities;
        }
        op.id = UUID.randomUUID().toString();
        op.kind = kind;
        op.mode = mode;
        op.directory = storage.migration().registration(mode).directory();
        op.owner = storage.migration().registration(mode).owner();
        op.oldName = name;
        op.source = storage.paths().map(storage.migration().registration(mode).directory(), name).toString();
        return op;
    }

    private Path file(Operation op) { return directory.resolve(op.id + ".json"); }

    public void write(Operation op) throws IOException {
        validate(op);
        StorageFiles.write(file(op), JSON.toJson(op));
        try (var channel = java.nio.channels.FileChannel.open(file(op), java.nio.file.StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    public void recordProvisionalTeam(Operation op, String name) {
        if (op.provisionalTeams.contains(name)) return;
        op.provisionalTeams.add(name);
        try { write(op); }
        catch (IOException failure) { throw new IllegalStateException("Cannot journal constructor resource", failure); }
    }

    public void commit(Operation op) throws IOException {
        if (op.version >= CLAIMED_RENAME) verifyClaim(op);
        op.state = "COMMITTED";
        write(op);
    }

    public Operation read(Operation op) throws IOException { return read(file(op)); }

    private Operation read(Path file) throws IOException {
        StorageFiles.checkPath(file);
        if (Files.size(file) > 1024 * 1024) throw new IOException("Management record is too large");
        Operation op;
        try {
            var encoded = com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            for (String required : List.of("version", "state", "id", "kind", "mode", "directory", "owner",
                    "oldName", "source", "copiedFiles", "provisionalTeams", "retiringTeams")) {
                if (!encoded.has(required) || encoded.get(required).isJsonNull())
                    throw new IOException("Management record lacks " + required);
            }
            op = JSON.fromJson(encoded, Operation.class);
        } catch (RuntimeException failure) { throw new IOException("Malformed management operation", failure); }
        validate(op);
        if (!file.equals(file(op))) throw new IOException("Management operation ID/path mismatch");
        return op;
    }

    private void validate(Operation op) throws IOException {
        if (op == null || op.id == null || op.kind == null || op.state == null
                || op.mode == null || op.directory == null || op.owner == null
                || op.oldName == null || op.source == null || op.copiedFiles == null
                || op.provisionalTeams == null || op.retiringTeams == null
                || !Set.of("RENAME", "DELETE").contains(op.kind)
                || !Set.of("PREPARED", "COMMITTED", "COMPLETE").contains(op.state)) {
            throw new IOException("Invalid management operation");
        }
        if (op.version != (op.facilities == null ? VERSION : MANAGED_VERSION)
                && !(op.kind.equals("RENAME") && op.version == (op.facilities == null ? CLAIMED_RENAME : MANAGED_RENAME)))
            throw new IOException("Invalid management record version");
        if (op.facilities != null && op.kind.equals("RENAME") == op.facilities.target().isEmpty())
            throw new IOException("Invalid management facility decision");
        try { UUID.fromString(op.id); if (op.deletionId != null) UUID.fromString(op.deletionId); }
        catch (IllegalArgumentException failure) { throw new IOException("Invalid management operation ID", failure); }
        if (op.copiedFiles.size() > 512 || op.provisionalTeams.size() > 512 || op.retiringTeams.size() > 512)
            throw new IOException("Management record exceeds resource limit");
        Path source = storage.paths().map(op.directory, op.oldName);
        if (!source.equals(Path.of(op.source).toAbsolutePath().normalize())) throw new IOException("Source identity mismatch");
        if (op.kind.equals("RENAME")) {
            if (op.newName == null || op.destination == null || op.backup == null || op.retiredBackup == null)
                throw new IOException("Incomplete rename operation");
            if (op.oldName.equals(op.newName) || !op.copiedFiles.contains("map.json"))
                throw new IOException("Invalid rename identity or file manifest");
            Path target = storage.paths().map(op.directory, op.newName);
            Path backup = directory.resolve("backups").resolve(op.id).resolve(MapStoragePaths.mapDirectory(op.oldName));
            Path retired = storage.paths().metadata().resolve("trash").resolve("rename-" + op.id)
                    .resolve(MapStoragePaths.mapDirectory(op.oldName));
            if (!target.equals(Path.of(op.destination).toAbsolutePath().normalize())
                    || !backup.equals(Path.of(op.backup).toAbsolutePath().normalize())
                    || !retired.equals(Path.of(op.retiredBackup).toAbsolutePath().normalize()))
                throw new IOException("Rename path mismatch");
            for (String relative : op.copiedFiles) {
                Path part = Path.of(relative).normalize();
                if (part.isAbsolute() || part.startsWith("..") || part.toString().isEmpty() || part.toString().equals("."))
                    throw new IOException("Invalid copied path");
            }
        } else if (op.archiveReceipt == null || !op.archiveReceipt.mode().equals(op.mode)
                || !op.archiveReceipt.name().equals(op.oldName)) {
            throw new IOException("Incomplete archive receipt");
        } else {
            Path archive = Path.of(op.archiveReceipt.target()).toAbsolutePath().normalize();
            if (!source.equals(Path.of(op.archiveReceipt.source()).toAbsolutePath().normalize())
                    || !archive.getFileName().toString().equals(MapStoragePaths.mapDirectory(op.oldName))
                    || archive.getParent() == null || !storage.paths().metadata().resolve("trash").equals(archive.getParent().getParent()))
                throw new IOException("Archive path mismatch");
            try { UUID.fromString(archive.getParent().getFileName().toString()); }
            catch (IllegalArgumentException invalid) { throw new IOException("Invalid archive operation ID", invalid); }
        }
        for (String name : op.provisionalTeams) if (name == null || name.isBlank()) throw new IOException("Invalid team name");
        for (String name : op.retiringTeams) if (name == null || name.isBlank()) throw new IOException("Invalid team name");
    }

    public void rollbackPrepared(Operation op) throws IOException {
        if (!op.state.equals("PREPARED")) throw new IOException("Cannot roll back a committed operation");
        if (op.kind.equals("RENAME")) rollbackRename(op);
        else storage.migration().restoreArchive(op.archiveReceipt);
        finish(op, false);
    }

    private void rollbackRename(Operation op) throws IOException {
        Path source = Path.of(op.source);
        Path backup = Path.of(op.backup);
        Path target = Path.of(op.destination);
        StorageFiles.checkPath(source);
        StorageFiles.checkPath(backup);
        StorageFiles.checkPath(target);
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (op.version >= CLAIMED_RENAME) verifyClaim(op);
            else if (!Files.isDirectory(backup, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Unproven legacy rename destination");
            // Preserve even same-name external edits outside the catalog.
            Path quarantine = directory.resolve("backups").resolve(op.id).resolve("rolled-back");
            StorageFiles.checkPath(quarantine);
            Files.move(target, quarantine);
        }
        if (Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.exists(source, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Both original and backup exist");
            Files.createDirectories(source.getParent());
            Files.move(backup, source);
        }
        if (!Files.isRegularFile(source.resolve("map.json"))) throw new IOException("Original map is missing");
        removeTeams(op.provisionalTeams);
    }

    private void removeTeams(List<String> names) throws IOException {
        var scoreboard = server.overworld().getScoreboard();
        for (String name : names) {
            PlayerTeam team = scoreboard.getPlayerTeam(name);
            if (team == null) continue;
            if (!team.getPlayers().isEmpty()) throw new IOException("Owned scoreboard team has players: " + name);
            scoreboard.removePlayerTeam(team);
        }
    }

    public void finishCommitted(Operation op) throws IOException {
        if (!op.state.equals("COMMITTED")) throw new IOException("Operation is not committed");
        if (op.kind.equals("RENAME")) {
            Path source = Path.of(op.source);
            Path target = Path.of(op.destination);
            Path backup = Path.of(op.backup);
            Path retired = Path.of(op.retiredBackup);
            StorageFiles.checkPath(source);
            StorageFiles.checkPath(target.resolve("map.json"));
            StorageFiles.checkPath(backup);
            if (Files.exists(source, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(target.resolve("map.json")))
                throw new IOException("Committed rename identities are inconsistent");
            DeploymentFacilities.verifyRename(server, RoomId.of(op.mode, op.oldName), RoomId.of(op.mode, op.newName),
                    Files.exists(backup, LinkOption.NOFOLLOW_LINKS) ? backup : retired, target, op.facilities);
            if (Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.exists(retired, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Duplicate old-map backup");
                StorageFiles.checkPath(retired);
                Files.createDirectories(retired.getParent());
                Files.move(backup, retired);
            }
            if (op.version >= CLAIMED_RENAME && !Files.notExists(claim(op), LinkOption.NOFOLLOW_LINKS))
                Files.delete(verifyClaim(op));
            RoomTerminationService.get(server).retireUnusedGeneration(RoomId.of(op.mode, op.oldName));
        } else {
            Path source = Path.of(op.source);
            Path archive = Path.of(op.archiveReceipt.target());
            StorageFiles.checkPath(source);
            StorageFiles.checkPath(archive.resolve("map.json"));
            if (Files.exists(source, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(archive.resolve("map.json")))
                throw new IOException("Committed delete identities are inconsistent");
            DeploymentFacilities.finishDelete(server, UUID.fromString(op.id), RoomId.of(op.mode, op.oldName),
                    archive, op.facilities);
        }
        removeTeams(op.retiringTeams);
        finish(op, true);
        if (op.facilities != null) DeploymentFacilities.release(storage, UUID.fromString(op.id));
    }

    private void finish(Operation op, boolean committed) throws IOException {
        if (op.deletionId != null) MapDeletionCoordinator.writeReceipt(storage, op, committed);
        op.state = "COMPLETE";
        write(op);
        Files.deleteIfExists(file(op));
    }

    /** One committed facility removal per retry. Never publish a receipt for an unflushed chunk. */
    public static void retry(MinecraftServer server) {
        var storage = ServerMapStorage.get(server);
        var pending = DeploymentFacilities.next(storage).orElse(null);
        if (pending == null) return;
        var journal = new MapManagementJournal(server, storage);
        try {
            var op = journal.read(journal.directory.resolve(pending.id() + ".json"));
            if (!op.state.equals("COMMITTED") || !op.kind.equals("DELETE")
                    || !pending.approval().equals(op.facilities)
                    || !pending.room().equals(RoomId.of(op.mode, op.oldName)))
                throw new IOException("Deferred facility operation changed");
            var registration = storage.migration().registration(op.mode);
            if (!registration.directory().equals(op.directory) || !registration.owner().equals(op.owner))
                throw new IOException("Deferred facility owner changed");
            journal.finishCommitted(op);
            if (op.deletionId != null) MapDeletionCoordinator.get(server).reconcile();
        } catch (DeploymentFacilities.Pending waiting) {
            // Position reservations and the mode hold remain active.
        } catch (Exception | LinkageError failure) {
            LOGGER.error("Cannot finish deferred facility removal {}", pending.id(), failure);
            storage.blockManagement(pending.room().gameType());
        }
    }

    /** Runs after storage registration but before any map definition is loaded. */
    public void recoverAll() {
        try {
            StorageFiles.checkPath(directory);
            if (!Files.isDirectory(directory)) return;
            List<Path> records;
            try (var listing = Files.list(directory)) {
                records = listing.filter(path -> path.getFileName().toString().endsWith(".json")).limit(MAX_RECORDS + 1L).toList();
            }
            if (records.size() > MAX_RECORDS) throw new IOException("Too many management recovery records");
            for (Path file : records) {
                Operation op;
                try { op = read(file); }
                catch (Exception failure) {
                    LOGGER.error("Cannot inspect map-management recovery record {}", file, failure);
                    storage.blockAllManagement("Malformed map-management recovery record");
                    continue;
                }
                try {
                    com.cdp.codpattern.config.storage.MapStorageRegistration registration;
                    try { registration = storage.migration().registration(op.mode); }
                    catch (IllegalArgumentException absent) {
                        LOGGER.warn("Preserving management operation {} until owner {} is installed", op.id, op.owner);
                        storage.blockManagement(op.mode);
                        continue;
                    }
                    if (!registration.directory().equals(op.directory) || !registration.owner().equals(op.owner))
                        throw new IOException("Management operation owner changed");
                    if (op.state.equals("PREPARED")) rollbackPrepared(op);
                    else if (op.state.equals("COMMITTED")) finishCommitted(op);
                    else Files.deleteIfExists(file);
                } catch (DeploymentFacilities.Pending waiting) {
                    LOGGER.info("Deferring map-management operation {} until its facilities can be saved", op.id);
                } catch (Exception | LinkageError failure) {
                    LOGGER.error("Cannot recover map-management operation {} for mode {}", op.id, op.mode, failure);
                    storage.blockManagement(op.mode);
                }
            }
        } catch (Exception failure) {
            LOGGER.error("Cannot scan map-management recovery records", failure);
            storage.blockAllManagement("Map-management recovery scan failed");
        }
    }
}
