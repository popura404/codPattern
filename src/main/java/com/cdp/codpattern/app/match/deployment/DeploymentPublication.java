package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.config.storage.MapStorageRegistration;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Single-file compare, publish and verify. A rollback never overwrites an unrelated external write. */
record DeploymentPublication(Path path, MapStorageRegistration registration, String original, String updated,
                             JsonObject candidate, JsonObject expectedRuntime) {
    private static final Gson JSON = new GsonBuilder().serializeNulls().setPrettyPrinting().create();

    static DeploymentPublication prepare(ServerMapStorage storage, DeploymentAdapter adapter, JsonObject captured,
                                         DeploymentChangeSet changes) throws IOException {
        var room = changes.room();
        storage.requireAvailable(room.gameType());
        if (storage.migration().blocksMap(room.gameType(), room.mapName())) throw new IOException("Pending migration");
        var registration = storage.migration().registration(room.gameType());
        var path = storage.paths().map(registration.directory(), room.mapName()).resolve("map.json");
        StorageFiles.checkPath(path);
        var original = Files.readString(path);
        var source = registration.readDefinition(original);
        var proposed = adapter.prepare(source, captured.deepCopy(), changes);
        // The adapter merged opaque data by revision-local source index. Re-merging the old arrays by
        // coordinates here would wrongly attach extensions to a different point after a move or swap.
        var candidate = registration.prepareDefinition(room.mapName(), null, proposed.persisted());
        var text = JSON.toJson(candidate);
        if (!MapDefinitionComparison.compare(candidate, registration.readDefinition(text)).matches())
            throw new IllegalArgumentException("Lossy map serialization");
        return new DeploymentPublication(path, registration, original, text, candidate, proposed.runtime());
    }

    void publish() throws IOException {
        if (!read().equals(original)) throw new IOException("Map changed during deployment");
        StorageFiles.write(path, updated);
    }

    void verify() throws IOException {
        var text = read();
        if (!text.equals(updated) || !MapDefinitionComparison.compare(candidate, registration.readDefinition(text)).matches())
            throw new IOException("Published map differs from candidate");
    }

    void restore() throws IOException {
        String current = read();
        if (original.equals(current)) return;
        if (!current.equals(updated)) throw new IOException("Unknown map contents during rollback");
        StorageFiles.write(path, original);
        if (!original.equals(read())) throw new IOException("Unverified map rollback");
    }

    private String read() throws IOException {
        StorageFiles.checkPath(path);
        return Files.readString(path);
    }
}
