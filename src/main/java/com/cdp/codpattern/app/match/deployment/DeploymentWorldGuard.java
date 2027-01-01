package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.config.storage.MapStoragePaths;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.Gson;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.MissingMappingsEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * Forge can silently replace unknown blocks with air when it rewrites a chunk. Stop the
 * world read before that can happen to an owned facility. Only inspect a save during its
 * own synchronous registry load, never on a remote handshake or a mere item removal.
 */
@Mod.EventBusSubscriber(modid = "codpattern")
public final class DeploymentWorldGuard {
    private static final ThreadLocal<Set<ResourceLocation>> READING = new ThreadLocal<>();
    private static final Gson JSON = new Gson();

    private DeploymentWorldGuard() {}

    public static void beginRead() {
        READING.set(new HashSet<>());
    }

    @SubscribeEvent
    public static void missing(MissingMappingsEvent event) {
        var missing = READING.get();
        if (missing != null && event.getKey().equals(Registries.BLOCK)) {
            for (var entry : event.getAllMappings(Registries.BLOCK)) missing.add(entry.getKey());
        }
    }

    public static void finishRead(Path world) throws IOException {
        var missing = READING.get();
        READING.remove();
        if (missing == null || missing.isEmpty()) return;
        missing.removeIf(ForgeRegistries.BLOCKS::containsKey);
        if (missing.isEmpty()) return;
        // No map migration, storage initialization, world identity creation or directory writes.
        var paths = new MapStoragePaths(world, world);
        try {
            check(paths, missing);
        } catch (IOException | RuntimeException problem) {
            throw new IOException("recovery_required: restore the matching block provider before opening "
                    + world + " (" + problem.getMessage() + ")", problem);
        }
    }

    static void check(MapStoragePaths paths, Set<ResourceLocation> missing) throws IOException {
        DeploymentResourcesPlan.visitManifests(paths.root(), null,
                (dir, text) -> checkManifest(dir, text, missing));

        // A staged deletion may already have removed the live manifest. Neither a closed
        // receipt nor a completed archive is evidence of a currently deployed facility.
        var pending = paths.metadata().resolve("deployment-v2/transactions");
        StorageFiles.checkPath(pending);
        if (!Files.notExists(pending, NOFOLLOW_LINKS)) {
            try (var files = Files.newDirectoryStream(pending, "*.pending")) {
                int count = 0;
                for (var file : files) {
                    if (++count > 4096) throw new IOException("Too many pending transactions");
                    for (var change : DeploymentTransactionJournal.pendingImages(file)) {
                        requireBlock(file, change.before(), missing);
                        requireBlock(file, change.after(), missing);
                    }
                }
            }
        }
        var management = paths.metadata().resolve("management");
        StorageFiles.checkPath(management);
        if (Files.notExists(management, NOFOLLOW_LINKS)) return;
        try (var files = Files.newDirectoryStream(management, "*.json")) {
            int count = 0;
            for (var file : files) {
                if (++count > 128) throw new IOException("Too many management records");
                StorageFiles.checkPath(file);
                if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) > 1024 * 1024)
                    throw new IOException("Invalid management record " + file);
                var op = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                if (!op.has("facilities") || op.get("facilities").isJsonNull()
                        || !"DELETE".equals(op.get("kind").getAsString())
                        || "COMPLETE".equals(op.get("state").getAsString())) continue;
                // Never follow a path supplied by the record. Resolve only the UUID and
                // encoded map name inside this world's own trash, including restored copies.
                var target = Path.of(op.getAsJsonObject("archiveReceipt").get("target").getAsString());
                var id = UUID.fromString(target.getParent().getFileName().toString());
                var archive = paths.metadata().resolve("trash").resolve(id.toString())
                        .resolve(MapStoragePaths.mapDirectory(op.get("oldName").getAsString()));
                var text = DeploymentResourcesPlan.read(archive.resolve(DeploymentResourcesPlan.MANIFEST));
                if (text.isPresent()) checkManifest(archive, text.get(), missing);
            }
        }
    }

    private static void checkManifest(Path dir, String text, Set<ResourceLocation> missing) throws IOException {
        var record = JSON.fromJson(text, DeploymentResourcesPlan.Record.class);
        var manifest = record.manifest();
        if (manifest.claims().size() > 8192 || !DeploymentResourcesPlan.digest(manifest).equals(record.digest()))
            throw new IOException("Untrusted ownership manifest " + dir);
        for (var claim : manifest.claims()) requireBlock(dir, claim.material(), missing);
    }

    private static void requireBlock(Path source, String material, Set<ResourceLocation> missing) throws IOException {
        int properties = material.indexOf('[');
        var key = ResourceLocation.parse(properties < 0 ? material : material.substring(0, properties));
        if (missing.contains(key)) throw new IOException("Missing facility " + key + " at " + source);
    }
}
