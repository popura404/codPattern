package com.phasetranscrystal.fpsmatch.core.data.save;

import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.compat.fpsmatch.data.CodMapPersistence;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.cdp.codpattern.config.storage.*;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.server.ServerLifecycleHooks;
import com.mojang.logging.LogUtils;
import java.nio.file.Path;
import com.google.gson.reflect.TypeToken;
import com.mojang.datafixers.util.Pair;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public class FPSMDataManager {
    private static final Gson MAP_JSON = new GsonBuilder().serializeNulls().setPrettyPrinting().create();
    public enum DeleteStatus {
        DELETED,
        NOT_FOUND,
        FAILED
    }

    private final Map<Class<?>, Pair<String, ISavePort<?>>> registry = new HashMap<>();
    private record WriteAction(String name, Path path, boolean mapMode, Consumer<FPSMDataManager> handler) {}
    public record SaveFailure(String mode, String map, Path path, String step, RuntimeException cause) {}
    public record SaveReport(int savedMaps, int completedCallbacks, int blockedModes, List<SaveFailure> failures) {
        public SaveReport { failures = List.copyOf(failures); }
    }

    private static final class Batch {
        final List<SaveFailure> failures = new ArrayList<>();
        int savedMaps;

        void fail(String mode, String map, Path path, String step, RuntimeException failure) {
            failures.add(new SaveFailure(mode, map, path, step, failure));
            LogUtils.getLogger().error("Save failed mode={} map={} path={} step={}", mode, map, path, step, failure);
        }
    }

    private final List<WriteAction> writeActions = new ArrayList<>();
    private Batch batch;
    private final File levelData;
    private File globalData;
    private final File legacyRoot;
    private final ServerMapStorage storage;
    private final Map<Class<?>, String> mapTypes = new HashMap<>();
    private final java.util.Set<String> deferredReads = new java.util.HashSet<>();

    public FPSMDataManager(MinecraftServer server) {
        storage = ServerMapStorage.get(server);
        legacyRoot = storage.paths().legacy().toFile();
        levelData = new File(legacyRoot, fixName(server.getWorldData().getLevelName()));
    }

    /** Kept for existing callers; new storage is always bound to the active save. */
    public FPSMDataManager(String levelName) {
        this(java.util.Objects.requireNonNull(ServerLifecycleHooks.getCurrentServer(), "Server not ready"));
    }

    private File directory(String folder, ISavePort<?> port) {
        if (!port.isGlobal()) return new File(levelData, folder);
        if (globalData == null) globalData = resolveGlobalData(legacyRoot);
        return new File(globalData, folder);
    }

    public <T> void registerMapData(Class<T> clazz, MapStorageRegistration registration, SaveHolder<T> holder) {
        if (holder.isGlobal() || registry.containsKey(clazz)) throw new IllegalArgumentException("Invalid map registration");
        storage.migration().register(registration);
        registry.put(clazz, Pair.of(registration.directory(), holder));
        mapTypes.put(clazz, registration.mode());
        writeActions.add(new WriteAction(registration.mode(), storage.paths().mode(registration.directory()),
                true, holder.writeHandler()));
    }

    public <T> void registerData(Class<T> clazz, String folderName, SaveHolder<T> saveHolder) {
        String fixedFolderName = fixName(folderName);
        registry.put(clazz, Pair.of(fixedFolderName, saveHolder));
        File dataFolder = directory(fixedFolderName, saveHolder);
        if (!dataFolder.exists() && !dataFolder.mkdirs()) {
            throw new RuntimeException("Failed to create data folder " + dataFolder);
        }
        writeActions.add(new WriteAction(fixedFolderName, dataFolder.toPath(), false, saveHolder.writeHandler()));
    }

    /** Compare native projections without constructing a replacement map or running save callbacks. */
    public boolean sameMapDefinition(String mode, JsonObject disk, JsonObject live) {
        for (var entry : mapTypes.entrySet()) {
            if (!entry.getValue().equals(mode)) continue;
            var codec = registry.get(entry.getKey()).getSecond().codec();
            return MapDefinitionComparison.compare(projection(codec, disk), projection(codec, live)).matches();
        }
        throw new IllegalStateException("Missing map codec for " + mode);
    }

    private static <T> JsonObject projection(Codec<T> codec, JsonObject definition) {
        return MapDefinitionCodec.encode(codec, MapDefinitionCodec.decode(codec, definition));
    }

    public <T> void saveData(T data, String fileName, boolean overwrite) {
        Pair<String, ISavePort<?>> pair = registry.get(data.getClass());
        if (pair == null) {
            throw new RuntimeException("Unregistered save data " + data.getClass().getName());
        }
        ISavePort<T> savePort = (ISavePort<T>) pair.getSecond();
        if (mapTypes.containsKey(data.getClass())) {
            String mode = mapTypes.get(data.getClass());
            storage.requireAvailable(mode);
            if (storage.migration().blocksMap(mode, fileName)) throw new IllegalStateException("Map requires migration: " + fileName);
            Path file = storage.paths().map(pair.getFirst(), fileName).resolve("map.json");
            try {
                StorageFiles.checkPath(file);
                var registration = storage.migration().registration(mode);
                String before = Files.notExists(file) ? null : Files.readString(file);
                storage.requireManagementSource(mode, fileName, before);
                var previous = before == null ? null : registration.readDefinition(before);
                if (batch != null) CodMapPersistence.requireBatchSource(mode, fileName, previous);
                T value = data;
                if (previous != null && (!overwrite || !(registration.validateMap() instanceof MapStorageRegistration.DefinitionPolicy))) {
                    T old = savePort.decodeFromJson(previous.deepCopy());
                    if (!overwrite) value = savePort.mergeHandler(old, data);
                }
                var definition = registration.prepareDefinition(fileName, previous, savePort.encodeToJson(value).getAsJsonObject());
                if (batch != null && registration.validateMap() instanceof MapStorageRegistration.DefinitionPolicy policy
                        && policy.requireUnchangedBatchDefinition()) {
                    // Editors publish synchronously or by transaction. A bulk callback owns no changes.
                    // Compare both codec projections to tolerate omitted defaults in historical layouts.
                    if (previous == null) throw new IllegalStateException("Map missing during bulk save: " + file);
                    var disk = savePort.encodeToJson(savePort.decodeFromJson(previous.deepCopy()));
                    var live = savePort.encodeToJson(savePort.decodeFromJson(definition));
                    if (!MapDefinitionComparison.compare(disk, live).matches()) {
                        throw new IllegalStateException("Map changed outside editor: " + file);
                    }
                    return; // Keep exact bytes, including extensions unrepresented by the codec.
                }
                String after = MAP_JSON.toJson(definition);
                if (before == null) {
                    StorageFiles.create(file, after);
                } else if (!after.equals(before)) {
                    StorageFiles.checkPath(file);
                    if (!before.equals(Files.readString(file))) {
                        throw new IllegalStateException("Map changed during save: " + file);
                    }
                    StorageFiles.write(file, after);
                }
            } catch (Exception e) { throw new IllegalStateException("Failed to save map " + file, e); }
            return;
        }
        File targetDir = directory(pair.getFirst(), savePort);
        savePort.getWriter(data, fixName(fileName), overwrite).accept(targetDir);
    }

    public <T> void saveData(T data, String fileName) {
        saveData(data, fileName, false);
    }

    public DeleteStatus deleteData(Class<?> clazz, String fileName) {
        Pair<String, ISavePort<?>> pair = registry.get(clazz);
        if (pair == null) {
            throw new RuntimeException("Unregistered save data " + clazz.getName());
        }
        ISavePort<?> savePort = pair.getSecond();
        if (mapTypes.containsKey(clazz)) {
            String mode = mapTypes.get(clazz);
            try {
                storage.requireAvailable(mode);
                Path file = storage.paths().map(pair.getFirst(), fileName).resolve("map.json");
                if (!Files.exists(file)) return DeleteStatus.NOT_FOUND;
                storage.migration().archive(mode, fileName);
                return DeleteStatus.DELETED;
            } catch (Exception e) {
                LogUtils.getLogger().error("Failed to archive map {}/{}", mode, fileName, e);
                return DeleteStatus.FAILED;
            }
        }
        File targetDir = directory(pair.getFirst(), savePort);
        if (!targetDir.exists() || !targetDir.isDirectory()) {
            return DeleteStatus.NOT_FOUND;
        }
        File targetFile = new File(targetDir, fixName(fileName) + "." + savePort.getFileType());
        if (!targetFile.exists()) {
            return DeleteStatus.NOT_FOUND;
        }
        return targetFile.delete() ? DeleteStatus.DELETED : DeleteStatus.FAILED;
    }

    public void saveData() {
        saveAll();
    }

    /** Per-map fault boundary for bulk handlers only. Editor and mutation saves still throw. */
    public void saveMapInBatch(String mode, String name, Runnable write) {
        if (batch == null) {
            write.run();
            return;
        }
        Path file = storage.paths().root();
        try {
            String directory = storage.migration().registration(mode).directory();
            file = storage.paths().map(directory, name).resolve("map.json");
            write.run();
            batch.savedMaps++;
        } catch (RuntimeException failure) {
            batch.fail(mode, name, file, "save-map", failure);
        }
    }

    public SaveReport saveAll() {
        if (batch != null) throw new IllegalStateException("Recursive bulk save");
        batch = new Batch();
        int completed = 0;
        int blocked = 0;
        try {
            for (WriteAction action : List.copyOf(writeActions)) {
                try {
                    if (action.mapMode() && storage.blocked(action.name())) {
                        blocked++;
                        continue;
                    }
                    action.handler().accept(this);
                    completed++;
                } catch (RuntimeException failure) {
                    batch.fail(action.name(), "*", action.path(), "write-callback", failure);
                }
            }
            LogUtils.getLogger().info("Bulk save: savedMaps={} completedCallbacks={} blockedModes={} failures={}",
                    batch.savedMaps, completed, blocked, batch.failures.size());
            return new SaveReport(batch.savedMaps, completed, blocked, batch.failures);
        } finally {
            batch = null;
        }
    }

    public void readData() {
        for (var entry : registry.entrySet()) {
            if (mapTypes.containsKey(entry.getKey())) {
                var mode = mapTypes.get(entry.getKey());
                if (storage.deploymentPending(mode)) deferredReads.add(mode);
                else readMaps(mode, entry.getValue().getFirst(), entry.getValue().getSecond());
            } else {
                ISavePort<?> port = entry.getValue().getSecond();
                port.getReader().accept(directory(entry.getValue().getFirst(), port));
            }
        }
        storage.refresh();
    }

    /** Only modes actually skipped during startup may be loaded after a durability barrier. */
    public void resumeDeploymentReads() {
        if (deferredReads.isEmpty()) return;
        for (var entry : mapTypes.entrySet()) {
            String mode = entry.getValue();
            if (!deferredReads.contains(mode) || storage.blocked(mode)) continue;
            var handler = registry.get(entry.getKey());
            deferredReads.remove(mode);
            readMaps(mode, handler.getFirst(), handler.getSecond());
        }
    }

    private <T> void readMaps(String mode, String directory, ISavePort<T> port) {
        if (storage.blocked(mode)) return;
        Path root = storage.paths().mode(directory);
        try {
            StorageFiles.checkPath(root);
            if (!Files.isDirectory(root)) return;
            try (var folders = Files.list(root)) {
                for (Path folder : folders.toList()) {
                    Path file = folder.resolve("map.json");
                    if (!folder.getFileName().toString().startsWith("m-") || !Files.isRegularFile(file)) continue;
                    try {
                        StorageFiles.checkPath(file);
                        var json = storage.migration().registration(mode).readDefinition(Files.readString(file));
                        String name = json.get("mapName").getAsString();
                        if (!storage.paths().map(directory, name).equals(folder)) throw new IllegalStateException("Map directory/name mismatch");
                        if (storage.migration().blocksMap(mode, name)) throw new IllegalStateException("Legacy rules or incomplete migration");
                        port.readHandler().accept(port.decodeFromJson(json));
                    } catch (Exception e) { LogUtils.getLogger().error("Cannot load map {}", file, e); }
                }
            }
        } catch (Exception e) { LogUtils.getLogger().error("Cannot scan mode maps {}", root, e); }
    }

    public static boolean checkOrCreateFile(File file) {
        return file.exists() || file.mkdirs();
    }

    public static String fixName(String fileName) {
        String fixed = fileName;
        for (String charToReplace : new String[]{"\\", "/", ":", "*", "?", "\"", "<", ">", "|"}) {
            fixed = fixed.replace(charToReplace, "");
        }
        return fixed;
    }

    private static File resolveGlobalData(File root) {
        File configFile = new File(root, "config.json");
        try {
            StorageFiles.checkPath(configFile.toPath());
            if (Files.notExists(configFile.toPath())) {
                File defaultGlobal = new File(root, "global");
                Map<String, String> config = Map.of("globalDataPath", defaultGlobal.getCanonicalPath());
                StorageFiles.create(configFile.toPath(), new Gson().toJson(config));
                return defaultGlobal;
            }
            Map<String, String> config = new Gson().fromJson(
                    Files.readString(configFile.toPath()),
                    new TypeToken<Map<String, String>>() {
                    }.getType()
            );
            String dataPath = config.get("globalDataPath");
            if (dataPath == null || dataPath.isBlank()) {
                throw new RuntimeException("Missing globalDataPath");
            }
            return new File(dataPath);
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot load global data location from " + configFile, failure);
        }
    }
}
