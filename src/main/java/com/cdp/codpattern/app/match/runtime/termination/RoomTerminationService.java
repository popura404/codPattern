package com.cdp.codpattern.app.match.runtime.termination;

import com.cdp.codpattern.compat.fpsmatch.FpsMatchCoreGateway;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.service.RoomTransferRecord;
import com.cdp.codpattern.app.match.runtime.RoomStartCoordinator;
import com.cdp.codpattern.app.match.runtime.ModeEntityOwnershipRegistry;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.server.ServerLifecycleHooks;
import java.util.*;
import java.util.function.Supplier;
import javax.annotation.Nullable;

/** Server-owned termination authority. Modes supply data; shared cleanup executes independently. */
public final class RoomTerminationService {
    private static final Map<MinecraftServer, RoomTerminationService> SERVICES = new IdentityHashMap<>();
    private final MinecraftServer server;
    private final RoomRecoveryStore store;
    private final RoomRecoveryStore.Data data;
    // A removed entity cannot fire another leave event if the checkpoint fails.
    private final Map<UUID, RoomRecoveryStore.EntityRecord> confirmedRemovals = new HashMap<>();
    private final ForceEndCoordinator coordinator = new ForceEndCoordinator();
    private final RoomStartCoordinator starts = new RoomStartCoordinator((room, generation) -> {
        thread();
        return valid(room, generation);
    }, request -> finish(request.room(), resolve(request.room()), request.generation(), "START_FAILED"));
    private final Map<String, Map<UUID, Runnable>> cancellations = new LinkedHashMap<>();
    private final PlayerRecoveryExecutor recovery;
    private final Set<UUID> recovering = new HashSet<>();
    private final Map<UUID, Optional<PlayerRecoveryRecord.Target>> transferOrigins = new HashMap<>();
    private final Map<UUID, Integer> playerRetryAfter = new HashMap<>();
    private final Map<UUID, Integer> playerRetryDelay = new HashMap<>();
    private String loadFailure;
    private int ticks;
    private final com.cdp.codpattern.app.match.runtime.lease.ModeMapLeaseRegistry leases =
            new com.cdp.codpattern.app.match.runtime.lease.ModeMapLeaseRegistry();
    private final Map<String, Integer> retryAfter = new HashMap<>();
    private final Map<String, Integer> retryDelay = new HashMap<>();
    private final Map<String, String> lastDiagnostic = new HashMap<>();

    private RoomTerminationService(MinecraftServer server) {
        this(server, new RoomRecoveryStore(server.getWorldPath(LevelResource.ROOT).resolve("data/codpattern/room-recovery.json")));
    }

    RoomTerminationService(MinecraftServer server, RoomRecoveryStore store) {
        this.server = server;
        this.store = store;
        RoomRecoveryStore.Data loaded;
        try { loaded = store.read(); }
        catch (Exception failure) {
            loaded = new RoomRecoveryStore.Data();
            loadFailure = failure.toString();
            LogUtils.getLogger().error("Cannot load room recovery; admission is disabled", failure);
        }
        data = loaded;
        data.transfers.forEach((player, transfer) -> {
            var record = data.players.get(player);
            if (record != null && transfer.target().encode().equals(record.room)
                    && transfer.targetGeneration().equals(record.generation)
                    && (transfer.stage() == RoomTransferRecord.Stage.ENTERING
                        || transfer.stage() == RoomTransferRecord.Stage.ROLLING_BACK)) record.leavingForTransfer = true;
        });
        recovery = new PlayerRecoveryExecutor(server, this::save);
        boolean recoveringRooms = data.rooms.values().stream().anyMatch(state -> state.active && !state.complete);
        data.rooms.values().forEach(ForceEndCoordinator.State::resumeAfterRestart);
        data.rooms.forEach((key, state) -> {
            if (state.active && !state.complete) acquireLease(RoomId.decode(key), state.generation);
        });
        data.players.values().forEach(record -> {
            var state = data.rooms.get(record.room);
            if (record.armed && !record.recovered && state != null && state.terminated
                    && state.generation.equals(record.generation)) record.recoveryPending = true;
        });
        // Assign recovery operations durably before serving actions, even if the next tick never runs.
        if (recoveringRooms) {
            try { save(); }
            catch (Exception failure) { LogUtils.getLogger().error("Cannot checkpoint restarted rooms; cleanup will retry", failure); }
        }
    }
    public static synchronized RoomTerminationService get(MinecraftServer server) {
        return SERVICES.computeIfAbsent(Objects.requireNonNull(server), RoomTerminationService::new);
    }
    /** A summary of the already loaded ledger. Does not initialize services, acquire leases or allocate generations. */
    public static synchronized Optional<Diagnostics> inspect(MinecraftServer server) {
        var service = SERVICES.get(Objects.requireNonNull(server));
        return service == null ? Optional.empty() : Optional.of(service.diagnostics());
    }

    /** Inspect only already loaded records. In particular, state(room) would create a generation. */
    public static synchronized String inspectRoom(MinecraftServer server, RoomId room) {
        var service = SERVICES.get(server);
        if (service == null) return "unloaded";
        service.thread();
        var state = service.data.rooms.get(room.encode());
        var progress = service.progress(room);
        var reasons = new java.util.ArrayList<String>();
        if (service.loadFailure != null) reasons.add("ledger_error");
        if (service.hasLease(room)) reasons.add("lease");
        if (state != null && state.executing) reasons.add("ending");
        if (state != null && state.terminated && !state.complete) reasons.add("pending_cleanup");
        if (progress.onlinePending() > 0) reasons.add("online=" + progress.onlinePending());
        if (progress.offlinePending() > 0) reasons.add("offline=" + progress.offlinePending());
        if (progress.pendingEntities() > 0) reasons.add("registered_entities=" + progress.pendingEntities());
        return reasons.isEmpty() ? "-" : String.join(", ", reasons);
    }

    public record Diagnostics(boolean loadFailed, int pendingRooms, int onlinePending, int offlinePending,
                              int pendingEntities, int pendingTransfers, int failedPlayers, int failedRooms,
                              Map<String, Integer> failureStages) {
        public Diagnostics {
            failureStages = Collections.unmodifiableMap(new TreeMap<>(failureStages));
        }
    }

    Diagnostics diagnostics() {
        thread();
        int rooms = 0, online = 0, offline = 0, entities = 0, failedPlayers = 0, failedRooms = 0;
        Map<String, Integer> failures = new TreeMap<>();
        for (var state : data.rooms.values()) {
            if (state.terminated && !state.complete) rooms++;
            if (!state.failures.isEmpty()) {
                failedRooms++;
                countFailures(state.failures, "room.", failures);
            }
        }
        for (var record : data.players.values()) {
            if (record.recovered) continue;
            if (record.recoveryPending) {
                if (server.getPlayerList().getPlayer(record.player) == null) offline++;
                else online++;
            }
            if (!record.failures.isEmpty()) {
                failedPlayers++;
                countFailures(record.failures, "player.", failures);
            }
        }
        // Registered entities in a live generation are assets, not pending reclamations.
        for (var record : data.entities.values()) {
            var state = data.rooms.get(record.room());
            if (state == null || state.terminated || !state.generation.equals(record.generation())
                    || confirmedRemovals.containsKey(record.entity())) entities++;
        }
        return new Diagnostics(loadFailure != null, rooms, online, offline, entities, data.transfers.size(),
                failedPlayers, failedRooms, failures);
    }

    private static void countFailures(Map<String, String> errors, String prefix, Map<String, Integer> counts) {
        // Neither exception text nor untrusted attribute IDs, tag names and custom keys may escape.
        for (String key : errors.keySet()) {
            String stage = switch (key) {
                case "mode", "control", "respawn", "inventory", "vitals", "teleport", "client", "player",
                     "persistence", "tasks", "stop", "settlement", "cleanup", "entities", "players" -> key;
                default -> key.startsWith("custom:") ? "custom" : key.startsWith("tag:") ? "tag"
                        : key.startsWith("attribute:") ? "attribute" : key.startsWith("tick.") ? "tick" : "other";
            };
            counts.merge(prefix + stage, 1, Integer::sum);
        }
    }

    public static Optional<RoomTerminationService> current() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null ? Optional.empty() : Optional.of(get(server));
    }
    public static RoomId id(BaseMap map) { return RoomId.of(map.getGameType(), map.getMapName()); }
    private void thread() {
        if (!server.isSameThread()) throw new IllegalStateException("Room lifecycle requires the server thread");
    }
    private void save() throws Exception {
        if (loadFailure != null) throw new IllegalStateException(loadFailure);
        if (confirmedRemovals.isEmpty()) {
            store.write(data);
            return;
        }
        confirmedRemovals.forEach(data.entities::remove);
        try {
            store.write(data);
            confirmedRemovals.clear();
        } finally {
            // Publish the deletion only on success. A later checkpoint retries the same evidence.
            confirmedRemovals.forEach(data.entities::putIfAbsent);
        }
    }
    private void checkpoint() {
        try { save(); }
        catch (Exception failure) { throw new IllegalStateException("Cannot checkpoint room recovery", failure); }
    }
    private ForceEndCoordinator.State state(RoomId room) {
        return data.rooms.computeIfAbsent(room.encode(), ignored -> new ForceEndCoordinator.State());
    }
    public UUID generation(RoomId room) { return state(room).generation; }
    public Optional<UUID> existingGeneration(RoomId room) {
        return Optional.ofNullable(data.rooms.get(room.encode())).map(state -> state.generation);
    }
    public RoomStartCoordinator starts() { return starts; }
    public Optional<ForceEndContext> terminationContext(RoomId room) {
        var state = data.rooms.get(room.encode());
        return state == null || state.reason == null ? Optional.empty() : Optional.of(state.context(room));
    }
    private static com.cdp.codpattern.app.match.runtime.lease.ModeMapLeaseRegistry.LeaseKey leaseKey(RoomId room) {
        return new com.cdp.codpattern.app.match.runtime.lease.ModeMapLeaseRegistry.LeaseKey(
                room.gameType().toLowerCase(Locale.ROOT), room.mapName().toLowerCase(Locale.ROOT));
    }
    public boolean acquireLease(RoomId room, UUID generation) {
        thread();
        if (com.cdp.codpattern.app.match.management.MapDeletionCoordinator.get(server).blocks(room)) return false;
        if (com.cdp.codpattern.config.storage.ServerMapStorage.get(server).managementUnavailable(room.gameType())) return false;
        if (!state(room).generation.equals(generation)) return false;
        return leases.acquire(leaseKey(room), generation.toString()).acquired();
    }
    public boolean hasLease(RoomId room) { return leases.current(leaseKey(room)).isPresent(); }
    /** No addon may release occupancy while cleanup is incomplete, even with the correct token. */
    public boolean releaseLease(RoomId room, UUID generation) {
        thread();
        if (!state(room).generation.equals(generation) || !state(room).complete) return false;
        return leases.current(leaseKey(room)).filter(lease -> lease.owner().equals(generation.toString()))
                .map(leases::release).orElse(false);
    }
    public ForceEndCoordinator.Report status(RoomId room) {
        var state = state(room);
        return ForceEndCoordinator.report(state, state.executing ? ForceEndCoordinator.Outcome.IN_PROGRESS
                : state.complete ? (state.settled ? ForceEndCoordinator.Outcome.COMPLETED : ForceEndCoordinator.Outcome.SETTLEMENT_FAILED)
                : state.terminated ? ForceEndCoordinator.Outcome.PENDING : ForceEndCoordinator.Outcome.NOTHING_TO_END);
    }
    public record RecoveryProgress(long onlinePending, long offlinePending, long pendingEntities) { }
    public RecoveryProgress progress(RoomId room) {
        long online = 0, offline = 0;
        for (var record : data.players.values()) if (record.room.equals(room.encode()) && record.recoveryPending && !record.recovered) {
            if (server.getPlayerList().getPlayer(record.player) == null) offline++; else online++;
        }
        return new RecoveryProgress(online, offline, data.entities.values().stream().filter(e -> e.room().equals(room.encode())).count());
    }
    public boolean blocked(RoomId room) {
        var state = data.rooms.get(room.encode());
        return loadFailure != null || state != null && state.terminated && !state.complete;
    }
    public boolean tickFaulted(RoomId room) {
        var state = data.rooms.get(room.encode());
        return state != null && "MODE_FAILURE".equals(state.cleanupReason);
    }
    public boolean terminated(RoomId room) {
        var state = data.rooms.get(room.encode());
        return loadFailure != null || state != null && state.terminated;
    }
    public boolean valid(RoomId room, UUID generation) {
        var state = data.rooms.get(room.encode());
        return loadFailure == null && state != null && state.active && !state.terminated && state.generation.equals(generation);
    }
    /** Destination identity protection, including historical records retained under old names. */
    public boolean hasRecordedIdentity(RoomId room) {
        thread();
        String encoded = room.encode();
        return loadFailure != null || data.rooms.keySet().stream().anyMatch(encoded::equalsIgnoreCase)
                || hasIdentityReferences(room);
    }
    private boolean hasIdentityReferences(RoomId room) {
        String encoded = room.encode();
        return hasLease(room) || data.players.values().stream().anyMatch(record -> encoded.equalsIgnoreCase(record.room))
                || data.entities.values().stream().anyMatch(record -> encoded.equalsIgnoreCase(record.room()))
                || data.transfers.values().stream().anyMatch(transfer -> encoded.equalsIgnoreCase(transfer.source().room().encode())
                        || encoded.equalsIgnoreCase(transfer.target().encode()))
                || cancellations.entrySet().stream().anyMatch(e -> encoded.equalsIgnoreCase(e.getKey()) && !e.getValue().isEmpty())
                || com.cdp.codpattern.app.match.management.MapDeletionCoordinator.get(server).blocks(room);
    }

    /** Reading the admin detail allocates a generation even if nobody has ever joined.
     * Retire only that empty placeholder, after a durable rename decision. Never reuse its token. */
    public void retireUnusedGeneration(RoomId room) {
        thread();
        String key = room.encode();
        var state = data.rooms.get(key);
        if (loadFailure != null || state == null || state.active || state.terminated || state.complete || state.executing
                || state.stopped || state.settlementAttempted || state.settled || state.cleaned || state.resumedAfterRestart
                || state.operationId != null || state.reason != null || state.cleanupReason != null
                || !state.failures.isEmpty() || hasIdentityReferences(room)) return;
        data.rooms.remove(key);
        try {
            checkpoint();
        } catch (RuntimeException failure) {
            data.rooms.put(key, state);
            throw failure;
        }
    }
    /** Never recover or remove a record belonging to a different room or generation. */
    public boolean readyForEviction(RoomId room, UUID generation, UUID player) {
        var record = data.players.get(player);
        return record == null || record.room.equals(room.encode()) && record.generation.equals(generation)
                && (!record.armed || record.recovered);
    }

    public boolean ownsRecovery(UUID player) {
        var record = data.players.get(player);
        return record != null && record.armed && record.recoveryPending && !record.recovered;
    }
    public boolean playerPending(UUID player) {
        var record = data.players.get(player);
        return record != null && record.recoveryPending && !record.recovered;
    }
    public boolean canJoin(RoomId room, UUID player) {
        return !com.cdp.codpattern.app.match.management.MapDeletionCoordinator.get(server).blocks(room)
                && !com.cdp.codpattern.config.storage.ServerMapStorage.get(server).managementUnavailable(room.gameType())
                && !blocked(room) && !playerPending(player);
    }

    /** A reconnect or scheduled respawn belongs to this live registration and attempt only. */
    public boolean activeMember(BaseMap map, UUID player) {
        thread();
        var record = data.players.get(player);
        RoomId room = id(map);
        return map.getServerLevel().getServer() == server && record != null && record.armed
                && !record.recovered && !record.recoveryPending && room.encode().equals(record.room)
                && valid(room, record.generation) && resolve(room) == map;
    }

    /** Keep the slot until the departure has a durable owner. Retrying a failed write cannot re-arm another match. */
    public boolean prepareOfflineDeparture(BaseMap map, UUID player) {
        thread();
        var record = data.players.get(player);
        RoomId room = id(map);
        if (map.getServerLevel().getServer() != server || resolve(room) != map || record == null
                || !record.armed || record.recovered || !room.encode().equals(record.room)
                || !valid(room, record.generation) || (record.recoveryPending && !record.offlineDeparture)) {
            LogUtils.getLogger().warn("Cannot confirm disconnected member {} in {}", player, room);
            return false;
        }
        record.recoveryPending = true;
        record.offlineDeparture = true;
        try {
            save();
            return true;
        } catch (Exception failure) {
            LogUtils.getLogger().error("Cannot save disconnected member {} in {}. Retaining seat for retry", player, room, failure);
            return false;
        }
    }
    public boolean executing(RoomId room) { return state(room).executing; }

    public Map<UUID, RoomTransferRecord> roomTransfers() {
        thread();
        return Map.copyOf(data.transfers);
    }

    public void saveRoomTransfer(UUID player, @Nullable RoomTransferRecord transfer) {
        thread();
        var previous = data.transfers.get(player);
        var recoveryRecord = data.players.get(player);
        boolean wasLeaving = recoveryRecord != null && recoveryRecord.leavingForTransfer;
        if (transfer == null) {
            data.transfers.remove(player);
            if (previous != null && recoveryRecord != null && previous.source().room().encode().equals(recoveryRecord.room)
                    && previous.source().generation().equals(recoveryRecord.generation)) recoveryRecord.leavingForTransfer = false;
        } else {
            if (!player.equals(transfer.source().viewer())) throw new IllegalArgumentException("Transfer owner mismatch");
            data.transfers.put(player, transfer);
            if (recoveryRecord != null && transfer.source().room().encode().equals(recoveryRecord.room)
                    && transfer.source().generation().equals(recoveryRecord.generation)) recoveryRecord.leavingForTransfer = true;
        }
        try {
            checkpoint();
        } catch (RuntimeException failure) {
            if (previous == null) data.transfers.remove(player);
            else data.transfers.put(player, previous);
            if (recoveryRecord != null) recoveryRecord.leavingForTransfer = wasLeaving;
            throw failure;
        }
    }

    public boolean finishTransferDeparture(RoomId source, UUID generation, ServerPlayer player) {
        thread();
        var record = data.players.get(player.getUUID());
        if (record == null) return true;
        if (!source.encode().equals(record.room) || !generation.equals(record.generation)) return false;
        leave(player);
        return true;
    }

    @Nullable
    public PlayerRecoveryRecord.Target transferReturnTarget(RoomId source, UUID player) {
        thread();
        var record = data.players.get(player);
        return record != null && source.encode().equals(record.room) ? record.returnTarget : null;
    }

    public boolean transferring(UUID player) {
        return transferOrigins.containsKey(player);
    }

    /** Both halves of a committed switch use the outside location saved before the first admission. */
    public <T> T withTransferReturnTarget(ServerPlayer player, @Nullable PlayerRecoveryRecord.Target target,
                                          Supplier<T> operation) {
        thread();
        UUID id = player.getUUID();
        var previous = transferOrigins.put(id, Optional.ofNullable(target));
        try {
            return operation.get();
        } finally {
            if (previous == null) transferOrigins.remove(id);
            else transferOrigins.put(id, previous);
        }
    }

    /** Capture before changing modes, inventories, positions or respawn locations. */
    public void capture(RoomId room, ServerPlayer player) {
        thread();
        if (!canJoin(room, player.getUUID())) throw new IllegalStateException("Player or room recovery pending");
        var old = data.players.get(player.getUUID());
        if (old != null && old.room.equals(room.encode()) && !old.recovered && valid(room, old.generation)) return;
        if (old != null && old.armed && !old.recovered) throw new IllegalStateException("Conflicting player ownership");
        var state = state(room);
        if (state.complete) {
            state = new ForceEndCoordinator.State();
            data.rooms.put(room.encode(), state);
        }
        state.active = true; // Waiting-room admission also changes player state and needs recovery.
        if (!acquireLease(room, state.generation)) throw new IllegalStateException("Map occupied by another attempt");
        var record = PlayerRecoveryRecord.capture(player, room.encode(), state.generation);
        transferOrigins.getOrDefault(player.getUUID(), Optional.empty()).ifPresent(origin -> record.returnTarget = origin);
        record.armed = true;
        UUID currentGeneration = state.generation;
        record.endTarget = data.players.values().stream()
                .filter(r -> r.room.equals(room.encode()) && r.generation.equals(currentGeneration) && r.endTarget != null)
                .map(r -> r.endTarget).findFirst().orElse(null);
        data.players.put(player.getUUID(), record);
        checkpoint();
    }
    /** The existing BaseMap contract returns participants to Adventure after leaving a room. */
    public void useAdventureRecovery(ServerPlayer player) {
        var record = data.players.get(player.getUUID());
        if (record == null) throw new IllegalStateException("Capture recovery before changing player state");
        record.restoreGameMode = net.minecraft.world.level.GameType.ADVENTURE.getName();
        checkpoint();
    }
    /** Voting and countdown share the generation with the match they start. */
    public UUID begin(RoomId room, Collection<UUID> players, SpawnPointData endPoint) {
        thread();
        if (com.cdp.codpattern.app.match.management.MapDeletionCoordinator.get(server).blocks(room))
            throw new IllegalStateException("Map deletion is pending");
        if (com.cdp.codpattern.config.storage.ServerMapStorage.get(server).managementUnavailable(room.gameType()))
            throw new IllegalStateException("Map management is pending");
        if (blocked(room)) throw new IllegalStateException("Room cleanup pending");
        for (UUID player : players) if (playerPending(player)) throw new IllegalStateException("Player recovery pending");
        var state = state(room);
        if (!state.active || state.complete) {
            state = new ForceEndCoordinator.State();
            state.active = true;
            data.rooms.put(room.encode(), state);
        }
        if (!acquireLease(room, state.generation)) throw new IllegalStateException("Map occupied by another attempt");
        for (UUID id : players) {
            var record = data.players.get(id);
            if (record == null || record.recovered) {
                var player = server.getPlayerList().getPlayer(id);
                if (player == null) throw new IllegalStateException("No recovery evidence for offline player " + id);
                record = PlayerRecoveryRecord.capture(player, room.encode(), state.generation);
                data.players.put(id, record);
            }
            if (!record.room.equals(room.encode())) throw new IllegalStateException("Conflicting player ownership");
            record.generation = state.generation;
            record.armed = true;
            record.endTarget = PlayerRecoveryRecord.Target.of(endPoint);
        }
        checkpoint();
        return state.generation;
    }
    /** Acknowledge normal result-presentation cleanup only after checking and persisting its postcondition. */
    public void acknowledgeInventoryCleared(ServerPlayer player) {
        var record = requireRecord(player);
        if (!record.clearInventory) return;
        if (!player.getInventory().isEmpty()) throw new IllegalStateException("Round inventory was not cleared");
        try {
            record.recordInventoryClear(player);
            PlayerRecoveryPersistence.save(player);
            record.completed.add("inventory");
            record.failures.remove("inventory");
            save();
            record.releaseInventoryReceipt(player);
        } catch (Exception failure) {
            record.failures.put("inventory", failure.toString());
            throw new IllegalStateException("Cannot acknowledge inventory cleanup", failure);
        }
    }
    public void registerRoundInventory(ServerPlayer player) {
        var record = requireRecord(player);
        if (!record.clearInventory) { record.clearInventory = true; checkpoint(); }
    }
    public void registerAttribute(ServerPlayer player, String attribute, net.minecraft.world.entity.ai.attributes.AttributeModifier modifier) {
        var record = requireRecord(player);
        var undo = new PlayerRecoveryRecord.AttributeUndo(attribute, modifier.getName(), modifier.getAmount(), modifier.getOperation().toValue());
        if (!Objects.equals(record.attributes.put(modifier.getId().toString(), undo), undo)) checkpoint();
    }
    public void registerPersistentTag(ServerPlayer player, String key) {
        var record = requireRecord(player);
        if (record.persistentTags.add(key)) checkpoint();
    }
    public void registerCustom(ServerPlayer player, String key, String payload) {
        var record = requireRecord(player);
        if (!Objects.equals(record.customActions.put(key, payload), payload)) checkpoint();
    }
    private PlayerRecoveryRecord requireRecord(ServerPlayer player) {
        thread();
        var record = data.players.get(player.getUUID());
        if (record == null || !record.armed || !valid(RoomId.decode(record.room), record.generation))
            throw new IllegalStateException("Missing or terminated match recovery registration");
        return record;
    }
    public Runnable guard(RoomId room, Runnable action) {
        UUID token = generation(room);
        return () -> { if (valid(room, token)) action.run(); };
    }
    public void registerTask(RoomId room, UUID generation, UUID taskId, Runnable cancel) {
        thread();
        if (!valid(room, generation)) throw new IllegalStateException("Stale match task");
        cancellations.computeIfAbsent(room.encode(), ignored -> new LinkedHashMap<>()).put(taskId, cancel);
    }
    private void cancelTasks(RoomId room) {
        var tasks = cancellations.get(room.encode());
        if (tasks == null) return;
        for (var entry : List.copyOf(tasks.entrySet())) {
            try { entry.getValue().run(); tasks.remove(entry.getKey()); }
            catch (Exception | LinkageError failure) { LogUtils.getLogger().warn("Task cancellation failed in {}", room, failure); }
        }
    }
    public void registerEntity(RoomId room, Entity entity) {
        thread();
        if (entity instanceof net.minecraft.world.entity.player.Player)
            throw new IllegalArgumentException("Players require recovery records, not entity reclamation");
        if (entity.getServer() != server || entity.isRemoved())
            throw new IllegalArgumentException("Cannot register removed or foreign entity");
        String key = room.encode();
        UUID id = entity.getUUID();
        var existing = data.rooms.get(key);
        var state = existing == null ? new ForceEndCoordinator.State() : existing;
        var previous = data.entities.get(id);
        var tags = entity.getPersistentData();
        if (state.terminated || confirmedRemovals.containsKey(id)
                || tags.hasUUID("codpattern_match_generation")
                && !state.generation.equals(tags.getUUID("codpattern_match_generation"))
                || previous != null && (!previous.room().equals(key) || !previous.generation().equals(state.generation))) {
            if (!entity.isAddedToWorld()) entity.discard();
            throw new IllegalStateException("Spawn for terminated match or conflicting entity identity");
        }
        boolean active = state.active;
        data.rooms.put(key, state);
        state.active = true; // Explicitly registered resources are work even in a waiting room.
        data.entities.put(id, new RoomRecoveryStore.EntityRecord(id, key,
                state.generation, entity.level().dimension().location().toString()));
        try { checkpoint(); }
        catch (RuntimeException | LinkageError failure) {
            state.active = active;
            if (existing == null) data.rooms.remove(key);
            if (previous == null) data.entities.remove(id);
            else data.entities.put(id, previous);
            if (previous == null || !entity.isAddedToWorld()) entity.discard();
            throw failure;
        }
        entity.getPersistentData().putUUID("codpattern_match_generation", state.generation);
    }
    public void acknowledgeEntity(UUID id) {
        thread();
        var record = data.entities.get(id);
        if (record == null) return;
        confirmedRemovals.put(id, record);
        checkpoint();
    }
    private static boolean matchesRecord(Entity entity, RoomRecoveryStore.EntityRecord record) {
        var tags = entity.getPersistentData();
        String room = tags.getString("codpattern_room_key");
        return (room.isEmpty() || record.room().equals(room))
                && (!tags.hasUUID("codpattern_match_generation")
                || record.generation().equals(tags.getUUID("codpattern_match_generation")));
    }
    public boolean entityMustBeReclaimed(Entity entity) {
        var record = data.entities.get(entity.getUUID());
        if (record != null) {
            var state = data.rooms.get(record.room());
            return loadFailure != null || state == null || state.terminated
                    || !record.generation().equals(state.generation) || !matchesRecord(entity, record)
                    || confirmedRemovals.containsKey(entity.getUUID());
        }
        // A generation-bearing entity without its registration cannot act in a later match.
        // Legacy room-only tags are still accepted unless that room is terminated.
        var tags = entity.getPersistentData();
        if (tags.hasUUID("codpattern_match_generation")) return true;
        String key = tags.getString("codpattern_room_key");
        if (key.isEmpty()) return false;
        var state = data.rooms.get(key);
        return loadFailure != null || state != null && state.terminated;
    }
    public void entityLoaded(Entity entity) {
        thread();
        var record = data.entities.get(entity.getUUID());
        if (record == null || !matchesRecord(entity, record)) return;
        String dimension = entity.level().dimension().location().toString();
        if (!dimension.equals(record.dimension())) {
            data.entities.put(record.entity(), new RoomRecoveryStore.EntityRecord(
                    record.entity(), record.room(), record.generation(), dimension));
            try { checkpoint(); }
            catch (RuntimeException failure) {
                // Keep the durable identity. Reclamation can also find a moved entity by UUID.
                data.entities.put(record.entity(), record);
                LogUtils.getLogger().warn("Cannot checkpoint entity {} dimension change", record.entity(), failure);
            }
        }
    }
    public void acknowledgeRemovedEntity(Entity entity) {
        var reason = entity.getRemovalReason();
        if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED) return;
        var record = data.entities.get(entity.getUUID());
        if (record != null && matchesRecord(entity, record)) acknowledgeEntity(record.entity());
    }
    public void reclaimLoadedEntity(Entity entity) {
        if (!entityMustBeReclaimed(entity)) return;
        try {
            discardOwnedEntity(entity);
            ModeEntityOwnershipRegistry.forServer(server).detach(entity);
            acknowledgeRemovedEntity(entity);
        } catch (Exception | LinkageError failure) {
            // EntityJoinLevelEvent is already cancelled; retain evidence without aborting world loading.
            LogUtils.getLogger().warn("Loaded entity {} reclamation remains pending", entity.getUUID(), failure);
        }
    }
    private void discardOwnedEntity(Entity entity) {
        try { entity.discard(); }
        catch (Exception | LinkageError failure) {
            if (!entity.isRemoved()) throw new IllegalStateException("Entity removal failed", failure);
            LogUtils.getLogger().warn("Entity {} was removed but a removal notification failed", entity.getUUID(), failure);
        }
    }
    private void reclaimEntities(RoomId room, UUID generation) throws Exception {
        List<String> pending = new ArrayList<>();
        for (var record : List.copyOf(data.entities.values())) {
            if (!record.room().equals(room.encode()) || !record.generation().equals(generation)) continue;
            try {
                var level = PlayerRecoveryExecutor.level(server, record.dimension());
                Entity entity = level == null ? null : level.getEntity(record.entity());
                if (entity == null) {
                    for (var other : server.getAllLevels()) {
                        if (other == level) continue;
                        entity = other.getEntity(record.entity());
                        if (entity != null) break;
                    }
                }
                if (entity == null || !matchesRecord(entity, record)) {
                    pending.add(record.entity().toString());
                    continue;
                }
                discardOwnedEntity(entity);
                ModeEntityOwnershipRegistry.forServer(server).detach(entity);
                acknowledgeRemovedEntity(entity);
                if (data.entities.containsKey(record.entity())) throw new IllegalStateException("Removal not confirmed");
            } catch (Exception | LinkageError failure) { pending.add(record.entity() + ": " + failure); }
        }
        if (!pending.isEmpty()) throw new IllegalStateException("Pending entities: " + String.join(", ", pending));
    }
    public ForceEndCoordinator.Report forceEnd(CommandSourceStack source, RoomId room, UUID expectedGeneration) {
        thread();
        if (source.getServer() != server || !source.hasPermission(2)) throw new SecurityException("Administrator permission required");
        if (com.cdp.codpattern.config.storage.ServerMapStorage.get(server).managementUnavailable(room.gameType()))
            throw new IllegalStateException("Map management is in progress");
        BaseMap map = resolve(room);
        if (map == null) throw new IllegalArgumentException("Unknown registered room " + room);
        var state = state(room);
        if (!state.generation.equals(expectedGeneration)) return reply(source, room, ForceEndCoordinator.report(state, ForceEndCoordinator.Outcome.STALE));
        if (!state.active && !state.terminated) return reply(source, room, ForceEndCoordinator.report(state, ForceEndCoordinator.Outcome.NOTHING_TO_END));
        if (!state.terminated) {
            state.startCleanup(source.getTextName(), "ADMIN_FORCE_END");
            CodTdmRoomManager.getInstance().markRoomListDirty();
            notifyRoom(room, "message.codpattern.force_end.started", source.getTextName());
        }
        var report = execute(room, map);
        return reply(source, room, report);
    }
    private ForceEndCoordinator.Report reply(CommandSourceStack source, RoomId room, ForceEndCoordinator.Report report) {
        String key = message(report);
        if (report.outcome() == ForceEndCoordinator.Outcome.PENDING) {
            key = report.failures().containsKey("persistence") ? "message.codpattern.force_end.persistence"
                    : progress(room).onlinePending() > 0 ? "message.codpattern.force_end.players_pending"
                    : "message.codpattern.force_end.resources_pending";
        }
        final String messageKey = key;
        source.sendSuccess(() -> Component.translatable(messageKey, room.mapName()), false);
        if (progress(room).offlinePending() > 0 && !report.failures().containsKey("persistence"))
            source.sendSuccess(() -> Component.translatable("message.codpattern.force_end.offline", progress(room).offlinePending()), false);
        return report;
    }
    /** Durable at-most-once settlement shared by the normal results screen and administrator termination. */
    public void settleNormally(RoomId room, Runnable settlement) {
        thread();
        coordinator.settleNormally(state(room), settlement, this::checkpoint);
    }
    /** Accept a result without closing gameplay's existing presentation timer. */
    public boolean beginResult(RoomId room, UUID expectedGeneration, String reason) {
        thread();
        Objects.requireNonNull(reason);
        if (!valid(room, expectedGeneration)) return false;
        var state = state(room);
        if (state.reason != null && !state.reason.equals(reason)) return false;
        state.recordOrigin("server", reason, null);
        checkpoint();
        return true;
    }
    public String terminationReason(RoomId room) {
        return terminationContext(room).map(ForceEndContext::reason).orElse("NORMAL_END");
    }
    public void finishNormally(BaseMap map) {
        thread();
        finish(map, generation(id(map)), "NORMAL_END");
    }
    public ForceEndCoordinator.Report finish(BaseMap map, UUID expectedGeneration, String reason) {
        thread();
        return finish(id(map), map, expectedGeneration, reason);
    }
    private ForceEndCoordinator.Report finish(RoomId room, BaseMap map, UUID expectedGeneration, String reason) {
        Objects.requireNonNull(reason);
        var state = state(room);
        if (!state.generation.equals(expectedGeneration)) return ForceEndCoordinator.report(state, ForceEndCoordinator.Outcome.STALE);
        if (!state.active || state.terminated || state.complete) return status(room);
        state.startCleanup("server", reason);
        CodTdmRoomManager.getInstance().markRoomListDirty();
        return execute(room, map);
    }
    /** Called synchronously by the rule dispatcher. A null token means the invocation began in an unrecorded room. */
    public void failTick(BaseMap map, UUID expectedGeneration, String stage, Throwable error) {
        thread();
        RoomId room = id(map);
        var state = state(room);
        if ((expectedGeneration != null && !state.generation.equals(expectedGeneration)) || state.terminated || state.complete) return;
        state.active = true;
        state.startCleanup("server", "MODE_FAILURE");
        CodTdmRoomManager.getInstance().markRoomListDirty();
        state.failures.put("tick." + stage, error.toString());
        execute(room, map);
    }
    private BaseMap resolve(RoomId room) {
        if (!FPSMCore.initialized()) return null;
        return FPSMCore.getInstance().getMapByTypeWithName(room.gameType(), room.mapName()).orElse(null);
    }
    private ForceEndCoordinator.Report execute(RoomId room, BaseMap map) {
        var state = state(room);
        if (state.complete || state.executing) return ForceEndCoordinator.report(state, state.executing
                ? ForceEndCoordinator.Outcome.IN_PROGRESS : state.settled
                ? ForceEndCoordinator.Outcome.COMPLETED : ForceEndCoordinator.Outcome.SETTLEMENT_FAILED);
        state.terminated = true;
        data.players.values().forEach(record -> {
            if (record.room.equals(room.encode()) && record.generation.equals(state.generation)
                    && record.armed && !record.recovered) record.recoveryPending = true;
        });
        var context = state.context(room);
        // Resolve failures are also isolated: basic recovery must still run if an addon cannot construct its handle.
        ModeForceEndHandler handler;
        try { handler = Objects.requireNonNull(FpsMatchCoreGateway.recoveryHandle(map)
                .orElseThrow().lifecyclePort().forceEndHandler()); }
        catch (Exception | LinkageError failure) { handler = unavailable(failure); }
        var report = coordinator.execute(state, context, handler, () -> {
            cancelTasks(room);
            if (!cancellations.getOrDefault(room.encode(), Map.of()).isEmpty()) throw new IllegalStateException("Task cancellation pending");
        }, () -> reclaimEntities(room, state.generation), () -> recoverRoom(room, state.generation), this::save);
        if (state.complete) {
            CodTdmRoomManager.getInstance().markRoomListDirty();
            starts.release(room, state.generation);
            releaseLease(room, state.generation);
            notifyRoom(room, message(report), room.mapName());
            if (progress(room).offlinePending() > 0) notifyRoom(room, "message.codpattern.force_end.offline", Long.toString(progress(room).offlinePending()));
        }
        int delay = state.complete ? 100 : Math.min(1200, retryDelay.getOrDefault(room.encode(), 50) * 2);
        retryDelay.put(room.encode(), delay);
        retryAfter.put(room.encode(), ticks + delay);
        String diagnostic = report.outcome() + ":" + report.failures();
        if (!diagnostic.equals(lastDiagnostic.put(room.encode(), diagnostic)))
            LogUtils.getLogger().info("Termination room={} generation={} operation={} actor={} reason={} triggerActor={} trigger={} outcome={} failures={}",
                    room, state.generation, state.operationId, state.actor, state.reason, context.triggerActor(), context.triggerReason(),
                    report.outcome(), report.failures());
        try { if (map != null) map.syncToClient(); } catch (Exception failure) { LogUtils.getLogger().warn("Room sync failed", failure); }
        return report;
    }
    private ModeForceEndHandler unavailable(Throwable failure) {
        return new ModeForceEndHandler() {
            public com.cdp.codpattern.app.match.model.result.ModeOperationResult<Void> stop(ForceEndContext c) { throw new IllegalStateException(failure); }
            public com.cdp.codpattern.app.match.model.result.ModeOperationResult<Void> cleanup(ForceEndContext c) { throw new IllegalStateException(failure); }
        };
    }
    private void recoverRoom(RoomId room, UUID generation) throws Exception {
        List<String> failures = new ArrayList<>();
        for (var record : List.copyOf(data.players.values())) {
            if (!record.room.equals(room.encode()) || !record.generation.equals(generation) || !record.armed || record.recovered) continue;
            var player = server.getPlayerList().getPlayer(record.player);
            if (player == null) continue; // durable checkpoint below retains offline recovery work
            recoverPlayer(record, player);
            if (!record.recovered) failures.add(record.player + ": " + record.failures);
        }
        save();
        if (!failures.isEmpty()) throw new IllegalStateException(String.join("; ", failures));
    }
    private void recoverPlayer(PlayerRecoveryRecord record, ServerPlayer player) {
        if (!recovering.add(record.player)) return;
        try {
            if (!player.isAlive()) {
                if (record.leavingForTransfer) return;
                // Use vanilla's respawn path so the connection and player replacement stay consistent.
                player.connection.handleClientCommand(new net.minecraft.network.protocol.game.ServerboundClientCommandPacket(
                        net.minecraft.network.protocol.game.ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
                player = server.getPlayerList().getPlayer(record.player);
            }
            if (player != null) {
                record.failures.remove("player");
                recovery.recover(record, player);
            }
        } catch (Exception | LinkageError failure) { record.failures.put("player", failure.toString()); }
        finally {
            recovering.remove(record.player);
            if (record.recovered) {
                playerRetryAfter.remove(record.player);
                playerRetryDelay.remove(record.player);
            } else {
                int delay = Math.min(1200, playerRetryDelay.getOrDefault(record.player, 50) * 2);
                playerRetryDelay.put(record.player, delay);
                playerRetryAfter.put(record.player, ticks + delay);
            }
        }
    }
    public boolean recoverOnLogin(ServerPlayer player) {
        thread();
        if (player.server != server || !playerPending(player.getUUID())) return false;
        var record = data.players.get(player.getUUID());
        if (recovering.contains(record.player)) return true; // vanilla respawn can synchronously re-enter
        if (record.offlineDeparture) {
            RoomId room = RoomId.decode(record.room);
            BaseMap map = resolve(room);
            // A failed expiry checkpoint retains the slot until its retry releases it.
            if (map != null && valid(room, record.generation) && map.hasRegisteredMember(player)) return true;
        }
        recoverPlayer(record, player);
        try { save(); } catch (Exception failure) { record.recovered = false; LogUtils.getLogger().error("Recovery save failed", failure); }
        return true;
    }
    public void clearDepartureInventory(BaseMap map, ServerPlayer player) {
        thread();
        var record = data.players.get(player.getUUID());
        RoomId room = id(map);
        boolean sameAdmission = player.server == server && map.getServerLevel().getServer() == server
                && record != null && record.room.equals(room.encode()) && resolve(room) == map
                && existingGeneration(room).filter(record.generation::equals).isPresent();
        // BaseMap removes the membership only after leave() succeeds. A retry can revisit
        // this callback after the clear, including after recovery from an older checkpoint.
        if (sameAdmission && (record.generation.equals(record.departureClearGeneration)
                || record.recoveryPending && record.clearInventory
                && (record.completed.contains("inventory") || record.inventoryCleared(player)))) return;
        map.clearPlayerInventory(player);
        if (sameAdmission && player.getInventory().isEmpty()) {
            // Do not acknowledge the durable inventory step here. The executor still has
            // to verify the player file before it can save the ledger checkpoint.
            if (record.clearInventory && !record.completed.contains("inventory")) record.recordInventoryClear(player);
            record.departureClearGeneration = record.generation;
        }
    }

    public void leave(ServerPlayer player) {
        thread();
        if (player.server != server) throw new IllegalArgumentException("Player belongs to another server");
        var record = data.players.get(player.getUUID());
        if (record == null) return;
        if (record.armed && !record.recovered) {
            if (transferOrigins.containsKey(player.getUUID())) record.leavingForTransfer = true;
            record.recoveryPending = true;
            try { checkpoint(); }
            catch (RuntimeException failure) { LogUtils.getLogger().error("Cannot persist leave recovery; attempting online recovery", failure); }
            recoverPlayer(record, player);
            if (!record.recovered) throw new IllegalStateException("Player recovery incomplete: " + record.failures);
        }
        data.players.remove(player.getUUID());
        try { checkpoint(); }
        catch (RuntimeException failure) {
            data.players.put(player.getUUID(), record);
            throw failure;
        }
    }
    private String message(ForceEndCoordinator.Report report) {
        return switch (report.outcome()) {
            case COMPLETED -> "message.codpattern.force_end.completed";
            case SETTLEMENT_FAILED -> "message.codpattern.force_end.settlement_failed";
            case NOTHING_TO_END -> "message.codpattern.force_end.idle";
            case STALE -> "message.codpattern.force_end.stale";
            case IN_PROGRESS -> "message.codpattern.force_end.in_progress";
            default -> "message.codpattern.force_end.pending";
        };
    }
    private void notifyRoom(RoomId room, String key, String argument) {
        for (var record : data.players.values()) {
            if (!record.room.equals(room.encode()) || !record.generation.equals(state(room).generation)) continue;
            var player = server.getPlayerList().getPlayer(record.player);
            if (player != null) try { player.sendSystemMessage(Component.translatable(key, argument)); }
            catch (RuntimeException | LinkageError failure) { LogUtils.getLogger().warn("Termination notification failed for {}", record.player, failure); }
        }
    }
    public void tick() {
        thread();
        if (loadFailure != null || ++ticks % 100 != 0 || !FPSMCore.initialized()) return;
        if (!confirmedRemovals.isEmpty()) {
            try { save(); }
            catch (Exception failure) { LogUtils.getLogger().warn("Cannot persist confirmed entity removals", failure); }
        }
        for (var entry : List.copyOf(data.rooms.entrySet())) {
            var state = entry.getValue();
            if (!state.terminated || state.complete || state.executing || ticks < retryAfter.getOrDefault(entry.getKey(), 0)) continue;
            try {
                RoomId room = RoomId.decode(entry.getKey());
                BaseMap map = resolve(room);
                execute(room, map); // An unavailable handler still permits independent shared recovery and backoff.
            } catch (Exception failure) { LogUtils.getLogger().warn("Recovery retry failed for {}", entry.getKey(), failure); }
        }
        for (var player : List.copyOf(server.getPlayerList().getPlayers()))
            if (playerPending(player.getUUID()) && ticks >= playerRetryAfter.getOrDefault(player.getUUID(), 0)) recoverOnLogin(player);
    }
    public static synchronized void close(MinecraftServer server) {
        ModeEntityOwnershipRegistry.close(server);
        var service = SERVICES.remove(server);
        if (service != null) {
            try { service.save(); } catch (Exception failure) { LogUtils.getLogger().error("Cannot save room recovery at shutdown", failure); }
        }
    }
}
