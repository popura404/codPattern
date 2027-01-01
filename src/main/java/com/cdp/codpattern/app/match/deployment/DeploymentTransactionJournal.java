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
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import java.io.IOException;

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
    private static final Map<ServerMapStorage, Deferred> DEFERRED = new WeakHashMap<>();
    private static final int MAX_FILES = 16;
    private static final int MAX_BLOCKS = 256;

    private record Key(int version, UUID world, UUID player, UUID operation, UUID transaction,
                       RoomId room, String dimension, String digest) {}
    private record Image(boolean present, String text, String hash) {
        static Image of(String value) { return new Image(true, value, sha(value)); }
        static Image of(Optional<String> value) {
            return value.map(Image::of).orElseGet(() -> new Image(false, "", sha("")));
        }
        void validate() throws IOException {
            if (!sha(text).equals(hash) || !present && !text.isEmpty()) throw new IOException("Bad file image");
        }
    }
    private record Resource(String id, Image before, Image after) {}
    private record Extension(String registration, List<DeploymentBlocks.Change> blocks) {}
    private record Intent(Key key, String state, int recoveryCodec, String provider, int schema,
                          String fingerprint, String owner, String directory, String baseline,
                          List<Resource> files, Extension extension) {
        List<DeploymentBlocks.Change> blocks() { return extension == null ? List.of() : extension.blocks; }
    }
    private record Cell(String dimension, int x, int y, int z) {
        Cell(DeploymentBlocks.Change c) { this(c.dimension(), c.x(), c.y(), c.z()); }
    }
    private record Ticket(Key key, String checksum, Path path, boolean applied, boolean forward,
                          List<DeploymentBlocks.Change> blocks) {}
    // Never retain the server, storage or the potentially large file images in the retry queue.
    private static final class Deferred {
        final Map<Cell, UUID> cells = new HashMap<>();
        final LinkedHashMap<UUID, Ticket> waiting = new LinkedHashMap<>();
    }
    private record Decision(Key key, String preparation, String state, long closed, String revision) {
        boolean committed() { return "COMMITTED".equals(state); }
        DeploymentResult result() {
            return committed() ? new DeploymentResult(key.room, revision, "") : fail("save_failed");
        }
    }
    enum Boundary { BEFORE_PREPARE, BEFORE_FILE, AFTER_FILE, BEFORE_WORLD, AFTER_WORLD,
        BEFORE_DECISION, COMMITTED, BEFORE_CLEANUP, CLEANED }
    @FunctionalInterface interface Fault { void at(Boundary boundary) throws IOException; }

    private final ServerMapStorage storage;
    private final Intent intent;
    private final Path pending, receipt;
    private final String checksum;
    private boolean attemptedWorld;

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
        write(storage,target,text,before,null);
    }

    private static void write(ServerMapStorage storage, Path target, String text, String before, Path staged) throws IOException {
        StorageFiles.checkPath(root(storage));
        if (staged == null) Files.createDirectories(root(storage));
        Path temp = staged == null ? Files.createTempFile(root(storage), ".stage-", ".tmp") : staged;
        try {
            if (staged == null) DeploymentStaging.force(temp,text);
            else if (!temp.getParent().equals(root(storage)) || !Files.isRegularFile(temp,NOFOLLOW_LINKS)
                    || !sha(text).equals(StorageFiles.digest(temp))) throw new IOException("Staged data changed");
            StorageFiles.checkPath(target);
            if (before == null) {
                if (!Files.notExists(target, NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(target.toString());
            } else {
                if (!Files.isRegularFile(target, NOFOLLOW_LINKS) || !before.equals(StorageFiles.digest(target)))
                    throw new IOException("Changed file " + target);
                // A writable directory alone does not confer permission to overwrite a read-only map.
                try (var ignored = Files.newByteChannel(target, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) { }
            }
            if (before == null && !target.getParent().equals(root(storage))) {
                // ATOMIC_MOVE may replace even without REPLACE_EXISTING. Link the forced inode
                // exclusively for an absent attachment. Unsupported file systems fail closed.
                Files.createLink(target, temp);
            } else {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!sha(text).equals(StorageFiles.digest(target))) throw new IOException("Write verification failed " + target);
        } finally { if (staged == null) Files.deleteIfExists(temp); }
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
        return begin(storage, player, operation, digest, view, publication, DeploymentResourcesPlan.empty());
    }

    static DeploymentTransactionJournal begin(ServerMapStorage storage, ServerPlayer player, UUID operation,
            String digest, DeploymentView view, DeploymentPublication publication, DeploymentResourcesPlan plan)
            throws IOException {
        var room = view.room();
        var descriptor = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow().descriptor();
        var registration = storage.migration().registration(room.gameType());
        var key = new Key(2, DeploymentCreationJournal.durableWorld(player.server, storage), player.getUUID(),
                operation, UUID.randomUUID(), room, view.dimension(), digest);
        var files = new ArrayList<Resource>();
        files.add(new Resource("definition", Image.of(publication.original()), Image.of(publication.updated())));
        Extension extension = null;
        if (!plan.after().isEmpty() || !plan.blocks().isEmpty()) {
            var paths = DeploymentResourcesPlan.paths(room.gameType());
            if (paths.size() >= MAX_FILES || plan.after().size() >= MAX_FILES || plan.blocks().size() > MAX_BLOCKS)
                throw new IOException("Deployment resource limit exceeded");
            for (var id : new TreeSet<>(plan.after().keySet())) {
                if (!paths.containsKey(id) || !paths.get(id).equals(plan.paths().get(id)) || !plan.before().containsKey(id))
                    throw new IOException("Unregistered file " + id);
                files.add(new Resource(id, Image.of(plan.before().get(id)), Image.of(plan.after().get(id))));
            }
            extension = new Extension(registryHash(paths), List.copyOf(plan.blocks()));
        }
        var entry = new Intent(key, "PREPARED", extension == null ? 1 : 2, descriptor.id().toString(),
                descriptor.version(), view.fingerprint(), registration.owner(), registration.directory(),
                view.revision(), List.copyOf(files), extension);
        var text = encode(entry, MAX_RECORD);
        var journal = new DeploymentTransactionJournal(storage, entry, sha(text));
        checkKey(storage, journal.pending, key, ".pending");
        var targets = journal.validate(player.server);
        if (!targets.get(0).equals(publication.path()) || exists(storage, key.player, operation))
            throw new IOException("Unexpected publication source");
        journal.verifyFiles(targets, false);
        journal.verifyWorld(player.server, false);
        var deferred = DEFERRED.get(storage);
        if (deferred != null) for (var change : entry.blocks())
            if (deferred.cells.containsKey(new Cell(change))) throw new IOException("Deployment block reserved");
        write(storage, journal.pending, text, null);
        return journal;
    }

    private static String registryHash(Map<String, String> paths) {
        return sha(JSON.toJson(new TreeMap<>(paths)));
    }

    // Neither a client path nor a literal path from a journal is used as a write destination.
    private static Path resolve(Path directory, String name) throws IOException {
        if (name == null || name.isBlank() || name.contains("\\") || name.contains(":") || name.startsWith("/"))
            throw new IOException("Invalid attachment path");
        for (String part : name.split("/", -1)) {
            String lower = part.toLowerCase(Locale.ROOT);
            if (part.isBlank() || part.equals(".") || part.equals("..") || part.endsWith(".") || part.endsWith(" ")
                    || lower.endsWith(".tmp") || lower.endsWith(".pending") || lower.endsWith(".result")
                    || lower.equals(".deployment-claim") || lower.startsWith(".stage-"))
                throw new IOException("Unsafe attachment name " + name);
        }
        var target = directory.resolve(name).normalize();
        if (!target.startsWith(directory) || target.equals(directory)) throw new IOException("Path leaves map");
        StorageFiles.checkPath(target);
        return target;
    }

    private List<Path> validate(MinecraftServer server) throws IOException {
        var k = intent.key;
        var room = k.room;
        var registration = storage.migration().registration(room.gameType());
        var descriptor = ModeModules.catalog().deploymentProvider(room.gameType()).orElseThrow().descriptor();
        if (!k.world.equals(ToolWorldIdentity.get(server)) || !intent.state.equals("PREPARED")
                || server.levelKeys().stream().noneMatch(level -> level.location().toString().equals(k.dimension))
                || !intent.owner.equals(registration.owner()) || !intent.directory.equals(registration.directory())
                || !room.gameType().equals(descriptor.mode()) || !intent.provider.equals(descriptor.id().toString())
                || intent.schema != descriptor.version() || !intent.fingerprint.equals(descriptor.fingerprint())
                || !hash(intent.baseline) || intent.files.isEmpty() || intent.files.size() > MAX_FILES
                || !intent.files.get(0).id.equals("definition")
                || intent.recoveryCodec != (intent.extension == null ? 1 : 2))
            throw new IOException("Changed deployment registration " + room);
        var directory = storage.paths().map(registration.directory(), room.mapName());
        var paths = intent.extension == null ? Map.<String,String>of() : DeploymentResourcesPlan.paths(room.gameType());
        if (paths.size() >= MAX_FILES || intent.extension != null && !registryHash(paths).equals(intent.extension.registration))
            throw new IOException("Attachment registration changed");
        var destinations = new ArrayList<Path>();
        var names = new HashSet<String>();
        for (var file : intent.files) {
            boolean main = destinations.isEmpty();
            String name = main ? "map.json" : paths.get(file.id);
            var destination = resolve(directory, name);
            if (!names.add(name.toLowerCase(Locale.ROOT))) throw new IOException("Duplicate file " + name);
            for (var image : List.of(file.before, file.after)) {
                image.validate();
                if (main && (!image.present || !room.mapName().equals(
                        registration.readDefinition(image.text).get("mapName").getAsString())))
                    throw new IOException("Changed file identity " + room);
            }
            destinations.add(destination);
        }
        validateBlocks(intent);
        return destinations;
    }

    private static void validateBlocks(Intent entry) throws IOException {
        if (entry.blocks().size() > MAX_BLOCKS) throw new IOException("Block limit exceeded");
        if (entry.blocks().isEmpty()) return;
        var spec = ModeModules.catalog().deploymentProvider(entry.key.room.gameType()).orElseThrow()
                .resources().orElseThrow(() -> new IOException("Missing resource declaration"));
        var registered = DeploymentBlocks.registered(spec);
        var cells = new HashSet<Cell>();
        for (var c : entry.blocks()) {
            if (!registered.contains(c.before()) || !registered.contains(c.after()))
                throw new IOException("Unregistered block image");
            if (!entry.key.dimension.equals(c.dimension()) || c.owner().isBlank() || !cells.add(new Cell(c)))
                throw new IOException("Invalid deployment block " + new Cell(c));
        }
    }

    private static boolean matches(Path target, Image image) throws IOException {
        StorageFiles.checkPath(target);
        if (!image.present) return Files.notExists(target, NOFOLLOW_LINKS);
        return Files.isRegularFile(target, NOFOLLOW_LINKS) && Files.size(target) <= MAX_RECORD
                && image.hash.equals(StorageFiles.digest(target));
    }

    private void verifyFiles(List<Path> targets, boolean forward) throws IOException {
        for (int i = 0; i < targets.size(); i++) {
            var file = intent.files.get(i);
            if (!matches(targets.get(i), forward ? file.after : file.before))
                throw new IOException("Changed deployment resource " + targets.get(i));
        }
    }

    private static void transition(Path target, ServerMapStorage storage, Image from, Image to, boolean recovery)
            throws IOException {
        transition(target,storage,from,to,recovery,null);
    }

    private static void transition(Path target, ServerMapStorage storage, Image from, Image to, boolean recovery,
                                   Path staged) throws IOException {
        if (recovery && matches(target, to)) return;
        if (!matches(target, from)) throw new IOException("Preserving unrelated change " + target);
        if (from.equals(to)) return;
        if (to.present) {
            Files.createDirectories(target.getParent());
            write(storage, target, to.text, from.present ? from.hash : null, staged);
        } else {
            try (var ignored = Files.newByteChannel(target, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) { }
            if (!matches(target, from)) throw new IOException("Changed before removal " + target);
            Files.delete(target);
            if (!Files.notExists(target, NOFOLLOW_LINKS)) throw new IOException("Removal failed " + target);
        }
    }

    private void publish(MinecraftServer server, List<Path> targets, Fault fault) throws IOException {
        try (var staging = new DeploymentStaging(root(storage), targets.size())) {
            if (targets.size() >= 3) staging.prepare(intent.files.stream()
                    .map(f -> f.after.present && !f.before.equals(f.after) ? f.after.text : null).toList());
            verifyFiles(targets, false);
            for (int i = 0; i < targets.size(); i++) {
                var file = intent.files.get(i);
                fault.at(Boundary.BEFORE_FILE);
                transition(targets.get(i), storage, file.before, file.after, false, staging.get(i));
                fault.at(Boundary.AFTER_FILE);
            }
        }
        if (!intent.blocks().isEmpty()) {
            fault.at(Boundary.BEFORE_WORLD);
            verifyWorld(server, false);
            attemptedWorld = true;
            DeploymentBlocks.apply(server, intent.key.room, intent.blocks(), true);
            fault.at(Boundary.AFTER_WORLD);
        }
    }

    private void verifyWorld(MinecraftServer server, boolean forward) throws IOException {
        if (intent.blocks().isEmpty()) return;
        DeploymentBlocks.validate(server, intent.key.room, intent.blocks());
        for (var level : server.getAllLevels()) {
            if (!level.dimension().location().toString().equals(intent.key.dimension)) continue;
            for (var c : intent.blocks()) {
                String state = forward ? c.after() : c.before();
                DeploymentBlocks.prepare(level, c.pos(), c.owner(), state, state, false);
            }
            return;
        }
        throw new DeploymentBlocks.Unavailable("Missing dimension " + intent.key.dimension);
    }

    private void reconcile(MinecraftServer server, boolean forward, boolean includeWorld) throws IOException {
        var targets = validate(server);
        // Inspect the entire file set before mutating either domain. Preserve every third state.
        for (int i = 0; i < targets.size(); i++) {
            var file = intent.files.get(i);
            if (!matches(targets.get(i), file.before) && !matches(targets.get(i), file.after))
                throw new IOException("Preserving unrelated change " + targets.get(i));
        }
        if (includeWorld && !forward && !intent.blocks().isEmpty())
            DeploymentBlocks.apply(server, intent.key.room, intent.blocks(), false);
        for (int n = 0; n < targets.size(); n++) {
            int i = forward ? n : targets.size() - n - 1;
            var file = intent.files.get(i);
            transition(targets.get(i), storage, forward ? file.before : file.after,
                    forward ? file.after : file.before, true);
        }
        if (includeWorld && forward && !intent.blocks().isEmpty())
            DeploymentBlocks.apply(server, intent.key.room, intent.blocks(), true);
        verifyFiles(targets, forward);
    }

    static DeploymentResult commit(ServerMapStorage storage, ServerMapStorage.ManagementReservation reservation,
            ServerPlayer player, UUID operation, String digest, DeploymentView view, DeploymentPublication file,
            DeploymentReplacement replacement, DeploymentCommitService.Checkpoint checkpoint) {
        return commit(storage, reservation, player, operation, digest, view, file, replacement, checkpoint, at -> {});
    }

    static DeploymentResult commit(ServerMapStorage storage, ServerMapStorage.ManagementReservation reservation,
            ServerPlayer player, UUID operation, String digest, DeploymentView view, DeploymentPublication file,
            DeploymentReplacement replacement, DeploymentCommitService.Checkpoint checkpoint, Fault fault) {
        return commit(storage, reservation, player, operation, digest, view, file, replacement, checkpoint,
                DeploymentResourcesPlan.empty(), fault);
    }

    static DeploymentResult commit(ServerMapStorage storage, ServerMapStorage.ManagementReservation reservation,
            ServerPlayer player, UUID operation, String digest, DeploymentView view, DeploymentPublication file,
            DeploymentReplacement replacement, DeploymentCommitService.Checkpoint checkpoint, DeploymentResourcesPlan plan) {
        return commit(storage, reservation, player, operation, digest, view, file, replacement, checkpoint, plan, at -> {});
    }

    static DeploymentResult commit(ServerMapStorage storage, ServerMapStorage.ManagementReservation reservation,
            ServerPlayer player, UUID operation, String digest, DeploymentView view, DeploymentPublication file,
            DeploymentReplacement replacement, DeploymentCommitService.Checkpoint checkpoint,
            DeploymentResourcesPlan plan, Fault fault) {
        var room = view.room();
        var old = status(player, room, operation, digest);
        if (!old.error().equals("unknown_result")) return old;
        // A still-present expired receipt is no longer queryable. It must not authorize another write.
        try {
            if (exists(storage, player.getUUID(), operation)) return fail("unknown_result");
        } catch (IOException failure) {
            return fail("recovery_required");
        }
        if (!storage.managementReserved(room.gameType()) || storage.deploymentPending(room.gameType()) || !view.blocked().isEmpty()
                || !view.dimension().equals(player.serverLevel().dimension().location().toString())
                || !view.revision().equals(MapManagementService.revision(player.server, room))) return fail("stale");
        DeploymentTransactionJournal journal = null;
        try {
            fault.at(Boundary.BEFORE_PREPARE);
            journal = begin(storage, player, operation, digest, view, file, plan);
            replacement.prepare();
            checkpoint.at(Stage.PREPARED);
            if (!view.revision().equals(MapManagementService.revision(player.server, room)))
                throw new IOException("Source changed during preparation");
            checkpoint.at(Stage.BEFORE_WRITE);
            var targets = journal.validate(player.server);
            journal.publish(player.server, targets, fault);
            checkpoint.at(Stage.PUBLISHED);
            file.verify();
            replacement.swap();
            checkpoint.at(Stage.SWAPPED);
            replacement.transfer();
            checkpoint.at(Stage.TRANSFERRED);
            replacement.verify();
            file.verify();
            journal.verifyFiles(targets, true);
            journal.verifyWorld(player.server, true);
            var revision = MapManagementService.revision(player.server, room);
            if (!hash(revision)) throw new IOException("Unconfirmed deployment " + room);
            fault.at(Boundary.BEFORE_DECISION);
            var result = journal.decide(revision);
            fault.at(Boundary.COMMITTED);
            fault.at(Boundary.BEFORE_CLEANUP);
            if (journal.confirm(player.server, result)) fault.at(Boundary.CLEANED);
            return result.result();
        } catch (IOException | RuntimeException | LinkageError failure) {
            try {
                if (journal == null) {
                    if (exists(storage, player.getUUID(), operation)) throw new IOException("Unverified preparation");
                    return fail("save_failed");
                }
                var decision = journal.decision();
                if (decision != null) {
                    if (!Files.notExists(journal.pending, NOFOLLOW_LINKS))
                        journal.defer(true, decision.committed());
                    LOG.warn("Transaction {} already decided, verify cleanup on restart", operation, failure);
                    return decision.result();
                }
                replacement.restore();
                try {
                    journal.reconcile(player.server, false, journal.attemptedWorld);
                } catch (DeploymentBlocks.Unavailable wait) {
                    journal.defer(false, false);
                    return fail("recovery_required");
                }
                journal.confirm(player.server, journal.decide(""));
                LOG.warn("Deployment {} rolled back: {}", operation, failure.toString());
                return fail("save_failed");
            } catch (IOException | RuntimeException | LinkageError recovery) {
                reservation.unresolved();
                if (journal != null) journal.isolate();
                failure.addSuppressed(recovery);
                LOG.error("Deployment {} for {} requires recovery", operation, room, failure);
                return fail("recovery_required");
            }
        }
    }

    private static Intent decodeIntent(String text, Path file) throws IOException {
        var intent = JSON.fromJson(text.substring(65), Intent.class);
        if (!text.equals(encode(intent, MAX_RECORD))) throw new IOException("Malformed preparation " + file);
        return intent;
    }

    // Read-only preflight, before the server or any dimensions exist. Never replay or accept
    // ownership from this read. Normal recovery still verifies the world, provider and paths.
    static List<DeploymentBlocks.Change> pendingImages(Path file) throws IOException {
        var blocks = decodeIntent(read(file, MAX_RECORD), file).blocks();
        if (blocks.size() > MAX_BLOCKS) throw new IOException("Block limit exceeded");
        return blocks;
    }

    static DeploymentTransactionJournal load(ServerMapStorage storage, Path file) throws IOException {
        var text = read(file, MAX_RECORD);
        var intent = decodeIntent(text, file);
        checkKey(storage, file, intent.key, ".pending");
        return new DeploymentTransactionJournal(storage, intent, sha(text));
    }

    public static boolean reserved(MinecraftServer server, String dimension, BlockPos position) {
        return DeploymentFacilities.reserved(ServerMapStorage.get(server), dimension, position)
                || reservedByDeployment(server, dimension, position);
    }

    static boolean reservedByDeployment(MinecraftServer server, String dimension, BlockPos position) {
        var held = DEFERRED.get(ServerMapStorage.get(server));
        return held != null && held.cells.containsKey(new Cell(dimension, position.getX(), position.getY(), position.getZ()));
    }

    private Deferred isolate() {
        var k = intent.key;
        var held = DEFERRED.computeIfAbsent(storage, ignored -> new Deferred());
        storage.holdDeployment(k.room.gameType(), k.transaction);
        for (var c : intent.blocks()) {
            var owner = held.cells.putIfAbsent(new Cell(c), k.transaction);
            if (owner != null && !k.transaction.equals(owner))
                storage.blockAllManagement("Overlapping deployment block " + c.pos());
        }
        return held;
    }

    private void defer(boolean applied, boolean forward) {
        var k = intent.key;
        var held = isolate();
        held.waiting.put(k.transaction, new Ticket(k, checksum, pending, applied, forward, intent.blocks()));
    }

    private void release() {
        var k = intent.key;
        var held = DEFERRED.get(storage);
        if (held == null) return;
        held.waiting.remove(k.transaction);
        for (var c : intent.blocks()) held.cells.remove(new Cell(c), k.transaction);
        storage.releaseDeployment(k.room.gameType(), k.transaction);
    }

    private boolean confirm(MinecraftServer server, Decision decision) throws IOException {
        try {
            if (DeploymentBlocks.durable(server, intent.key.room, intent.blocks(), decision.committed())) {
                cleanup(decision);
                release();
                return true;
            }
        } catch (DeploymentBlocks.Unavailable notReady) {
            // Chunk unavailability is a reason to retain both images, never evidence of a successful save.
        }
        defer(true, decision.committed());
        return false;
    }

    /** At most one ticket per pass. After a live application only verify durability; never reapply
     * an old decision on every tick, which could undo a newer third-party edit. */
    public static void retry(MinecraftServer server) {
        var storage = ServerMapStorage.get(server);
        var held = DEFERRED.get(storage);
        if (held == null || held.waiting.isEmpty()) return;
        var ticket = held.waiting.values().iterator().next();
        var k = ticket.key;
        held.waiting.remove(k.transaction);
        held.waiting.put(k.transaction, ticket);
        if (!storage.canRecoverDeployment(k.room.gameType())) return;
        try {
            if (ticket.applied && !DeploymentBlocks.durable(server, k.room, ticket.blocks, ticket.forward)) return;
            if (!ticket.applied) DeploymentBlocks.validate(server, k.room, ticket.blocks);
            var journal = load(storage, ticket.path);
            if (!ticket.checksum.equals(journal.checksum) || !k.equals(journal.intent.key))
                throw new IOException("Pending transaction changed " + ticket.path);
            var d = journal.decision();
            if (ticket.forward != (d != null && d.committed())) throw new IOException("Changed commit decision");
            if (ticket.applied) {
                if (d == null) throw new IOException("Missing decision");
                journal.verifyFiles(journal.validate(server), ticket.forward);
                journal.cleanup(d);
                journal.release();
            } else journal.recoverOne(server);
        } catch (DeploymentBlocks.Unavailable waiting) {
            // Normal chunk loading will make another attempt possible. Never add a chunk ticket.
        } catch (Exception | LinkageError failure) {
            held.waiting.remove(k.transaction);
            storage.blockManagement(k.room.gameType());
            LOG.error("Deployment {} remains isolated. Check resources for {} at {}", k.transaction, k.room,
                    ticket.path, failure);
        }
    }

    void recoverOne(MinecraftServer server) throws IOException {
        if (!checksum.equals(StorageFiles.digest(pending))) throw new IOException("Damaged preparation " + pending);
        var d = decision();
        boolean forward = d != null && d.committed();
        try { reconcile(server, forward, true); }
        catch (DeploymentBlocks.Unavailable wait) {
            defer(false, forward);
            return;
        }
        confirm(server, d == null ? decide("") : d);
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
            var affected = new HashSet<Cell>();
            var results = new ArrayList<Map.Entry<Path, Long>>();
            for (var path : files) {
                String name = path.getFileName().toString();
                if (name.endsWith(".pending")) {
                    var entry = load(storage, path).intent;
                    if (!rooms.add(entry.key.room)) throw new IOException("Duplicate target " + path);
                    validateBlocks(entry);
                    for (var c : entry.blocks()) {
                        if (!affected.add(new Cell(c))) throw new IOException("Overlapping deployment block " + c.pos());
                    }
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
                    journal.isolate();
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
