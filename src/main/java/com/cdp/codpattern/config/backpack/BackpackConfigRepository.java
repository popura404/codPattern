package com.cdp.codpattern.config.backpack;

import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

public final class BackpackConfigRepository {
    private static final Logger LOGGER = LoggerFactory.getLogger(BackpackConfigRepository.class);
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .excludeFieldsWithModifiers(Modifier.TRANSIENT)
            .create();

    private static Path serverConfigPath;
    private static BackpackConfig serverConfig;
    private static RepositoryException loadFailure;

    public enum Operation { READ, PARSE, WRITE }

    public static final class RepositoryException extends IllegalStateException {
        private final Operation operation;
        private final Path path;

        private RepositoryException(Operation operation, Path path, Throwable cause) {
            super("Cannot " + operation.name().toLowerCase(java.util.Locale.ROOT)
                    + " backpack configuration at " + path, cause);
            this.operation = operation;
            this.path = path;
        }

        public Operation getOperation() { return operation; }
        public Path getPath() { return path; }
    }

    private BackpackConfigRepository() {
    }

    public static void clear() {
        serverConfig = null;
        serverConfigPath = null;
        loadFailure = null;
    }

    public static BackpackConfig loadOrCreate(Path path) {
        try {
            BackpackConfig loaded = readOrCreate(path);
            serverConfigPath = path;
            serverConfig = loaded;
            loadFailure = null;
            return loaded;
        } catch (RepositoryException failure) {
            // Never let a later cached read/save replace an unreadable configuration.
            serverConfigPath = null;
            serverConfig = null;
            loadFailure = failure;
            throw failure;
        }
    }

    private static BackpackConfig readOrCreate(Path path) {
        String json;
        try {
            StorageFiles.checkPath(path);
            json = Files.readString(path);
        } catch (NoSuchFileException missing) {
            BackpackConfig created = new BackpackConfig();
            write(path, created, true);
            return created;
        } catch (IOException | SecurityException failure) {
            throw failure(Operation.READ, path, failure);
        }
        try {
            BackpackConfig loaded = GSON.fromJson(json, BackpackConfig.class);
            if (loaded == null || loaded.getPlayerData() == null) {
                throw new JsonParseException("Expected a backpack configuration object with player data");
            }
            for (BackpackConfig.PlayerBackpackData player : loaded.getPlayerData().values()) {
                if (player == null || player.getBackpacks_MAP() == null) {
                    throw new JsonParseException("Player backpack data must contain a backpack map");
                }
                player.changes = loaded.changes;
                for (BackpackConfig.Backpack backpack : player.getBackpacks_MAP().values()) {
                    if (backpack == null || backpack.getItem_MAP() == null) {
                        throw new JsonParseException("Backpack data must contain an item map");
                    }
                    backpack.changes = loaded.changes;
                    backpack.migrateSlots();
                }
            }
            return loaded;
        } catch (RuntimeException failure) {
            throw failure(Operation.PARSE, path, failure);
        }
    }

    public static BackpackConfig.PlayerBackpackData loadOrCreatePlayer(String uuid, Path path) {
        ensureLoaded(path);
        boolean created = !serverConfig.getPlayerData().containsKey(uuid);
        BackpackConfig.PlayerBackpackData playerData = serverConfig.getOrCreatePlayerData(uuid);
        if (serverConfig.changes.pending || !isWritableFile(path)) {
            try {
                save();
            } catch (RepositoryException failure) {
                if (created) serverConfig.getPlayerData().remove(uuid, playerData);
                throw failure;
            }
        }
        return playerData;
    }

    // A cached read used to restore a removed file or report WRITE for an invalid destination.
    private static boolean isWritableFile(Path path) {
        try {
            return Files.isRegularFile(path) && Files.isWritable(path);
        } catch (SecurityException ignored) {
            return false; // Let the actual write report its original cause.
        }
    }

    public static BackpackConfig getConfig() {
        if (loadFailure != null) {
            throw loadFailure;
        }
        if (serverConfig == null) {
            serverConfig = new BackpackConfig();
        }
        return serverConfig;
    }

    public static void setConfig(BackpackConfig config) {
        serverConfig = config;
        if (config != null) config.changes.pending = true;
    }

    public static BackpackConfig.PlayerBackpackData getOrCreatePlayerData(String uuid) {
        return getConfig().getOrCreatePlayerData(uuid);
    }

    /** Selecting an existing loadout succeeds even when it is already equipped. */
    public static boolean selectBackpack(BackpackConfig.PlayerBackpackData player, int id) {
        if (!player.getBackpacks_MAP().containsKey(id)) return false;
        int previous = player.getSelectedBackpack();
        if (previous == id) return true;
        player.setSelectedBackpack(id);
        try {
            save();
        } catch (RepositoryException failure) {
            player.setSelectedBackpack(previous);
            throw failure;
        }
        return true;
    }

    /** The packet validates and trims the requested name before loading player data. */
    public static boolean renameBackpack(BackpackConfig.PlayerBackpackData player, int id, String name) {
        BackpackConfig.Backpack backpack = player.getBackpacks_MAP().get(id);
        if (backpack == null) return false;
        String previous = backpack.getName();
        if (name.equals(previous)) return true;
        backpack.setName(name);
        try {
            save();
        } catch (RepositoryException failure) {
            backpack.setName(previous);
            throw failure;
        }
        return true;
    }

    public static int addCustomBackpack(String uuid) {
        BackpackConfig.PlayerBackpackData playerData = getConfig().getOrCreatePlayerData(uuid);
        int selectedBeforeAdd = playerData.getSelectedBackpack();
        int id = playerData.getNextAvailableId();
        if (id == 0) {
            return -1;
        }

        BackpackConfig.Backpack newBackpack = BackpackConfig.createPreset(
                BackpackConfig.getItemDataADDP(), BackpackConfig.getItemDataADDS());

        if (playerData.addBackpack(id, newBackpack)) {
            if (playerData.getBackpacks_MAP().containsKey(selectedBeforeAdd)) {
                playerData.setSelectedBackpack(selectedBeforeAdd);
            }
            try {
                save();
            } catch (RepositoryException failure) {
                playerData.getBackpacks_MAP().remove(id);
                playerData.setSelectedBackpack(selectedBeforeAdd);
                throw failure;
            }
            return id;
        }
        return -1;
    }

    /** Always flush explicit edits, including direct map writes by addons. */
    public static void save() {
        if (loadFailure != null) {
            throw loadFailure;
        }
        if (serverConfigPath == null || serverConfig == null) {
            throw failure(Operation.WRITE, serverConfigPath,
                    new IllegalStateException("Backpack configuration has not been loaded"));
        }
        serverConfig.changes.pending = true;
        write(serverConfigPath, serverConfig, false);
        serverConfig.changes.pending = false;
    }

    private static void write(Path path, BackpackConfig config, boolean create) {
        try {
            String json = GSON.toJson(config);
            if (create) StorageFiles.create(path, json);
            else StorageFiles.write(path, json);
        } catch (IOException | RuntimeException failure) {
            throw failure(Operation.WRITE, path, failure);
        }
    }

    private static RepositoryException failure(Operation operation, Path path, Throwable cause) {
        RepositoryException failure = new RepositoryException(operation, path, cause);
        LOGGER.error("Backpack configuration {} failed at {}", operation, path, cause);
        return failure;
    }

    private static void ensureLoaded(Path path) {
        if (serverConfig == null || serverConfigPath == null || !serverConfigPath.equals(path)) {
            loadOrCreate(path);
        }
    }
}
