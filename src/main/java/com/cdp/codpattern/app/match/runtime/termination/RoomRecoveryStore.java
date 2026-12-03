package com.cdp.codpattern.app.match.runtime.termination;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.cdp.codpattern.app.match.service.RoomTransferRecord;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Atomic save-local ledger. Failed writes never erase the previous valid checkpoint. */
public final class RoomRecoveryStore {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path path;
    public RoomRecoveryStore(Path path) { this.path = path; }

    public static final class Data {
        public int version = 2;
        public Map<String, ForceEndCoordinator.State> rooms = new LinkedHashMap<>();
        public Map<UUID, PlayerRecoveryRecord> players = new LinkedHashMap<>();
        public Map<UUID, EntityRecord> entities = new LinkedHashMap<>();
        public Map<UUID, RoomTransferRecord> transfers = new LinkedHashMap<>();
    }
    public record EntityRecord(UUID entity, String room, UUID generation, String dimension) { }

    public Data read() throws IOException {
        if (!Files.exists(path)) return new Data();
        try {
            var json = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if (!json.has("version")) throw new IllegalStateException("Missing recovery ledger version");
            Data data = JSON.fromJson(json, Data.class);
            if ((data.version != 1 && data.version != 2) || data.rooms == null || data.players == null || data.entities == null || data.transfers == null)
                throw new IllegalStateException("Invalid recovery ledger");
            for (var entry : data.transfers.entrySet()) {
                var transfer = entry.getValue();
                if (transfer == null || transfer.source() == null || !entry.getKey().equals(transfer.source().viewer())
                        || transfer.requestId() == null || transfer.target() == null || transfer.targetGeneration() == null
                        || transfer.stage() == null || transfer.target().equals(transfer.source().room()))
                    throw new IllegalStateException("Invalid room transfer record");
            }
            for (String room : data.rooms.keySet()) com.cdp.codpattern.app.match.model.RoomId.decode(room);
            for (var state : data.rooms.values()) {
                if (state == null || state.generation == null || state.failures == null)
                    throw new IllegalStateException("Invalid match recovery state");
                if (data.version == 1) migrateLegacyState(state);
                if ((state.reason == null) != (state.actor == null) || (state.reason == null) != (state.operationId == null)
                        || (state.cleanupReason == null) != (state.cleanupActor == null)
                        || state.terminated != (state.cleanupReason != null))
                    throw new IllegalStateException("Invalid termination identity");
            }
            for (var entry : data.players.entrySet()) {
                var r = entry.getValue();
                if (r == null || !entry.getKey().equals(r.player) || r.room == null || r.generation == null
                        || r.completed == null || r.failures == null || r.attributes == null || r.customActions == null
                        || r.persistentTags == null || !data.rooms.containsKey(r.room))
                    throw new IllegalStateException("Invalid player recovery record");
            }
            for (var entry : data.entities.entrySet()) {
                var r = entry.getValue();
                if (r == null || !entry.getKey().equals(r.entity()) || r.generation() == null || r.dimension() == null
                        || !data.rooms.containsKey(r.room())) throw new IllegalStateException("Invalid entity recovery record");
            }
            data.version = 2;
            return data;
        } catch (RuntimeException failure) {
            throw new IOException("Cannot read recovery ledger " + path, failure);
        }
    }
    private static void migrateLegacyState(ForceEndCoordinator.State state) {
        String oldReason = state.reason;
        String oldActor = state.actor;
        state.reason = null;
        state.actor = null;
        if (!state.terminated && state.operationId == null && !state.settlementAttempted) return;

        // Only the original result-presentation path could attempt settlement before marking v1 terminated.
        if (!state.terminated && state.settlementAttempted) {
            state.recordOrigin("server", "NORMAL_END", null);
        } else if ("NORMAL_END".equals(oldReason) || ("ADMIN_FORCE_END".equals(oldReason)
                && oldActor != null && !oldActor.isBlank() && !"server".equals(oldActor))) {
            state.recordOrigin(oldActor == null ? "UNKNOWN" : oldActor, oldReason, null);
        } else {
            // v1 defaulted to ADMIN_FORCE_END/server, then overwrote both fields on every restart.
            state.recordOrigin("UNKNOWN", "UNKNOWN", null);
        }
        if (state.terminated) {
            state.startCleanup(state.actor, state.reason);
            state.resumedAfterRestart = "SERVER_RECOVERY".equals(oldReason);
        }
    }
    public void write(Data data) throws IOException {
        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(), "recovery-", ".tmp");
        try {
            Files.writeString(temporary, JSON.toJson(data));
            try (var channel = java.nio.channels.FileChannel.open(temporary, StandardOpenOption.WRITE)) { channel.force(true); }
            try { Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temporary); }
    }
}
