package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProvider;
import com.cdp.codpattern.app.match.deployment.api.DeploymentResources;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static com.cdp.codpattern.app.match.deployment.DeploymentResourcesPlan.*;

/** Identity changes use a single management decision, never a second deployment journal. */
public final class DeploymentFacilities {
    private DeploymentFacilities() {}
    private static final Gson JSON = new Gson();
    private static final Map<ServerMapStorage, LinkedHashMap<UUID, Ticket>> WAITING = new WeakHashMap<>();

    /**
     * Forward server-side facility Block.onRemove calls before super. This can only revoke
     * a physical claim. A power change alone does not remove the underlying facility.
     */
    public static void onRemoved(ServerLevel level, BlockPos pos, BlockState previous, BlockState next) {
        FacilityReplacements.removed(level, pos, previous, next);
    }

    /**
     * Check the exact live state immediately before mirroring a gameplay change. This is only a
     * veto: the caller must first validate its own room, dimension, position, block and facing.
     * No chunk is loaded and no ownership or edit permission is granted. Do not cache the result.
     */
    public static boolean matchesForSync(ServerLevel level, BlockPos pos, BlockState expected) {
        if (level == null || pos == null || expected == null || !level.getServer().isSameThread()
                || !level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && !expected.isAir() && chunk.getBlockState(pos).equals(expected)
                && !FacilityReplacements.invalidated(chunk, pos);
    }

    /**
     * Confirm an existing runtime cleanup before retiring its own recovery record. Server thread,
     * loaded chunks only, at most 2048 coordinates. False or an exception requires retaining the
     * record. This never removes a block or transfers ownership.
     */
    public static boolean confirmRemoval(ServerLevel level, Block removed, Collection<BlockPos> positions)
            throws IOException {
        return DeploymentBlocks.confirmRemoval(level, removed, positions);
    }

    /** Only checksums persist in the management record. Reconstruct positions from the verified archive. */
    public record Approval(String definition, String source, String target) {
        public Approval {
            if (!definition.matches("[0-9a-f]{64}") || !source.matches("[0-9a-f]{64}")
                    || !target.isEmpty() && !target.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid facility approval");
        }
    }

    public record Plan(Approval approval, String renamed) {
        public void stage(Path target) throws IOException {
            var path = target.resolve(MANIFEST);
            requireDigest(path, approval.source);
            StorageFiles.write(path, renamed);
            requireDigest(path, approval.target);
        }

        public boolean verify(Path relative, Path original, Path copy) throws IOException {
            if (!relative.equals(Path.of(MANIFEST))) return false;
            requireDigest(original, approval.source);
            requireDigest(copy, approval.target);
            return true;
        }
    }

    public static final class Pending extends IOException {
        private Pending() { super("Awaiting durable facility cleanup"); }
    }

    private record Ticket(RoomId room, String dimension, Set<BlockPos> positions, Approval approval, boolean applied) {}
    private record Layout(Manifest manifest, List<DeploymentBlocks.Change> removals) {}

    private static Optional<DeploymentResources> provider(RoomId room) {
        return ModeModules.catalog().deploymentProvider(room.gameType()).flatMap(DeploymentProvider::resources)
                .filter(r -> r.managementLayout().isPresent() && !r.blocks().isEmpty());
    }

    public static boolean supported(MinecraftServer server, RoomId room) {
        if (!DeploymentGateway.hasAssets(server, room)) return true;
        try { return provider(room).isPresent(); }
        catch (RuntimeException | LinkageError unavailable) { return false; }
    }

    private static String hash(String text) {
        return com.cdp.codpattern.network.map.DeploymentFrame.digest(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void requireDigest(Path file, String expected) throws IOException {
        StorageFiles.checkPath(file);
        if (!Files.isRegularFile(file) || Files.size(file) > 32L * 1024 * 1024
                || !StorageFiles.digest(file).equals(expected)) throw new IOException("Facility file changed: " + file);
    }

    private static String encoded(Manifest manifest) {
        return JSON.toJson(new DeploymentResourcesPlan.Record(manifest, digest(manifest)));
    }

    private static Map<BlockPos, Claim> layout(DeploymentResources resource, JsonObject definition) throws IOException {
        var result = new LinkedHashMap<BlockPos, Claim>();
        var ids = new HashSet<String>();
        for (var entry : resource.managementLayout().orElseThrow().apply(definition.deepCopy())) {
            var block = resource.blocks().get(entry.kind());
            var facing = resource.horizontalFacings().get(entry.kind());
            if (block == null || facing == null || !ids.add(entry.owner()))
                throw new IOException("Unsupported or ambiguous facility " + entry.owner());
            var p = entry.position();
            var claim = new Claim(entry.owner(), DeploymentBlocks.image(block, facing), p.getX(), p.getY(), p.getZ());
            if (result.put(p, claim) != null) throw new IOException("Conflicting facility positions");
        }
        return result;
    }

    private static Layout inspect(MinecraftServer server, RoomId room, Path root, String text,
                                  String mapText, JsonObject live, UUID operation) throws IOException {
        var storage = ServerMapStorage.get(server);
        var world = ToolWorldIdentity.get(server);
        var m = decode(text, world);
        if (!m.room().equals(room) || m.claims().isEmpty()
                || !JsonParser.parseString(text).equals(JsonParser.parseString(encoded(m))))
            throw new IOException("Unrecognized facility manifest");
        var resource = provider(room).orElseThrow(() -> new IOException("Facility provider unavailable"));
        var definition = storage.migration().registration(room.gameType()).readDefinition(mapText);
        if (!room.mapName().equals(definition.get("mapName").getAsString())
                || !m.dimension().equals(definition.get("levelName").getAsString()))
            throw new IOException("Invalid facility room identity");
        var expected = layout(resource, definition);
        if (live != null && !expected.equals(layout(resource, live)))
            throw new IOException("Disk and runtime facilities differ");
        var positions = new HashSet<BlockPos>();
        var changes = new ArrayList<DeploymentBlocks.Change>();
        for (var claim : m.claims()) {
            var pos = claim.pos();
            if (!positions.add(pos) || !claim.equals(expected.get(pos))
                    || DeploymentTransactionJournal.reservedByDeployment(server, m.dimension(), pos)
                    || heldByOther(storage, m.dimension(), pos, operation))
                throw new IOException("Facility ownership conflict at " + pos);
            changes.add(new DeploymentBlocks.Change(m.dimension(), claim.x(), claim.y(), claim.z(),
                    claim.owner(), claim.material(), DeploymentBlocks.AIR, "", ""));
        }
        if (expected.size() != positions.size()) throw new IOException("Incomplete facility ownership");
        checkOtherOwners(storage, root, world, m.dimension(), positions);
        return new Layout(m, List.copyOf(changes));
    }

    /** Before preparing an archive, check every block without modifying the level. */
    public static Plan prepare(ServerLevel level, RoomId room, RoomId target, Path root, JsonObject live)
            throws IOException {
        var source = read(root.resolve(MANIFEST));
        if (source.isEmpty()) throw new IOException("Missing facility manifest");
        String text = source.get();
        String map = Files.readString(root.resolve("map.json"));
        var data = inspect(level.getServer(), room, root, text, map, live, null);
        var m = data.manifest;
        if (!m.dimension().equals(level.dimension().location().toString()))
            throw new IOException("Different facility dimension");
        String renamed = "";
        if (target != null) {
            renamed = encoded(new Manifest(m.world(), target, m.dimension(), m.claims()));
        } else {
            // Keep the block engine's 256-cell and adjacent-facility safety limits.
            DeploymentBlocks.validate(level.getServer(), room, data.removals);
            for (var c : data.removals)
                DeploymentBlocks.prepare(level, c.pos(), c.owner(), c.before(), c.after(), false);
        }
        return new Plan(new Approval(hash(map), hash(text), target == null ? "" : hash(renamed)), renamed);
    }

    /** Check both copies at the commit boundary and again after a restart. */
    public static void verifyRename(MinecraftServer server, RoomId room, RoomId target, Path old, Path renamed,
                                    Approval approval) throws IOException {
        if (approval == null) {
            requireAbsent(renamed);
            return;
        }
        requireDigest(old.resolve("map.json"), approval.definition);
        requireDigest(old.resolve(MANIFEST), approval.source);
        requireDigest(renamed.resolve(MANIFEST), approval.target);
        var text = read(renamed.resolve(MANIFEST)).orElseThrow();
        var definition = renamed.resolve("map.json");
        StorageFiles.checkPath(definition);
        if (Files.size(definition) > 32L * 1024 * 1024) throw new IOException("Oversized map definition");
        var layout = inspect(server, target, renamed, text, Files.readString(definition), null, null);
        var m = layout.manifest;
        if (!hash(text).equals(approval.target)) throw new IOException("Changed target manifest");
        var original = decode(read(old.resolve(MANIFEST)).orElseThrow(), m.world());
        if (!room.equals(original.room()) || !original.dimension().equals(m.dimension())
                || !original.claims().equals(m.claims())) throw new IOException("Rename changed facility ownership");
    }

    public static void verifyArchive(Path archive, Approval approval) throws IOException {
        if (approval == null) {
            requireAbsent(archive);
            return;
        }
        requireDigest(archive.resolve(MANIFEST), approval.source);
        requireDigest(archive.resolve("map.json"), approval.definition);
    }

    private static void requireAbsent(Path root) throws IOException {
        if (read(root.resolve(MANIFEST)).isPresent()) throw new IOException("Unapproved facility manifest");
    }

    /** No world writes before the durable COMMITTED record. Replaying a partial delete is idempotent. */
    public static void finishDelete(MinecraftServer server, UUID id, RoomId room, Path archive,
                                    Approval approval) throws IOException {
        verifyArchive(archive, approval);
        if (approval == null) return;
        var text = read(archive.resolve(MANIFEST)).orElseThrow();
        var map = Files.readString(archive.resolve("map.json"));
        if (!approval.source.equals(hash(text)) || !approval.definition.equals(hash(map)))
            throw new IOException("Archive changed during recovery");
        var data = inspect(server, room, archive, text, map, null, id);
        var storage = ServerMapStorage.get(server);
        var held = WAITING.computeIfAbsent(storage, ignored -> new LinkedHashMap<>());
        var positions = Set.copyOf(data.removals.stream().map(DeploymentBlocks.Change::pos).toList());
        var next = new Ticket(room, data.manifest.dimension(), positions, approval, false);
        var ticket = held.computeIfAbsent(id, ignored -> next);
        if (!ticket.room.equals(room) || !ticket.dimension.equals(next.dimension)
                || !ticket.approval.equals(approval) || !ticket.positions.equals(positions))
            throw new IOException("Deferred facility identity changed");
        storage.holdDeployment(room.gameType(), id);
        try {
            if (!ticket.applied) {
                DeploymentBlocks.apply(server, room, data.removals, true);
                held.put(id, new Ticket(room, ticket.dimension, ticket.positions, approval, true));
            }
            if (DeploymentBlocks.durable(server, room, data.removals, true)) return;
        } catch (DeploymentBlocks.Unavailable unavailable) {
            // Wait for natural chunk loading. A reopened record still verifies both accepted block images.
        }
        throw new Pending();
    }

    public static void release(ServerMapStorage storage, UUID id) {
        var held = WAITING.get(storage);
        if (held == null) return;
        var ticket = held.remove(id);
        if (ticket != null) storage.releaseDeployment(ticket.room.gameType(), id);
        if (held.isEmpty()) WAITING.remove(storage);
    }

    public record Retry(UUID id, RoomId room, Approval approval) {}

    public static Optional<Retry> next(ServerMapStorage storage) {
        var held = WAITING.get(storage);
        if (held == null) return Optional.empty();
        for (var entry : held.entrySet()) {
            if (!storage.canRecoverDeployment(entry.getValue().room.gameType())) continue;
            UUID id = entry.getKey();
            var ticket = held.remove(id);
            held.put(id, ticket);
            return Optional.of(new Retry(id, ticket.room, ticket.approval));
        }
        return Optional.empty();
    }

    static boolean reserved(ServerMapStorage storage, String dimension, BlockPos pos) {
        return heldByOther(storage, dimension, pos, null);
    }

    private static boolean heldByOther(ServerMapStorage storage, String dimension, BlockPos pos, UUID id) {
        var held = WAITING.get(storage);
        if (held != null) for (var entry : held.entrySet()) {
            var ticket = entry.getValue();
            if (!entry.getKey().equals(id) && dimension.equals(ticket.dimension) && ticket.positions.contains(pos))
                return true;
        }
        return false;
    }
}
