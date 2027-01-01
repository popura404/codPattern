package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.cdp.codpattern.network.map.DeploymentFrame;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** New maps use exclusive directory creation, never a nested management reservation.
 * Only an in-directory nonce or a sealed, unchanged manifest proves ownership on restart. */
public final class DeploymentCreationJournal {
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int MAX_BYTES = 128 * 1024;
    private static final long RETENTION = 24 * 60 * 60 * 1000L;
    private static final String MARKER = ".deployment-claim";
    private static final Map<ServerMapStorage, LinkedHashMap<Path, Long>> CLOSED = new WeakHashMap<>();
    private static final class Entry {
        int version = 2;
        UUID world, player, operation, claim;
        String mode, name, owner, directory, digest;
        List<String> teams = new ArrayList<>();
        Map<String, String> sealed = new TreeMap<>();
        long closed;
        String revision = "", error = "";
        // Boxed/nullable for byte-identical, read-only verification of closed v1 receipts.
        String provider, fingerprint, dimension;
        Integer schema;
    }
    private record Checked(Entry entry, String hash) {}
    private final ServerMapStorage storage;
    private final Entry entry;
    private final Path pending;
    private String previous;
    // Ephemeral authority for a live factory invocation. Recovery uses only journal images.
    private UUID grant;

    public boolean authorizes(ServerPlayer player, String mode, String name) {
        if (grant == null || !player.server.isSameThread() || !entry.player.equals(player.getUUID())
                || !entry.mode.equals(mode) || !entry.name.equals(name)) return false;
        var session = DeploymentSessionService.find(player);
        return session != null && grant.equals(session.grant.session())
                && DeploymentGateway.allowed(session, mode, DeploymentDescriptor.Access.CREATE);
    }

    private DeploymentCreationJournal(ServerMapStorage storage, Entry entry) {
        this.storage = storage;
        this.entry = entry;
        this.pending = file(storage, entry.player, entry.operation, ".pending");
    }

    private static Path root(ServerMapStorage storage) {
        return storage.paths().metadata().resolve("deployment-v2/creation");
    }

    static Path file(ServerMapStorage storage, UUID player, UUID op, String suffix) {
        return root(storage).resolve(player + "-" + op + suffix);
    }

    private Path destination() {
        var registration = storage.migration().registration(entry.mode);
        if (registration == null || !registration.owner().equals(entry.owner) || !registration.directory().equals(entry.directory))
            throw new IllegalStateException("Map storage owner changed");
        return storage.paths().map(registration.directory(), entry.name);
    }

    static DeploymentCreationJournal begin(ServerPlayer player, RoomId room, UUID op, String digest) throws IOException {
        var storage = ServerMapStorage.get(player.server);
        var registration = storage.migration().registration(room.gameType());
        var entry = new Entry();
        entry.world = durableWorld(player.server, storage);
        entry.player = player.getUUID();
        entry.operation = op;
        entry.claim = UUID.randomUUID();
        entry.mode = room.gameType();
        entry.name = room.mapName();
        entry.owner = registration.owner();
        entry.directory = registration.directory();
        entry.digest = digest;
        var descriptor = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow().descriptor();
        if (!room.gameType().equals(descriptor.mode())) throw new IOException("Non-canonical creation target");
        entry.provider = descriptor.id().toString();
        entry.schema = descriptor.version();
        entry.fingerprint = descriptor.fingerprint();
        entry.dimension = player.serverLevel().dimension().location().toString();
        var intent = new DeploymentCreationJournal(storage, entry);
        intent.grant = DeploymentSessionService.authorizedSession(player);
        trim(storage, System.currentTimeMillis());
        if (!Files.notExists(intent.receipt(), NOFOLLOW_LINKS)) throw new IOException("Operation already completed");
        intent.write();
        return intent;
    }

    /** A first-ever tool grant may precede the world's first periodic save. Persist just its UUID. */
    static UUID durableWorld(MinecraftServer server, ServerMapStorage storage) throws IOException {
        UUID world = ToolWorldIdentity.get(server);
        String key = "codpattern_tool_world";
        Path file = storage.paths().world().resolve("data").resolve(key + ".dat");
        StorageFiles.checkPath(file);
        if (Files.notExists(file, NOFOLLOW_LINKS)) {
            ToolWorldIdentity identity = server.overworld().getDataStorage().get(tag -> {
                throw new IllegalStateException("Tool identity was not registered");
            }, key);
            if (identity == null) throw new IOException("Missing world identity");
            Files.createDirectories(file.getParent());
            var temp = Files.createTempFile(file.getParent(), ".tool-identity-", ".tmp");
            try {
                identity.setDirty();
                identity.save(temp.toFile());
                force(temp);
                if (!world.equals(NbtIo.readCompressed(temp.toFile()).getCompound("data").getUUID("id")))
                    throw new IOException("World identity readback failed");
                Files.move(temp, file);
            } finally { Files.deleteIfExists(temp); }
        }
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)
                || !world.equals(NbtIo.readCompressed(file.toFile()).getCompound("data").getUUID("id")))
            throw new IOException("World identity changed");
        return world;
    }

    private Path receipt() { return file(storage, entry.player, entry.operation, ".result"); }

    public void claim(Path path) throws IOException {
        StorageFiles.checkPath(path);
        if (!destination().equals(path) || !Files.isDirectory(path, NOFOLLOW_LINKS))
            throw new IOException("Wrong map directory");
        Path marker = path.resolve(MARKER);
        StorageFiles.create(marker, entry.claim.toString());
        force(marker);
    }

    public void team(String name) {
        if (!name.startsWith(entry.mode + "_" + entry.name + "_") || entry.teams.size() >= 512)
            throw new IllegalStateException("Unexpected scoreboard ownership " + name);
        if (entry.teams.contains(name)) return;
        entry.teams.add(name);
        try { write(); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private static Map<String, String> manifest(Path path) throws IOException {
        var files = new TreeMap<String, String>();
        long size = 0;
        try (var walk = Files.walk(path)) {
            var paths = walk.limit(514).toList();
            if (paths.size() > 513) throw new IOException("Unbounded creation manifest");
            for (var member : paths) {
                StorageFiles.checkPath(member);
                if (member.equals(path) || member.equals(path.resolve(MARKER))) continue;
                String local = path.relativize(member).toString();
                if (Files.isDirectory(member, NOFOLLOW_LINKS)) files.put(local, "");
                else {
                    if (!Files.isRegularFile(member, NOFOLLOW_LINKS)
                            || (size = Math.addExact(size, Files.size(member))) > 64L << 20)
                        throw new IOException("Invalid creation resource " + member);
                    files.put(local, StorageFiles.digest(member));
                }
            }
        }
        return files;
    }

    /** Exclude the temporary proof from the content revision, but first persist its replacement. */
    public void seal(Path path) throws IOException {
        verifyClaim(path);
        force(path.resolve("map.json"));
        entry.sealed = manifest(path);
        if (!entry.sealed.containsKey("map.json")) throw new IOException("Missing created map");
        write();
        verifyClaim(path);
        Files.delete(path.resolve(MARKER));
    }

    private void verifyClaim(Path path) throws IOException {
        Path marker = path.resolve(MARKER);
        StorageFiles.checkPath(marker);
        if (!path.equals(destination()) || !Files.isRegularFile(marker, NOFOLLOW_LINKS)
                || Files.size(marker) != 36 || !entry.claim.toString().equals(Files.readString(marker)))
            throw new IOException("Cannot establish creation ownership at " + path);
    }

    /** Preserve every byte of a failed creation outside the active scan. Never delete a collided directory. */
    public void quarantine(Path path) throws IOException {
        StorageFiles.checkPath(path);
        if (!destination().equals(path)) throw new IOException("Mismatched creation destination");
        if (Files.notExists(path, NOFOLLOW_LINKS)) return;
        if (entry.sealed.isEmpty() || !Files.notExists(path.resolve(MARKER), NOFOLLOW_LINKS)) verifyClaim(path);
        var actual = manifest(path);
        if (!entry.sealed.isEmpty() && !actual.equals(entry.sealed))
            throw new IOException("Creation resources changed after validation");
        var archive = storage.paths().metadata().resolve("failed-creations").resolve(entry.claim.toString());
        StorageFiles.checkPath(archive);
        Files.createDirectories(archive.getParent());
        Files.move(path, archive);
    }

    void finish(DeploymentResult result) throws IOException {
        if (result.success() && (entry.sealed.isEmpty() || !result.revision().matches("[0-9a-f]{64}")
                || !RoomId.of(entry.mode, entry.name).equals(result.room())
                || !entry.sealed.equals(manifest(destination()))))
            throw new IOException("Unconfirmed creation");
        entry.revision = result.revision();
        entry.error = result.error();
        entry.closed = System.currentTimeMillis();
        write(); // Persist the decision before rotating the result into the bounded receipt set.
        rotate();
    }

    private void rotate() throws IOException {
        var target = receipt();
        StorageFiles.checkPath(target);
        if (!Files.notExists(target, NOFOLLOW_LINKS) || !previous.equals(StorageFiles.digest(pending)))
            throw new IOException("Conflicting creation receipt");
        Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE);
        if (!previous.equals(StorageFiles.digest(target))) throw new IOException("Damaged creation receipt");
        var index = CLOSED.computeIfAbsent(storage, ignored -> new LinkedHashMap<>());
        index.put(target, entry.closed);
        trim(storage, System.currentTimeMillis());
    }

    // One per-world budget for both kinds of closed operations. Pending repairs never enter either index.
    static void trim(ServerMapStorage storage, long now) throws IOException {
        var index = CLOSED.computeIfAbsent(storage, ignored -> new LinkedHashMap<>());
        var edits = DeploymentTransactionJournal.closed(storage);
        while (!index.isEmpty() || !edits.isEmpty()) {
            boolean edit = index.isEmpty() || !edits.isEmpty()
                    && edits.values().iterator().next() < index.values().iterator().next();
            var head = (edit ? edits : index).entrySet().iterator().next();
            if (index.size() + edits.size() <= 4096 && now - head.getValue() < RETENTION) break;
            if (edit) {
                DeploymentTransactionJournal.evict(storage, head.getKey(), head.getValue());
                continue;
            }
            var record = read(storage, head.getKey());
            if (record.entry.closed == 0 || record.entry.closed != head.getValue()) throw new IOException("Changed result");
            Files.delete(head.getKey());
            index.remove(head.getKey());
        }
    }

    static DeploymentResult status(ServerPlayer player, RoomId room, UUID operation, String digest) throws IOException {
        var storage = ServerMapStorage.get(player.server);
        var path = file(storage, player.getUUID(), operation, ".result");
        StorageFiles.checkPath(path);
        if (Files.notExists(path, NOFOLLOW_LINKS)) {
            var pending = file(storage, player.getUUID(), operation, ".pending");
            if (Files.notExists(pending, NOFOLLOW_LINKS))
                return DeploymentResult.fail(DeploymentTransactionJournal.exists(storage, player.getUUID(), operation)
                        ? "replay" : "unknown_result");
            path = pending;
        }
        var entry = read(storage, path).entry;
        if (!entry.world.equals(ToolWorldIdentity.get(player.server)) || !entry.player.equals(player.getUUID()))
            return DeploymentResult.fail("unknown_result");
        if (entry.version == 2 && !player.serverLevel().dimension().location().toString().equals(entry.dimension))
            return DeploymentResult.fail("denied");
        if (!entry.operation.equals(operation) || !entry.mode.equals(room.gameType())
                || !entry.name.equals(room.mapName()) || !entry.digest.equals(digest)) return DeploymentResult.fail("replay");
        if (entry.closed == 0 || path.getFileName().toString().endsWith(".pending"))
            return DeploymentResult.fail("recovery_required");
        if (System.currentTimeMillis() - entry.closed >= RETENTION) return DeploymentResult.fail("unknown_result");
        return entry.error.isEmpty() ? new DeploymentResult(room, entry.revision, "") : DeploymentResult.fail(entry.error);
    }

    private static String hash(String value) {
        return DeploymentFrame.digest(value.getBytes(StandardCharsets.UTF_8));
    }

    private static void force(Path file) throws IOException {
        StorageFiles.checkPath(file);
        try (var channel = FileChannel.open(file, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) { channel.force(true); }
    }

    private void write() throws IOException {
        String encoded = JSON.toJson(new Checked(entry, hash(JSON.toJson(entry))));
        if (encoded.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) throw new IOException("Oversized creation record");
        StorageFiles.checkPath(pending);
        Files.createDirectories(pending.getParent());
        Path temp = Files.createTempFile(pending.getParent(), ".creation-", ".tmp");
        try {
            Files.writeString(temp, encoded, StandardOpenOption.WRITE, NOFOLLOW_LINKS);
            force(temp);
            if (previous == null ? !Files.notExists(pending, NOFOLLOW_LINKS) : !previous.equals(StorageFiles.digest(pending)))
                throw new IOException("Creation record unexpectedly changed");
            Files.move(temp, pending, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            previous = hash(encoded);
            if (!previous.equals(StorageFiles.digest(pending))) throw new IOException("Unverified creation journal");
        } finally { Files.deleteIfExists(temp); }
    }

    static DeploymentCreationJournal read(ServerMapStorage storage, Path file) throws IOException {
        StorageFiles.checkPath(file);
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES)
            throw new IOException("Invalid creation record " + file);
        String encoded = Files.readString(file);
        var checked = JSON.fromJson(encoded, Checked.class);
        var e = checked.entry();
        var intent = new DeploymentCreationJournal(storage, e);
        if (e.version != 1 && e.version != 2
                || e.version == 1 && (e.provider != null || e.fingerprint != null || e.dimension != null || e.schema != null)
                || e.version == 2 && (e.provider == null || e.provider.isBlank() || e.schema == null || e.schema < 1
                || e.dimension == null || e.dimension.isBlank() || e.fingerprint == null || !e.fingerprint.matches("[0-9a-f]{64}"))
                || !encoded.equals(JSON.toJson(checked)) || !checked.hash().equals(hash(JSON.toJson(e)))
                || e.player == null || e.world == null || e.operation == null || e.claim == null
                || e.mode.isBlank() || e.name.isBlank() || e.teams.size() > 512 || e.sealed.size() > 512
                || !e.digest.matches("[0-9a-f]{64}") || !(file.equals(intent.pending) || file.equals(intent.receipt()))
                || e.closed != 0 && e.error.isEmpty() && !e.revision.matches("[0-9a-f]{64}"))
            throw new IOException("Corrupt creation record " + file);
        intent.previous = hash(encoded);
        return intent;
    }

    private void validatePending(MinecraftServer server) throws IOException {
        if (entry.version != 2) throw new IOException("Unresolved legacy creation requires its original host");
        var descriptor = ModeModules.catalog().deploymentProvider(entry.mode)
                .orElseThrow(() -> new IOException("Missing creation provider")).descriptor();
        if (!entry.world.equals(ToolWorldIdentity.get(server)) || !descriptor.mode().equals(entry.mode)
                || !descriptor.id().toString().equals(entry.provider) || descriptor.version() != entry.schema
                || !descriptor.fingerprint().equals(entry.fingerprint)
                || server.levelKeys().stream().noneMatch(k -> k.location().toString().equals(entry.dimension)))
            throw new IOException("Changed creation registration, world or dimension");
        StorageFiles.checkPath(destination());
        if (!previous.equals(StorageFiles.digest(pending))) throw new IOException("Creation record was replaced");
    }

    void rollback(MinecraftServer server) throws IOException {
        if (entry.closed != 0) throw new IOException("Creation already decided");
        validatePending(server);
        for (String name : entry.teams) {
            // A persisted name alone cannot prove that a team still belongs to this abandoned constructor.
            if (server.getScoreboard().getPlayerTeam(name) != null)
                throw new IOException("Check ownership before recovering scoreboard team " + name);
        }
        quarantine(destination());
        finish(DeploymentResult.fail("create_failed"));
    }

    static void checkOverlap(ServerMapStorage storage, Set<RoomId> rooms) throws IOException {
        var root = root(storage);
        StorageFiles.checkPath(root);
        if (Files.notExists(root, NOFOLLOW_LINKS)) return;
        try (var files = Files.newDirectoryStream(root, "*.pending")) {
            for (var path : files) {
                var entry = read(storage, path).entry;
                if (rooms.contains(RoomId.of(entry.mode, entry.name)))
                    throw new IOException("Creation and deployment recovery overlap at " + path);
            }
        }
    }

    /** Called after storage registration and before the map reader. Missing providers never cause deletion. */
    public static void recover(MinecraftServer server) {
        var storage = ServerMapStorage.get(server);
        var root = root(storage);
        try {
            StorageFiles.checkPath(root);
            if (Files.notExists(root, NOFOLLOW_LINKS)) return;
            List<Path> files;
            try (var stream = Files.list(root)) { files = stream.limit(4609).toList(); }
            if (files.size() > 4608) throw new IOException("Creation log count exceeds inspection limit");
            var ordered = new ArrayList<Map.Entry<Path, Long>>();
            for (Path path : files) {
                if (!path.getFileName().toString().endsWith(".result")) continue;
                var intent = read(storage, path);
                if (intent.entry.closed <= 0) throw new IOException("Undecided result " + path);
                ordered.add(Map.entry(path, intent.entry.closed));
            }
            ordered.sort(Map.Entry.comparingByValue());
            var index = new LinkedHashMap<Path, Long>();
            ordered.forEach(e -> index.put(e.getKey(), e.getValue()));
            CLOSED.put(storage, index);
            trim(storage, System.currentTimeMillis());
            for (Path path : files) {
                if (!path.getFileName().toString().endsWith(".pending")) continue;
                var intent = read(storage, path);
                try {
                    if (intent.entry.closed != 0) {
                        intent.validatePending(server);
                        if (intent.entry.error.isEmpty() && (intent.entry.sealed.isEmpty()
                                || !intent.entry.sealed.equals(manifest(intent.destination()))))
                            throw new IOException("Committed creation files changed before recovery");
                        intent.rotate();
                    }
                    else intent.rollback(server);
                } catch (Exception failure) {
                    storage.blockManagement(intent.entry.mode);
                    LogUtils.getLogger().error("recovery_required: creation {}/{} ({}, {}) at {}", intent.entry.mode,
                            intent.entry.name, intent.entry.closed == 0 ? "PREPARED" : "COMMITTED",
                            intent.entry.operation, path, failure);
                }
            }
        } catch (Exception failure) {
            storage.blockAllManagement("Cannot inspect creation log at " + root);
            LogUtils.getLogger().error("Creation recovery requires manual inspection", failure);
        }
    }
}
