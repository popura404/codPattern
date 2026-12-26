package com.cdp.codpattern.config.storage;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** Public addon contract. Validators must not construct maps or access live server state. */
public record MapStorageRegistration(
        String mode, String owner, String directory, List<String> legacyFolders,
        Consumer<JsonObject> validateMap, LegacyRules rules) {
    public MapStorageRegistration {
        if (mode == null || owner == null || validateMap == null) throw new IllegalArgumentException("Missing registration field");
        if (directory.startsWith("builtin/") && !owner.equals("codpattern")) {
            throw new IllegalArgumentException("builtin is reserved for codpattern");
        }
        new MapStoragePaths(Path.of("."), Path.of(".")).mode(directory);
        legacyFolders = List.copyOf(legacyFolders);
        for (String folder : legacyFolders) {
            if (!folder.equals(MapStoragePaths.legacyFileName(folder))) throw new IllegalArgumentException("Unsafe legacy folder");
        }
    }

    /** Opt-in for modes whose runtime codec represents only a subset of the on-disk document. */
    public interface DefinitionPolicy extends Consumer<JsonObject> {
        void preserveExtensions(JsonObject previous, JsonObject encoded);

        /** Opt in only when every map mutation is persisted by the editor itself.
         * A later shutdown save may verify the file but must never replace it. */
        default boolean requireUnchangedBatchDefinition() { return false; }
    }

    public JsonObject readDefinition(String text) throws IOException {
        JsonObject document;
        if (validateMap instanceof DefinitionPolicy) {
            try (var reader = new JsonReader(new StringReader(text))) {
                document = readUnique(reader, 0).getAsJsonObject();
                if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("Trailing map data");
            }
        } else {
            document = JsonParser.parseString(text).getAsJsonObject();
        }
        validateMap.accept(document.deepCopy());
        return document;
    }

    /** Both normal writes and rename preparation start from the same validated source identity. */
    public JsonObject prepareDefinition(String name, JsonObject previous, JsonObject encoded) {
        if (!name.equals(encoded.get("mapName").getAsString())
                || previous != null && !name.equals(previous.get("mapName").getAsString())) {
            throw new IllegalArgumentException("Map filename/identity mismatch: " + name);
        }
        JsonObject result = encoded.deepCopy();
        if (previous != null && validateMap instanceof DefinitionPolicy policy) {
            policy.preserveExtensions(previous, result);
        }
        validateMap.accept(result.deepCopy());
        return result;
    }

    private static final TypeAdapter<JsonElement> VALUE = new Gson().getAdapter(JsonElement.class);

    // JsonParser is lenient and silently overwrites duplicate names, including in opaque extensions.
    private static JsonElement readUnique(JsonReader reader, int depth) throws IOException {
        if (depth > 256) throw new IOException("Excessive map nesting");
        if (reader.peek() == JsonToken.BEGIN_OBJECT) {
            reader.beginObject();
            var object = new JsonObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (object.has(key)) throw new IOException("Duplicate map key at " + reader.getPath());
                object.add(key, readUnique(reader, depth + 1));
            }
            reader.endObject();
            return object;
        }
        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
            reader.beginArray();
            var array = new JsonArray();
            while (reader.hasNext()) array.add(readUnique(reader, depth + 1));
            reader.endArray();
            return array;
        }
        return VALUE.read(reader);
    }

    public record LegacyRules(String relativeRoot, Function<String, String> legacyMapDirectory,
                              Consumer<Path> validate) {
        public LegacyRules {
            Path path = Path.of(relativeRoot).normalize();
            if (path.isAbsolute() || path.startsWith("..") || !path.startsWith("serverconfig/codpattern")) {
                throw new IllegalArgumentException("Rules must be below serverconfig/codpattern");
            }
        }
        public Path root(MapStoragePaths paths) { return paths.world().resolve(relativeRoot); }
        public Path forMap(MapStoragePaths paths, String name) {
            Path root = root(paths);
            Path result = root.resolve(legacyMapDirectory.apply(name)).normalize();
            if (!result.startsWith(root) || result.equals(root)) throw new IllegalArgumentException("Unsafe rules path");
            return result;
        }
    }
}
