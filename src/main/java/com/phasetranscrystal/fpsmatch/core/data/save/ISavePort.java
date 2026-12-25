package com.phasetranscrystal.fpsmatch.core.data.save;

import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.MalformedInputException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Consumer;

public interface ISavePort<T> {
    Codec<T> codec();

    default Consumer<T> readHandler() {
        return data -> {
        };
    }

    default T decodeFromJson(JsonElement json) {
        return codec().decode(JsonOps.INSTANCE, json)
                .getOrThrow(false, error -> {
                    throw new RuntimeException(error);
                })
                .getFirst();
    }

    default JsonElement encodeToJson(T data) {
        return codec().encodeStart(JsonOps.INSTANCE, data)
                .getOrThrow(false, error -> {
                    throw new RuntimeException(error);
                });
    }

    default T readSpecificFile(File directory, String fileName) {
        if (!directory.exists() || !directory.isDirectory()) {
            return null;
        }
        File file = new File(directory, fileName + "." + getFileType());
        if (!file.exists() || !file.isFile()) {
            return null;
        }
        try {
            return readFile(file.toPath());
        } catch (Exception ignored) {
            return null;
        }
    }

    private T readFile(Path file) throws IOException {
        StorageFiles.checkPath(file);
        String contents;
        try {
            contents = Files.readString(file);
        } catch (MalformedInputException legacy) {
            // Before UTF-8 saves this port wrote with the JVM's default charset.
            contents = Files.readString(file, Charset.defaultCharset());
        }
        JsonElement json = new Gson().fromJson(contents, JsonElement.class);
        if (json == null || json.isJsonNull()) throw new IOException("Empty save file " + file);
        return decodeFromJson(json);
    }

    private Path destination(File directory, String fileName) {
        Path root = directory.toPath().toAbsolutePath().normalize();
        Path file = root.resolve(fileName + "." + getFileType()).normalize();
        if (!root.equals(file.getParent())) throw new IllegalArgumentException("Unsafe save filename " + fileName);
        return file;
    }

    default boolean createNewDataFile(File directory, String fileName, T initialData) throws IOException {
        Path file = destination(directory, fileName);
        if (Files.exists(file)) return false;
        try {
            StorageFiles.create(file, new GsonBuilder().setPrettyPrinting().create().toJson(encodeToJson(initialData)));
            return true;
        } catch (FileAlreadyExistsException exists) {
            return false;
        }
    }

    default Consumer<File> getReader() {
        return directory -> {
            if (!directory.exists()) {
                directory.mkdirs();
                return;
            }
            if (!directory.isDirectory()) {
                return;
            }
            for (File file : Objects.requireNonNull(directory.listFiles())) {
                if (!file.isFile() || !file.getName().endsWith("." + getFileType())) {
                    continue;
                }
                try {
                    readHandler().accept(readFile(file.toPath()));
                } catch (Exception ignored) {
                }
            }
        };
    }

    default Consumer<File> getWriter(T data, String fileName, boolean overwrite) {
        return directory -> {
            Path file = destination(directory, fileName);
            try {
                boolean create = Files.notExists(file);
                T merged = data;
                if (!create) {
                    T oldData = readFile(file);
                    if (!overwrite) merged = mergeHandler(oldData, data);
                }
                String json = new GsonBuilder().setPrettyPrinting().create().toJson(encodeToJson(merged));
                if (create) StorageFiles.create(file, json);
                else StorageFiles.write(file, json);
            } catch (Exception e) {
                throw new RuntimeException("Failed to write save file " + file, e);
            }
        };
    }

    default boolean isGlobal() {
        return false;
    }

    default T mergeHandler(T oldData, T newData) {
        return newData;
    }

    default String getFileType() {
        return "json";
    }
}
