package com.cdp.codpattern.app.match.management;

import com.cdp.codpattern.app.match.management.MapDeletionCoordinator.Capacity;
import com.cdp.codpattern.app.match.management.MapDeletionCoordinator.CapacityExceeded;
import com.cdp.codpattern.app.match.management.MapDeletionCoordinator.Operation;
import com.cdp.codpattern.app.match.management.MapDeletionCoordinator.Stage;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.*;

import static com.cdp.codpattern.app.match.management.MapDeletionCoordinator.JSON;

/** Server-thread ledger. Keep the version-1 files in place so completion needs one atomic write,
 * never a cross-file move. Only pending operations participate in the admission gate and tick. */
final class MapDeletionRecords {
    static final int ACTIVE_LIMIT = 128;
    static final int HISTORY_LIMIT = 4096;
    static final long RETENTION_MS = Duration.ofDays(7).toMillis();
    private record Request(UUID actor, UUID session, long request) {
        Request(Operation op) { this(op.actor, op.session, op.request); }
    }

    private final Path directory;
    private final Map<UUID, Operation> pending = new LinkedHashMap<>();
    private final Map<UUID, Operation> history = new LinkedHashMap<>();
    private final Map<Request, Operation> requests = new HashMap<>();
    private final Map<UUID, String> fingerprints = new HashMap<>();
    private final Set<UUID> warned = new HashSet<>();

    MapDeletionRecords(Path directory) { this.directory = directory; }
    Capacity capacity(boolean corrupt) {
        return new Capacity(pending.size(), ACTIVE_LIMIT, history.size(), HISTORY_LIMIT, corrupt);
    }
    Collection<Operation> active() { return pending.values(); }
    Operation get(UUID id) { return pending.getOrDefault(id, history.get(id)); }

    Operation replay(UUID actor, UUID session, long request, RoomId room, String revision, UUID generation) {
        Operation previous = requests.get(new Request(actor, session, request));
        if (previous != null && (!previous.room().equals(room) || !previous.revision.equals(revision)
                || !previous.generation.equals(generation))) throw new MapDeletionCoordinator.Stale("Changed deletion request");
        return previous;
    }

    void checkCapacity(long now) {
        if (pending.size() >= ACTIVE_LIMIT) throw new CapacityExceeded("deletion_active_limit");
        prune(now);
        // Reserve one future receipt per pending operation. Finishing never waits for a free slot.
        if (pending.size() + history.size() >= HISTORY_LIMIT) throw new CapacityExceeded("deletion_history_limit");
    }

    void add(Operation op) {
        if (requests.putIfAbsent(new Request(op), op) != null)
            throw new IllegalStateException("Duplicate deletion request");
        if (op.terminal()) complete(op);
        else pending.put(op.id, op);
    }

    void complete(Operation op) {
        if (!op.terminal()) throw new IllegalStateException("Deletion still pending");
        pending.remove(op.id);
        // Member failures stay on disk. Terminal views and duplicate checks need none of them.
        op.failures.clear();
        history.put(op.id, op);
    }

    void persist(Operation op) throws IOException {
        Path file = directory.resolve(op.id + ".json");
        String content = JSON.toJson(op);
        StorageFiles.write(file, content);
        try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) { channel.force(true); }
        if (op.terminal()) fingerprints.put(op.id, fingerprint(content));
    }

    void load() throws IOException {
        StorageFiles.checkPath(directory);
        if (!Files.isDirectory(directory)) return;
        List<Path> files;
        try (var stream = Files.list(directory)) {
            files = stream.filter(p -> p.toString().endsWith(".json")).limit(HISTORY_LIMIT + 1).toList();
        }
        if (files.size() > HISTORY_LIMIT) throw new IOException("Too many deletion records");
        for (Path file : files) {
            Operation op = read(file);
            if (!op.terminal()) {
                if (pending.size() >= ACTIVE_LIMIT) throw new IOException("Too many pending deletion records");
                if (op.stage != Stage.DELETING) op.stage = Stage.RECONFIRM_REQUIRED;
                op.reason = op.stage == Stage.DELETING ? "restart_required" : "server_restarted";
            }
            add(op);
        }
    }

    private Operation read(Path file) throws IOException {
        StorageFiles.checkPath(file);
        if (Files.size(file) > 1024 * 1024) throw new IOException("Deletion record too large");
        String content = Files.readString(file);
        var encoded = JsonParser.parseString(content).getAsJsonObject();
        for (String field : List.of("version", "id", "generation", "session", "mode", "name", "revision", "definition", "identity", "stage", "created", "failures"))
            if (!encoded.has(field) || encoded.get(field).isJsonNull()) throw new IOException("Incomplete deletion record");
        Operation op = JSON.fromJson(encoded, Operation.class);
        if (op.version != 1 || op.stage == null || op.reason == null || op.failures.size() > 1024
                || !file.equals(directory.resolve(op.id + ".json"))) throw new IOException("Invalid deletion record");
        op.room();
        if (op.terminal()) fingerprints.put(op.id, fingerprint(content));
        return op;
    }

    private static String fingerprint(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void prune(long now) {
        // Bound attempts, not successes. Move failed files to the back to avoid blocking later candidates.
        List<Operation> retry = new ArrayList<>();
        int budget = 8;
        var iterator = history.values().iterator();
        while (budget > 0 && iterator.hasNext()) {
            Operation op = iterator.next();
            // Old version-1 terminal records only have a creation timestamp.
            long finished = op.completedAt > 0 ? op.completedAt : op.created;
            if (finished > now - RETENTION_MS) continue;
            budget--;
            try {
                Path file = directory.resolve(op.id + ".json");
                StorageFiles.checkPath(file);
                if (Files.size(file) > 1024 * 1024 || !StorageFiles.digest(file).equals(fingerprints.get(op.id)))
                    throw new IOException("Changed deletion record");
                Path receipt = directory.resolve("receipts").resolve(op.id + ".json");
                StorageFiles.checkPath(receipt);
                Files.deleteIfExists(receipt);
                Files.delete(file);
                requests.remove(new Request(op));
                fingerprints.remove(op.id);
                warned.remove(op.id);
            } catch (IOException | RuntimeException failure) {
                retry.add(op);
                if (warned.add(op.id)) LogUtils.getLogger().warn("Cannot expire deletion {}", op.id, failure);
            }
            iterator.remove();
        }
        for (Operation op : retry) history.put(op.id, op);
    }
}
