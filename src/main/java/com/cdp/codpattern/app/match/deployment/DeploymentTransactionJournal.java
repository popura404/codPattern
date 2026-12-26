package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.deployment.api.DeploymentView;
import com.cdp.codpattern.app.match.management.MapManagementJournal;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.cdp.codpattern.network.map.DeploymentFrame;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import static com.cdp.codpattern.app.match.deployment.DeploymentCommitService.Stage;
import static com.cdp.codpattern.app.match.deployment.DeploymentResult.fail;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * PREPARED is immutable. An atomic COMMITTED receipt, bound to that exact preparation, is the
 * sole forward decision. Never infer a rollback from a failed read of a possible decision.
 * The receipt is exempt from eviction until the verified pending record is gone.
 */
public final class DeploymentTransactionJournal {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int MAX_RECORD = 128 << 20;
    private static final int MAX_RECEIPT = 64 << 10;
    private static final long RETENTION = 86_400_000L;
    private static final Map<ServerMapStorage, LinkedHashMap<Path, Long>> CLOSED = new WeakHashMap<>();

    private record Key(int version, UUID world, UUID player, UUID operation, UUID transaction,
                       RoomId room, String dimension, String digest) {}
    private record Image(boolean present, String text, String hash) {
        static Image of(String value) { return new Image(true, value, sha(value)); }
        void validate() throws IOException {
            if (!sha(text).equals(hash) || !present && !text.isEmpty()) throw new IOException("Bad file image");
        }
    }
    private record Resource(String id, Image before, Image after) {}
    private record Intent(Key key, String state, int recoveryCodec, String provider, int schema,
                          String fingerprint, String owner, String directory, String baseline,
                          List<Resource> files) {}
    private record Decision(Key key, String preparation, String state, long closed, String revision) {
        boolean committed() { return "COMMITTED".equals(state); }
        DeploymentResult result() {
            return committed() ? new DeploymentResult(key.room, revision, "") : fail("save_failed");
        }
    }
    enum Boundary { BEFORE_PREPARE, BEFORE_DECISION, COMMITTED, BEFORE_CLEANUP, CLEANED }
    @FunctionalInterface interface Fault { void at(Boundary boundary) throws IOException; }

    private final ServerMapStorage storage;
    private final Intent intent;
    private final Path pending, receipt;
    private final String checksum;

    private DeploymentTransactionJournal(ServerMapStorage storage, Intent intent, String checksum) {
        this.storage = storage;
        this.intent = intent;
        this.checksum = checksum;
        var k = intent.key;
        pending = path(storage, k.player, k.operation, ".pending");
        receipt = path(storage, k.player, k.operation, ".result");
    }

    private static Path root(ServerMapStorage storage) {
        return storage.paths().metadata().resolve("deployment-v2/transactions");
    }

    private static Path path(ServerMapStorage storage, UUID player, UUID operation, String suffix) {
        return root(storage).resolve(player + "-" + operation + suffix);
    }

    static boolean exists(ServerMapStorage storage, UUID player, UUID operation) throws IOException {
        StorageFiles.checkPath(root(storage));
        return !Files.notExists(path(storage, player, operation, ".pending"), NOFOLLOW_LINKS)
                || !Files.notExists(path(storage, player, operation, ".result"), NOFOLLOW_LINKS);
    }

    private static String sha(String text) {
        return DeploymentFrame.digest(text.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean hash(String text) {
        return text != null && text.matches("[a-f0-9]{64}");
    }

    private static String encode(Object value, int max) throws IOException {
        var text = JSON.toJson(value);
        if (text.getBytes(StandardCharsets.UTF_8).length > max - 65) throw new IOException("Record exceeds limit");
        return sha(text) + "\n" + text;
    }

    private static String read(Path file, int max) throws IOException {
        StorageFiles.checkPath(file);
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) > max)
            throw new IOException("Invalid journal file " + file);
        var text = Files.readString(file);
        if (text.length() < 66 || text.charAt(64) != '\n' || !text.substring(0, 64).equals(sha(text.substring(65))))
            throw new IOException("Journal checksum mismatch at " + file);
        return text;
    }

    /** Stage outside map directories. Recheck identity immediately before the atomic rename. */
    private static void write(ServerMapStorage storage, Path target, String text, String before) throws IOException {
        StorageFiles.checkPath(root(storage));
        Files.createDirectories(root(storage));
        Path temp = Files.createTempFile(root(storage), ".stage-", ".tmp");
        try {
            Files.writeString(temp, text, StandardOpenOption.WRITE, NOFOLLOW_LINKS);
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) { channel.force(true); }
            StorageFiles.checkPath(target);
            if (before == null) {
                if (!Files.notExists(target, NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(target.toString());
            } else {
                if (!Files.isRegularFile(target, NOFOLLOW_LINKS) || !before.equals(StorageFiles.digest(target)))
                    throw new IOException("Changed file " + target);
                // A writable directory alone does not confer permission to overwrite a read-only map.
                try (var ignored = Files.newByteChannel(target, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) { }
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            if (!sha(text).equals(StorageFiles.digest(target))) throw new IOException("Write verification failed " + target);
        } finally { Files.deleteIfExists(temp); }
    }

    private static void checkKey(ServerMapStorage storage, Path file, Key k, String suffix) throws IOException {
        if (k.version != 2 || k.transaction == null || k.player == null || k.world == null || k.operation == null
                || k.room == null || k.dimension.isBlank() || !hash(k.digest)
                || !file.equals(path(storage, k.player, k.operation, suffix)))
            throw new IOException("Invalid operation identity " + file);
    }

    private static Decision decision(ServerMapStorage storage, Path file) throws IOException {
        String text = read(file, MAX_RECEIPT);
        var d = JSON.fromJson(text.substring(65), Decision.class);
        checkKey(storage, file, d.key, ".result");
        if (!text.equals(encode(d, MAX_RECEIPT)) || d.closed <= 0 || !hash(d.preparation)
                || (d.committed() ? !hash(d.revision) : !"ROLLED_BACK".equals(d.state) || !d.revision.isEmpty()))
            throw new IOException("Invalid transaction decision " + file);
        return d;
    }

    private Decision decision() throws IOException {
        if (Files.notExists(receipt, NOFOLLOW_LINKS)) return null;
        var d = decision(storage, receipt);
        if (!d.key.equals(intent.key) || !d.preparation.equals(checksum))
            throw new IOException("Unrelated transaction decision " + receipt);
        return d;
    }

    private Decision decide(String revision) throws IOException {
        var d = new Decision(intent.key, checksum, revision.isEmpty() ? "ROLLED_BACK" : "COMMITTED",
                System.currentTimeMillis(), revision);
        if (!checksum.equals(StorageFiles.digest(pending))) throw new IOException("Preparation changed");
        write(storage, receipt, encode(d, MAX_RECEIPT), null);
        return d;
    }

    static LinkedHashMap<Path, Long> closed(ServerMapStorage storage) {
        return CLOSED.computeIfAbsent(storage, ignored -> new LinkedHashMap<>());
    }

    static void evict(ServerMapStorage storage, Path path, long timestamp) throws IOException {
        var d = decision(storage, path);
        if (d.closed != timestamp || !Files.notExists(path(storage, d.key.player, d.key.operation, ".pending"), NOFOLLOW_LINKS))
            throw new IOException("Unresolved or changed result");
        Files.delete(path);
        closed(storage).remove(path);
    }

    private void cleanup(Decision d) throws IOException {
        if (!d.equals(decision()) || !checksum.equals(StorageFiles.digest(pending)))
            throw new IOException("Changed record during cleanup");
        Files.delete(pending);
        closed(storage).put(receipt, d.closed);
        DeploymentCreationJournal.trim(storage, System.currentTimeMillis());
    }

    static DeploymentResult status(ServerPlayer player, RoomId room, UUID operation, String digest) {
        if (player == null || room == null || operation == null || !hash(digest) || !player.server.isSameThread()
                || !DeploymentSources.allows(DeploymentSessionService.find(player), room.gameType(), Access.SAVE))
            return fail("denied");
        var storage = ServerMapStorage.get(player.server);
        try {
            var id = player.getUUID();
            var receipt = path(storage, id, operation, ".result");
            StorageFiles.checkPath(receipt);
            if (Files.notExists(receipt, NOFOLLOW_LINKS)) {
                if (exists(storage, id, operation)) return fail("recovery_required");
                for (String suffix : List.of(".pending", ".result")) {
                    var creation = DeploymentCreationJournal.file(storage, id, operation, suffix);
                    StorageFiles.checkPath(creation);
                    if (!Files.notExists(creation, NOFOLLOW_LINKS)) return fail("replay");
                }
                return fail("unknown_result");
            }
            var d = decision(storage, receipt);
            if (!d.key.world.equals(ToolWorldIdentity.get(player.server))
                    || !d.key.dimension.equals(player.serverLevel().dimension().location().toString()))
                return fail("denied");
            if (!d.key.room.equals(room) || !d.key.digest.equals(digest)) return fail("replay");
            if (System.currentTimeMillis() - d.closed >= RETENTION
                    && Files.notExists(path(storage, id, operation, ".pending"), NOFOLLOW_LINKS))
                return fail("unknown_result");
            return d.result();
        } catch (IOException | RuntimeException e) {
            LOG.error("Cannot verify deployment result {}", operation, e);
            return fail("recovery_required");
        }
    }

    static DeploymentTransactionJournal begin(ServerMapStorage storage, ServerPlayer player, UUID operation,
            String digest, DeploymentView view, DeploymentPublication publication) throws IOException {
        var room = view.room();
        var descriptor = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow().descriptor();
        var registration = storage.migration().registration(room.gameType());
        var key = new Key(2, DeploymentCreationJournal.durableWorld(player.server, storage), player.getUUID(),
                operation, UUID.randomUUID(), room, view.dimension(), digest);
        var entry = new Intent(key, "PREPARED", 1, descriptor.id().toString(), descriptor.version(), view.fingerprint(),
                registration.owner(), registration.directory(), view.revision(),
                List.of(new Resource("definition", Image.of(publication.original()), Image.of(publication.updated()))));
        var text = encode(entry, MAX_RECORD);
        var journal = new DeploymentTransactionJournal(storage, entry, sha(text));
        checkKey(storage, journal.pending, key, ".pending");
        if (!journal.validate(player.server).equals(publication.path())
                || !entry.files.get(0).before.hash.equals(StorageFiles.digest(publication.path()))
                || exists(storage, key.player, operation)) throw new IOException("Unexpected publication source");
        write(storage, journal.pending, text, null);
        return journal;
    }

    private Path validate(MinecraftServer server) throws IOException {
        var k = intent.key;
        var room = k.room;
        var registration = storage.migration().registration(room.gameType());
        var descriptor = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow().descriptor();
        if (!k.world.equals(ToolWorldIdentity.get(server)) || !intent.state.equals("PREPARED")
                || intent.recoveryCodec != 1 || !intent.owner.equals(registration.owner())
                || !intent.directory.equals(registration.directory()) || !room.gameType().equals(descriptor.mode())
                || !intent.provider.equals(descriptor.id().toString()) || intent.schema != descriptor.version()
                || !intent.fingerprint.equals(descriptor.fingerprint()) || !hash(intent.baseline)
                || intent.files.size() != 1 || !intent.files.get(0).id.equals("definition"))
            throw new IOException("Changed deployment registration " + room);
        var file = intent.files.get(0);
        for (var image : List.of(file.before, file.after)) {
            image.validate();
            if (!image.present || !room.mapName().equals(registration.readDefinition(image.text).get("mapName").getAsString()))
                throw new IOException("Changed file identity " + room);
        }
        return storage.paths().map(registration.directory(), room.mapName()).resolve("map.json");
    }

    private void reconcile(MinecraftServer server, boolean forward) throws IOException {
        var path = validate(server);
        var resource = intent.files.get(0);
        var target = forward ? resource.after : resource.before;
        var expected = forward ? resource.before : resource.after;
        StorageFiles.checkPath(path);
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Missing definition " + path);
        var actual = StorageFiles.digest(path);
        if (actual.equals(target.hash)) return;
        if (!actual.equals(expected.hash)) throw new IOException("Preserving unrelated change " + path);
        write(storage, path, target.text, expected.hash);
    }

    static DeploymentResult commit(ServerMapStorage storage, ServerMapStorage.ManagementReservation reservation,
            ServerPlayer player, UUID operation, String digest, DeploymentView view, DeploymentPublication file,
            DeploymentReplacement replacement, DeploymentCommitService.Checkpoint checkpoint) {
        return commit(storage, reservation, player, operation, digest, view, file, replacement, checkpoint, at -> {});
    }

    static DeploymentResult commit(ServerMapStorage storage, ServerMapStorage.ManagementReservation reservation,
            ServerPlayer player, UUID operation, String digest, DeploymentView view, DeploymentPublication file,
            DeploymentReplacement replacement, DeploymentCommitService.Checkpoint checkpoint, Fault fault) {
        var room = view.room();
        var old = status(player, room, operation, digest);
        if (!old.error().equals("unknown_result")) return old;
        // A still-present expired receipt is no longer queryable. It must not authorize another write.
        try {
            if (exists(storage, player.getUUID(), operation)) return fail("unknown_result");
        } catch (IOException failure) {
            return fail("recovery_required");
        }
        if (!storage.managementReserved(room.gameType()) || !view.blocked().isEmpty()
                || !view.dimension().equals(player.serverLevel().dimension().location().toString())
                || !view.revision().equals(MapManagementService.revision(player.server, room))) return fail("stale");
        DeploymentTransactionJournal journal = null;
        try {
            fault.at(Boundary.BEFORE_PREPARE);
            journal = begin(storage, player, operation, digest, view, file);
            replacement.prepare();
            checkpoint.at(Stage.PREPARED);
            if (!view.revision().equals(MapManagementService.revision(player.server, room)))
                throw new IOException("Source changed during preparation");
            checkpoint.at(Stage.BEFORE_WRITE);
            write(storage, file.path(), file.updated(), journal.intent.files.get(0).before.hash);
            checkpoint.at(Stage.PUBLISHED);
            file.verify();
            replacement.swap();
            checkpoint.at(Stage.SWAPPED);
            replacement.transfer();
            checkpoint.at(Stage.TRANSFERRED);
            replacement.verify();
            file.verify();
            var revision = MapManagementService.revision(player.server, room);
            if (!hash(revision)) throw new IOException("Unconfirmed deployment " + room);
            fault.at(Boundary.BEFORE_DECISION);
            var result = journal.decide(revision);
            fault.at(Boundary.COMMITTED);
            fault.at(Boundary.BEFORE_CLEANUP);
            journal.cleanup(result);
            fault.at(Boundary.CLEANED);
            return result.result();
        } catch (IOException | RuntimeException | LinkageError failure) {
            try {
                if (journal == null) {
                    if (exists(storage, player.getUUID(), operation)) throw new IOException("Unverified preparation");
                    return fail("save_failed");
                }
                var decision = journal.decision();
                if (decision != null) {
                    if (!Files.notExists(journal.pending, NOFOLLOW_LINKS)) reservation.unresolved();
                    LOG.warn("Transaction {} already decided, verify cleanup on restart", operation, failure);
                    return decision.result();
                }
                replacement.restore();
                journal.reconcile(player.server, false);
                journal.cleanup(journal.decide(""));
                LOG.warn("Deployment {} rolled back: {}", operation, failure.toString());
                return fail("save_failed");
            } catch (IOException | RuntimeException | LinkageError recovery) {
                reservation.unresolved();
                failure.addSuppressed(recovery);
                LOG.error("Deployment {} for {} requires recovery", operation, room, failure);
                return fail("recovery_required");
            }
        }
    }

    static DeploymentTransactionJournal load(ServerMapStorage storage, Path file) throws IOException {
        var text = read(file, MAX_RECORD);
        var intent = JSON.fromJson(text.substring(65), Intent.class);
        checkKey(storage, file, intent.key, ".pending");
        if (!text.equals(encode(intent, MAX_RECORD))) throw new IOException("Malformed preparation " + file);
        return new DeploymentTransactionJournal(storage, intent, sha(text));
    }

    void recoverOne(MinecraftServer server) throws IOException {
        if (!checksum.equals(StorageFiles.digest(pending))) throw new IOException("Damaged preparation " + pending);
        var d = decision();
        reconcile(server, d != null && d.committed());
        cleanup(d == null ? decide("") : d);
    }

    private static void checkOverlap(ServerMapStorage storage, Set<RoomId> rooms) throws IOException {
        var root = storage.paths().metadata();
        DeploymentCreationJournal.checkOverlap(storage, rooms);
        for (var room : rooms) {
            var file = root.resolve("deployment").resolve(sha(room.encode()) + ".pending");
            StorageFiles.checkPath(file);
            if (!Files.notExists(file, NOFOLLOW_LINKS)) throw new IOException("V1 overlap at " + room);
        }
        Path directory = root.resolve("management");
        StorageFiles.checkPath(directory);
        if (Files.notExists(directory, NOFOLLOW_LINKS)) return;
        try (var stream = Files.newDirectoryStream(directory, "*.json")) {
            for (var file : stream) {
                StorageFiles.checkPath(file);
                if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) > 1 << 20)
                    throw new IOException("Unsafe management record " + file);
                var op = JSON.fromJson(Files.readString(file), MapManagementJournal.Operation.class);
                if (rooms.contains(RoomId.of(op.mode, op.oldName))
                        || op.newName != null && rooms.contains(RoomId.of(op.mode, op.newName)))
                    throw new IOException("Management overlap at " + file);
            }
        }
    }

    /** A malformed or overlapping inventory cannot be replayed in an arbitrary order. */
    public static boolean recover(MinecraftServer server) {
        var storage = ServerMapStorage.get(server);
        var directory = root(storage);
        try {
            StorageFiles.checkPath(directory);
            if (Files.notExists(directory, NOFOLLOW_LINKS)) return true;
            List<Path> files;
            try (var stream = Files.list(directory)) { files = stream.limit(5121).toList(); }
            if (files.size() > 5120) throw new IOException("Transaction inventory exceeds limit");
            var pending = new ArrayList<Path>();
            var rooms = new HashSet<RoomId>();
            var results = new ArrayList<Map.Entry<Path, Long>>();
            for (var path : files) {
                String name = path.getFileName().toString();
                if (name.endsWith(".pending")) {
                    if (!rooms.add(load(storage, path).intent.key.room)) throw new IOException("Duplicate target " + path);
                    pending.add(path);
                } else if (name.endsWith(".result")) {
                    var d = decision(storage, path);
                    if (!d.key.world.equals(ToolWorldIdentity.get(server))) throw new IOException("Wrong world " + path);
                    if (Files.notExists(path(storage, d.key.player, d.key.operation, ".pending"), NOFOLLOW_LINKS))
                        results.add(Map.entry(path, d.closed));
                }
            }
            if (!rooms.isEmpty()) checkOverlap(storage, rooms);
            results.sort(Map.Entry.comparingByValue());
            var index = closed(storage);
            index.clear();
            results.forEach(e -> index.put(e.getKey(), e.getValue()));
            for (var path : pending) {
                var journal = load(storage, path);
                var k = journal.intent.key;
                try { journal.recoverOne(server); }
                catch (Exception | LinkageError e) {
                    storage.blockManagement(k.room.gameType());
                    LOG.error("Transaction {} for {} remains isolated. Check provider and file hashes at {}",
                            k.transaction, k.room, path, e);
                }
            }
            DeploymentCreationJournal.trim(storage, System.currentTimeMillis());
            return true;
        } catch (Exception | LinkageError e) {
            storage.blockAllManagement("Inspect deployment journal collisions or corruption under " + directory);
            LOG.error("Skipping uncertain recovery operations", e);
            return false;
        }
    }
}
