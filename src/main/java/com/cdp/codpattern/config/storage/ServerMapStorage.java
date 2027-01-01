package com.cdp.codpattern.config.storage;

import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Server-scoped lifecycle, detection cache and migration maintenance guard. */
public final class ServerMapStorage {
    private static final Map<MinecraftServer, ServerMapStorage> INSTANCES = new IdentityHashMap<>();
    private final MinecraftServer server;
    private final MapStorageMigration migration;
    private final MapDefaultsStore defaults;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "codpattern-map-storage"); thread.setDaemon(true); return thread;
    });
    private final Set<String> locked = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean commandBusy = new AtomicBoolean();
    private String managementMode;
    private Thread managementOwner;
    private record DefinitionSource(String mapName, String text) {}
    private DefinitionSource managementSource;
    private boolean managementBlockedAll;
    private final Set<String> managementRecovery = new HashSet<>();
    private final Map<String, Set<UUID>> deploymentRecovery = new HashMap<>();
    private final AtomicBoolean refreshing = new AtomicBoolean();
    private volatile boolean closing;
    private volatile long checkedAt;
    private volatile MapStorageMigration.Detection detection = new MapStorageMigration.Detection(false, true, "Detection pending");

    private ServerMapStorage(MinecraftServer server) {
        this.server = server;
        migration = new MapStorageMigration(new MapStoragePaths(server.getWorldPath(LevelResource.ROOT), FMLLoader.getGamePath()),
                server.getWorldData().getLevelName());
        defaults = new MapDefaultsStore(migration.paths().defaults());
    }

    public static synchronized ServerMapStorage get(MinecraftServer server) {
        return INSTANCES.computeIfAbsent(Objects.requireNonNull(server), ServerMapStorage::new);
    }
    /** Inspect already loaded state without starting migration, detection or repair. */
    public static String inspectLocks(MinecraftServer server, String mode) {
        if (!server.isSameThread()) throw new IllegalStateException("Storage diagnostics off server thread");
        ServerMapStorage storage;
        synchronized (ServerMapStorage.class) { storage = INSTANCES.get(server); }
        if (storage == null) return "unloaded";
        synchronized (storage) {
            var locks = new java.util.ArrayList<String>();
            if (storage.closing) locks.add("closing");
            if (storage.commandBusy.get()) locks.add("migration_busy");
            if (storage.managementBlockedAll) locks.add("management_recovery_all");
            if (storage.managementRecovery.contains(mode)) locks.add("management_recovery");
            if (storage.deploymentPending(mode)) locks.add("deployment_recovery=" + storage.deploymentRecovery.get(mode).size());
            if (storage.managementReserved(mode)) locks.add("management_busy");
            if (storage.locked.contains(mode)) locks.add("migration");
            if (("frontline".equals(mode) || "teamdeathmatch".equals(mode))
                    && storage.migration.commonRulesPending()) locks.add("common_rules");
            return locks.isEmpty() ? "-" : String.join(", ", locks);
        }
    }

    public static ServerMapStorage current() { return get(ServerLifecycleHooks.getCurrentServer()); }
    public MapStorageMigration migration() { return migration; }
    public MapDefaultsStore defaults() { return defaults; }
    public MapStoragePaths paths() { return migration.paths(); }

    public synchronized boolean managementReserved(String mode) {
        return managementMode != null && managementMode.equals(mode);
    }

    public synchronized void blockManagement(String mode) {
        if (managementRecovery.add(mode)) CodTdmRoomManager.getInstance().markRoomListDirty();
    }

    public synchronized boolean managementUnavailable(String mode) {
        return managementBlockedAll || managementRecovery.contains(mode) || deploymentPending(mode)
                || managementReserved(mode);
    }

    public synchronized boolean deploymentPending(String mode) {
        return deploymentRecovery.containsKey(mode);
    }

    /** Recovery of one transaction must never release a migration, archive or another deployment. */
    public synchronized void holdDeployment(String mode, UUID transaction) {
        if (deploymentRecovery.computeIfAbsent(mode, ignored -> new HashSet<>()).add(transaction))
            CodTdmRoomManager.getInstance().markRoomListDirty();
    }

    public synchronized void releaseDeployment(String mode, UUID transaction) {
        var held = deploymentRecovery.get(mode);
        if (held != null && held.remove(transaction) && held.isEmpty()) {
            deploymentRecovery.remove(mode);
            CodTdmRoomManager.getInstance().markRoomListDirty();
        }
    }

    public synchronized boolean canRecoverDeployment(String mode) {
        return !closing && !commandBusy.get() && managementMode == null && !managementBlockedAll
                && !managementRecovery.contains(mode) && !locked.contains(mode);
    }

    public synchronized void blockAllManagement(String reason) {
        if (!managementBlockedAll) CodTdmRoomManager.getInstance().markRoomListDirty();
        managementBlockedAll = true;
        LogUtils.getLogger().error("Map management recovery blocks all maps: {}", reason);
    }

    public synchronized ManagementReservation beginManagement(String mode) {
        if (closing || commandBusy.get() || managementMode != null || blocked(mode)) throw new IllegalStateException("Map management is busy or unavailable");
        managementMode = mode;
        managementOwner = Thread.currentThread();
        CodTdmRoomManager.getInstance().markRoomListDirty();
        return new ManagementReservation(mode);
    }

    /** Do not let a save callback replace data changed after the management preflight. */
    public synchronized void requireManagementSource(String mode, String name, String text) {
        if (managementSource != null && mode.equals(managementMode)
                && (!managementSource.mapName.equals(name) || !managementSource.text.equals(text)))
            throw new IllegalStateException("Management source changed: " + mode + "/" + name);
    }

    public final class ManagementReservation implements AutoCloseable {
        private final String mode;
        private boolean closed;
        private boolean unresolved;
        private ManagementReservation(String mode) { this.mode = mode; }
        public void expectDefinition(String name, String text) {
            synchronized (ServerMapStorage.this) {
                if (closed || managementOwner != Thread.currentThread() || managementSource != null)
                    throw new IllegalStateException("Inactive or already bound management reservation");
                managementSource = new DefinitionSource(Objects.requireNonNull(name), Objects.requireNonNull(text));
            }
        }

        public void unresolved() { unresolved = true; }
        @Override public void close() {
            synchronized (ServerMapStorage.this) {
                if (closed) return;
                closed = true;
                if (unresolved) managementRecovery.add(mode);
                managementSource = null;
                managementMode = null;
                managementOwner = null;
                if (!unresolved) CodTdmRoomManager.getInstance().markRoomListDirty();
            }
        }
    }

    public synchronized boolean blocked(String mode) {
        return managementUnavailable(mode) || locked.contains(mode)
                || ((mode.equals("frontline") || mode.equals("teamdeathmatch")) && migration.commonRulesPending());
    }

    public void requireAvailable(String mode) {
        boolean owner;
        synchronized (this) {
            owner = managementReserved(mode) && managementOwner == Thread.currentThread()
                    && !deploymentPending(mode) && !managementBlockedAll && !managementRecovery.contains(mode);
        }
        if (blocked(mode) && !owner) throw new IllegalStateException("Map storage is awaiting migration/management: " + mode);
    }

    public void requireCreate(String mode, String name) {
        requireAvailable(mode);
        if (com.cdp.codpattern.app.match.management.MapDeletionCoordinator.get(server)
                .blocks(com.cdp.codpattern.app.match.model.RoomId.of(mode, name)))
            throw new IllegalStateException("Map deletion is pending");
        if (managementReserved(mode)) throw new IllegalStateException("Map management is in progress");
        MapStorageRegistration registration = migration.registration(mode);
        MapStoragePaths.mapDirectory(name);
        try { StorageFiles.checkPath(paths().map(registration.directory(), name)); }
        catch (java.io.IOException e) { throw new IllegalStateException("Unsafe map directory", e); }
        if (java.nio.file.Files.exists(paths().map(registration.directory(), name))
                || migration.hasLegacyMap(mode, name) || migration.blocksMap(mode, name)) {
            throw new IllegalStateException("Map already exists or requires migration: " + name);
        }
    }

    /** Preserve a failed, newly-created directory outside the active map scan. */
    public void abandonCreation(String mode, String name) {
        try {
            var source = paths().map(migration.registration(mode).directory(), name);
            if (!java.nio.file.Files.exists(source)) return;
            StorageFiles.checkPath(source);
            var target = paths().metadata().resolve("failed-creations").resolve(UUID.randomUUID().toString());
            StorageFiles.checkPath(target);
            java.nio.file.Files.createDirectories(target.getParent());
            java.nio.file.Files.move(source, target);
        } catch (Exception e) { LogUtils.getLogger().error("Cannot archive failed map creation {}/{}", mode, name, e); }
    }

    public static boolean canUse(String mode) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null || !get(server).blocked(mode);
    }

    public void refresh() {
        if (closing || !refreshing.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try { detection = migration.detect(); checkedAt = System.currentTimeMillis(); }
            finally { refreshing.set(false); }
        });
    }

    /** Invoked only for client list requests, never server pushes. */
    public void onLobbyRequest() {
        if (System.currentTimeMillis() - checkedAt > 30_000) refresh();
        MapStorageMigration.Detection snapshot = detection;
        if (migration.shouldNotifyAutomatically(snapshot)) broadcast("message.codpattern.storage.legacy");
    }

    public void broadcast(String key, Object... args) {
        Component message = Component.translatable(key, args).withStyle(style -> style.withClickEvent(
                new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.SUGGEST_COMMAND,
                        "/cdp map migrate check")));
        server.getPlayerList().getPlayers().forEach(player -> player.sendSystemMessage(message));
        LogUtils.getLogger().warn(consoleMessage(key, args));
    }

    private static final Map<String, String> CONSOLE_MESSAGES = loadConsoleMessages();

    private static Map<String, String> loadConsoleMessages() {
        try (var stream = ServerMapStorage.class.getResourceAsStream("/assets/codpattern/lang/zh_cn.json")) {
            if (stream == null) return Map.of();
            var object = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(
                    stream, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            Map<String, String> messages = new HashMap<>();
            object.entrySet().forEach(entry -> messages.put(entry.getKey(), entry.getValue().getAsString()));
            return Map.copyOf(messages);
        } catch (Exception e) { return Map.of(); }
    }

    private static String consoleMessage(String key, Object... args) {
        return String.format(Locale.ROOT, CONSOLE_MESSAGES.getOrDefault(key,
                "[COD Pattern] Legacy map storage requires attention. Back up the save and fpsmatch, then run /cdp map migrate check. (" + key + ")"), args);
    }

    public void command(net.minecraft.commands.CommandSourceStack source, boolean execute) {
        if (closing || !commandBusy.compareAndSet(false, true)) {
            source.sendFailure(Component.translatable("message.codpattern.storage.busy")); return;
        }
        source.sendSuccess(() -> Component.translatable("message.codpattern.storage.checking"), false);
        worker.execute(() -> {
            try {
                MapStorageMigration.Plan plan = migration.inspect();
                server.execute(() -> {
                    source.sendSuccess(() -> Component.translatable("message.codpattern.storage.summary",
                            paths().world().toString(), paths().legacy().toString(), plan.units().size()), false);
                    for (var unit : plan.units().stream().limit(30).toList()) {
                        source.sendSuccess(() -> Component.translatable("message.codpattern.storage.unit",
                                unit.id(), unit.files().size()), false);
                        for (var file : unit.files().stream().limit(5).toList()) source.sendSuccess(() -> Component.literal(file.source() + " -> " + file.target()), false);
                    }
                    plan.problems().stream().limit(30).forEach(problem -> source.sendFailure(Component.literal(problem)));
                    if (plan.units().size() > 30 || plan.problems().size() > 30) {
                        source.sendSuccess(() -> Component.translatable("message.codpattern.storage.truncated",
                                plan.units().size(), plan.problems().size()), false);
                    }
                    if (!execute || (plan.units().isEmpty() && !migration.hasMigrationRecord())) {
                        commandBusy.set(false); refresh(); return;
                    }
                    Set<String> modes = plan.modes();
                    boolean occupied = FPSMCore.initialized() && FPSMCore.getInstance().getAllMaps().values().stream()
                            .flatMap(Collection::stream).anyMatch(map -> modes.contains(map.getGameType())
                                    && (map.isStart || !map.getMapTeams().getJoinedPlayersWithSpec().isEmpty()));
                    if (closing || occupied || modes.stream().anyMatch(this::managementUnavailable)) {
                        source.sendFailure(Component.translatable("message.codpattern.storage.busy"));
                        commandBusy.set(false); return;
                    }
                    if (locked.addAll(modes)) CodTdmRoomManager.getInstance().markRoomListDirty();
                    Map<String, String> versions = new LinkedHashMap<>();
                    ModList.get().getMods().forEach(mod -> versions.put(mod.getModId(), mod.getVersion().toString()));
                    worker.execute(() -> {
                        MapStorageMigration.Result result;
                        try { result = migration.execute(plan, versions, () -> closing); }
                        catch (Exception e) { result = new MapStorageMigration.Result(0, 1, false, e.toString()); }
                        MapStorageMigration.Result finished = result;
                        // Keep all affected modes locked until restart, including partial commits.
                        detection = migration.detect(); checkedAt = System.currentTimeMillis();
                        commandBusy.set(false);
                        server.execute(() -> {
                            if (!finished.detail().isBlank()) {
                                source.sendFailure(Component.literal(finished.detail()));
                                LogUtils.getLogger().error("Map migration: {}", finished.detail());
                            }
                            if (finished.failed() == 0 && finished.markerWritten()) broadcast("message.codpattern.storage.complete");
                            else broadcast("message.codpattern.storage.partial", finished.completed(), finished.failed());
                            source.sendSuccess(() -> Component.translatable("message.codpattern.storage.report",
                                    migration.journalPath().toString(), migration.markerPath().toString()), false);
                        });
                    });
                });
            } catch (Exception e) {
                commandBusy.set(false);
                server.execute(() -> source.sendFailure(Component.translatable("message.codpattern.storage.preflight_failed",
                        String.valueOf(e.getMessage()))));
            }
        });
    }

    public static synchronized void close(MinecraftServer server) {
        ServerMapStorage storage = INSTANCES.get(server);
        if (storage == null) return;
        storage.closing = true;
        storage.worker.shutdown();
        try {
            if (!storage.worker.awaitTermination(30, TimeUnit.SECONDS)) storage.worker.shutdownNow();
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); storage.worker.shutdownNow(); }
        INSTANCES.remove(server);
    }
}
