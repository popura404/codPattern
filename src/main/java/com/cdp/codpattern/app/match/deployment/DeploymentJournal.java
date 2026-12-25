package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * A pending record always means rollback. Deleting the verified record is the commit point.
 * No paths from disk are trusted. Recovery runs before map loading, so it needs no live scoreboard.
 */
public final class DeploymentJournal {
    private record Intent(int version, String mode, String name, String before, String after, String original) {}
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int MAX_JOURNAL_BYTES = 128 * 1024 * 1024;
    private final Path record;
    private final String checksum;

    @FunctionalInterface
    interface Write {
        String publishAndVerify() throws IOException;
    }

    /** Both point updates and room replacements must retain the same recovery barrier. */
    static DeploymentResult commit(ServerMapStorage storage, ServerMapStorage.ManagementReservation reservation,
                                   RoomId room, DeploymentPublication file, Write write, Runnable restoreRuntime) {
        DeploymentJournal journal;
        try {
            journal = begin(storage, room, file);
        } catch (IOException | RuntimeException failed) {
            reservation.unresolved();
            LogUtils.getLogger().error("Cannot secure deployment journal for {}", room, failed);
            return DeploymentResult.fail("recovery_required");
        }
        try {
            String revision = write.publishAndVerify();
            if (revision.isBlank() || revision.equals("unsupported") || revision.equals("unpersisted"))
                throw new IOException("Unconfirmed deployment");
            journal.finish();
            return new DeploymentResult(room, revision, "");
        } catch (IOException | RuntimeException | LinkageError failure) {
            boolean restored = true;
            try { restoreRuntime.run(); }
            catch (RuntimeException | LinkageError ex) { failure.addSuppressed(ex); restored = false; }
            try { restore(file); }
            catch (IOException | RuntimeException | LinkageError ex) { failure.addSuppressed(ex); restored = false; }
            if (restored) {
                try { journal.finish(); }
                catch (IOException | RuntimeException ex) { failure.addSuppressed(ex); restored = false; }
            }
            if (!restored) reservation.unresolved();
            LogUtils.getLogger().warn("Deployment of {} failed, rollback verified={}", room, restored, failure);
            return DeploymentResult.fail(restored ? "save_failed" : "recovery_required");
        }
    }

    private DeploymentJournal(Path record, String checksum) {
        this.record = record;
        this.checksum = checksum;
    }

    private static Path directory(ServerMapStorage storage) {
        return storage.paths().metadata().resolve("deployment");
    }

    private static Path path(ServerMapStorage storage, RoomId room) {
        return directory(storage).resolve(hash(room.encode()) + ".pending");
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static DeploymentJournal begin(ServerMapStorage storage, RoomId room, DeploymentPublication change) throws IOException {
        var entry = new Intent(1, room.gameType(), room.mapName(), hash(change.original()), hash(change.updated()),
                change.original());
        var target = path(storage, room);
        String encoded = JSON.toJson(entry);
        if (encoded.getBytes(StandardCharsets.UTF_8).length > MAX_JOURNAL_BYTES)
            throw new IOException("Oversize deployment rollback record");
        StorageFiles.create(target, encoded);
        String checksum = hash(encoded);
        if (!checksum.equals(StorageFiles.digest(target))) throw new IOException("Unverified deployment backup");
        return new DeploymentJournal(target, checksum);
    }

    void finish() throws IOException {
        if (!checksum.equals(StorageFiles.digest(record))) throw new IOException("Deployment record changed");
        Files.delete(record);
    }

    static void restore(DeploymentPublication file) throws IOException {
        restore(file.path(), file.original(), hash(file.original()), hash(file.updated()), false);
    }

    /** Both live rollback and restart recovery refuse to overwrite another editor's revision. */
    private static void restore(Path map, String original, String before, String after,
                                boolean restarting) throws IOException {
        StorageFiles.checkPath(map);
        if (restarting && Files.notExists(map, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(map.getParent())) throw new IOException("Original directory missing");
            StorageFiles.create(map, original);
        } else {
            String current = StorageFiles.digest(map);
            if (before.equals(current)) return;
            if (!after.equals(current)) throw new IOException("Unrelated map change, rollback refused");
            StorageFiles.write(map, original);
        }
        if (!before.equals(StorageFiles.digest(map))) throw new IOException("Unverified restored map");
    }

    public static void recover(ServerMapStorage storage) {
        Path directory = directory(storage);
        try {
            StorageFiles.checkPath(directory);
            if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) return;
            try (var files = Files.newDirectoryStream(directory, "*.pending")) {
                for (var file : files) recover(storage, file);
            }
        } catch (Exception failure) {
            storage.blockAllManagement("Cannot inspect deployment journal " + directory);
            LogUtils.getLogger().error("Deployment recovery requires manual inspection", failure);
        }
    }

    private static void recover(ServerMapStorage storage, Path file) throws IOException {
        StorageFiles.checkPath(file);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_JOURNAL_BYTES)
            throw new IOException("Invalid deployment record " + file);
        String encoded = Files.readString(file);
        var entry = JSON.fromJson(encoded, Intent.class);
        var room = RoomId.of(entry.mode(), entry.name());
        if (entry.version() != 1 || !file.equals(path(storage, room)) || !encoded.equals(JSON.toJson(entry))
                || !entry.before().equals(hash(entry.original())) || !entry.after().matches("[a-f0-9]{64}"))
            throw new IOException("Damaged deployment record " + file);
        try {
            var registration = storage.migration().registration(room.gameType());
            var map = storage.paths().map(registration.directory(), room.mapName()).resolve("map.json");
            var previous = registration.readDefinition(entry.original());
            if (!room.mapName().equals(previous.get("mapName").getAsString())) throw new IOException("Mismatched backup identity");
            restore(map, entry.original(), entry.before(), entry.after(), true);
            new DeploymentJournal(file, hash(encoded)).finish();
            LogUtils.getLogger().warn("Recovered interrupted deployment of {}", room);
        } catch (Exception failure) {
            storage.blockManagement(room.gameType());
            LogUtils.getLogger().error("Protected {} pending manual deployment recovery at {}", room, file, failure);
        }
    }
}
