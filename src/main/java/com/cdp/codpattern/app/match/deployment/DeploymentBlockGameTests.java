package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentBlocks.Change;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.cdp.codpattern.app.match.deployment.DeploymentBlocks.*;

/** World executor checks run in their own batch, exclusively on the disposable GameTest server. */
@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentBlockGameTests {
    private static final RoomId ROOM = RoomId.of("test", "block-images");
    private static final String GOLD = "minecraft:gold_block";
    private static final int ROUNDS = 10;

    private DeploymentBlockGameTests() {}

    @GameTest(template = "empty", batch = "deployment_block_images", timeoutTicks = 250)
    public static void blockImagesSurviveReplayAndRejectForeignChanges(GameTestHelper h) throws IOException {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "Requires a disposable GameTest world");
        var origin = findAirVolume(h);
        var opposite = origin.offset(3, 0, 3);
        h.assertTrue((origin.getX() >> 4) != (opposite.getX() >> 4)
                || (origin.getZ() >> 4) != (opposite.getZ() >> 4), "Expected a chunk seam");
        testImages(h, origin, opposite);
        externalReplacement(h, origin);
        confirmRuntimeCleanup(h, origin, opposite);
        System.out.println("PASS T11 cross-chunk replay, durable barrel, third-party inventory and neighbour guard");
        int tick = 0;
        for (int count : new int[]{1, 64, 256}) {
            for (int round = 0; round <= ROUNDS; round++) {
                int sample = round;
                h.runAfterDelay(++tick, () -> {
                    try {
                        measure(h, origin, count, sample);
                        if (count == 256 && sample == ROUNDS) h.succeed();
                    } catch (IOException failure) {
                        h.fail("Block measurement failed at " + count + "/" + sample + ": " + failure);
                    }
                });
            }
        }
    }

    private static void externalReplacement(GameTestHelper h, BlockPos pos) throws IOException {
        var level = h.getLevel();
        var server = level.getServer();
        var placed = prepare(level, pos, "external", AIR, GOLD, false);
        apply(server, ROOM, List.of(placed), true);
        try {
            var existing = level.getBlockState(pos);
            h.assertTrue(DeploymentFacilities.matchesForSync(level, pos, existing)
                    && !DeploymentFacilities.matchesForSync(level, pos, Blocks.IRON_BLOCK.defaultBlockState())
                    && !DeploymentFacilities.matchesForSync(level, pos.atY(level.getMaxBuildHeight()), existing),
                    "Runtime sync did not require the exact live state inside the world");
            var remote = pos.offset(1000000, 0, 1000000);
            var cache = level.getChunkSource();
            h.assertTrue(cache.getChunkNow(remote.getX() >> 4, remote.getZ() >> 4) == null
                    && !DeploymentFacilities.matchesForSync(level, remote, existing)
                    && cache.getChunkNow(remote.getX() >> 4, remote.getZ() >> 4) == null, "Loaded a remote chunk");
            h.assertTrue(!java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> DeploymentFacilities.matchesForSync(level, pos, existing)).join(), "Off-thread sync");
            var remove = prepare(level, pos, "external", GOLD, AIR, false);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            DeploymentFacilities.onRemoved(level, pos, existing, level.getBlockState(pos));
            level.setBlock(pos, existing, 2);
            h.assertTrue(!DeploymentFacilities.matchesForSync(level, pos, existing),
                    "Mirrored gameplay state to an identical replacement");
            refused(h, () -> prepare(level, pos, "external", GOLD, AIR, false), "Adopted a replacement");
            refused(h, () -> prepare(level, pos, "external", GOLD, GOLD, true), "Repaired a foreign cell");
            refused(h, () -> apply(server, ROOM, List.of(remove), true), "Deleted on replay");
            refused(h, () -> apply(server, ROOM, List.of(placed), false), "Deleted on rollback");
            refused(h, () -> durable(server, ROOM, List.of(placed), true), "Confirmed a foreign image");
            h.assertTrue(level.getBlockState(pos).equals(existing), "Changed foreign replacement");

            // Flush through the normal chunk save hooks and decode a new instance with the same address.
            h.assertTrue(DeploymentFacilities.confirmRemoval(level, Blocks.STONE, List.of(pos)), "Flush failed");
            var chunk = level.getChunkAt(pos);
            var saved = level.getChunkSource().chunkMap.read(chunk.getPos()).join().orElseThrow();
            var copy = new LevelChunk(level, chunk.getPos());
            FacilityReplacements.load(new ChunkDataEvent.Load(copy, saved, ChunkStatus.ChunkType.LEVELCHUNK));
            h.assertTrue(FacilityReplacements.invalidated(copy, pos)
                    && !FacilityReplacements.invalidated(copy, pos.above()), "Lost removal or contaminated neighbour");
            var damaged = saved.copy();
            damaged.putString("codpattern:removed_facilities_v1", "future data");
            var other = new LevelChunk(level, chunk.getPos());
            FacilityReplacements.load(new ChunkDataEvent.Load(other, damaged, ChunkStatus.ChunkType.LEVELCHUNK));
            var output = new net.minecraft.nbt.CompoundTag();
            FacilityReplacements.save(new ChunkDataEvent.Save(other, level, output));
            h.assertTrue(FacilityReplacements.invalidated(other, pos.above())
                    && "future data".equals(output.getString("codpattern:removed_facilities_v1")),
                    "Unrecognized replacement data was discarded or authorized");

            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            h.assertTrue(!DeploymentFacilities.matchesForSync(level, pos, existing),
                    "Mirrored gameplay state to an identical replacement");
            refused(h, () -> prepare(level, pos, "external", GOLD, AIR, false), "Implicit repair");
            var repair = prepare(level, pos, "external", GOLD, GOLD, true);
            apply(server, ROOM, List.of(repair), true);
            h.assertTrue(DeploymentFacilities.matchesForSync(level, pos, existing)
                    && !FacilityReplacements.invalidated(chunk, pos)
                    && FacilityReplacements.invalidated(copy, pos)
                    && durable(server, ROOM, List.of(repair), true), "Repair evidence missing or shared between chunks");
            apply(server, ROOM, List.of(remove), true);
            h.assertTrue(level.getBlockState(pos).is(Blocks.AIR)
                    && !DeploymentFacilities.matchesForSync(level, pos, Blocks.AIR.defaultBlockState()),
                    "Removal after repair failed or air granted sync");
            System.out.println("PASS runtime sync refuses stale, replaced, cold, air and off-thread states");
            System.out.println("PASS identical external replacement denied across replay, chunk reload and rollback");
        } finally {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
    }

    private static void testImages(GameTestHelper h, BlockPos p, BlockPos q) throws IOException {
        var level = h.getLevel();
        var server = level.getServer();
        var barrel = prepare(level, p, "container", AIR, BARREL, false);
        var gold = prepare(level, q, "marker", AIR, GOLD, false);
        var beside = prepare(level, p.east(), "beside", AIR, GOLD, false);
        var both = List.of(barrel, gold);
        try {
            refused(h, () -> validate(server, ROOM, List.of(barrel, beside)), "Adjacent manifest accepted");
            // Simulate a partial forward write, then resume the complete transaction twice.
            apply(server, ROOM, List.of(barrel), true);
            apply(server, ROOM, both, true);
            apply(server, ROOM, both, true);
            var entity = (BarrelBlockEntity) level.getBlockEntity(p);
            h.assertTrue(entity != null && entity.isEmpty() && level.getBlockState(q).is(Blocks.GOLD_BLOCK),
                    "Initial placement changed");
            h.assertTrue(durable(server, ROOM, both, true), "Forward section or barrel image missing on disk");

            refused(h, () -> prepare(level, p.east(), "beside", AIR, GOLD, false), "Prepared beside container");
            refused(h, () -> apply(server, ROOM, List.of(beside), true), "Unsafe container neighbour accepted");
            h.assertTrue(level.getBlockState(p.east()).is(Blocks.AIR) && entity == level.getBlockEntity(p),
                    "Rejected neighbour placement affected the world");
            refused(h, () -> prepare(level, p, "stranger", AIR, BARREL, true), "Claimed an existing barrel");

            var token = new ItemStack(Items.AMETHYST_SHARD, 3);
            entity.setItem(0, token);
            try {
                refused(h, () -> prepare(level, p, "container", BARREL, AIR, false), "Prepared a modified container");
                refused(h, () -> apply(server, ROOM, both, false), "Rolled back through a foreign inventory");
                refused(h, () -> apply(server, ROOM, both, true), "Replaced a foreign inventory on replay");
                h.assertTrue(level.getBlockState(q).is(Blocks.GOLD_BLOCK) && entity == level.getBlockEntity(p)
                        && entity.getItem(0) == token && token.getCount() == 3, "Failed replay was destructive");
            } finally {
                if (entity == level.getBlockEntity(p) && entity.getItem(0) == token) entity.removeItemNoUpdate(0);
            }

            // Recreate a missing owned container without changing any map fields.
            apply(server, ROOM, List.of(barrel), false);
            var repair = prepare(level, p, "container", BARREL, BARREL, true);
            h.assertTrue(repair.before().equals(AIR) && repair.after().equals(BARREL), "Wrong repair image");
            apply(server, ROOM, List.of(repair), true);
            h.assertTrue(level.getBlockEntity(p) instanceof BarrelBlockEntity restored && restored.isEmpty(),
                    "Repaired barrel was not empty");

            apply(server, ROOM, List.of(gold), false);
            apply(server, ROOM, both, false);
            apply(server, ROOM, both, false);
            h.assertTrue(level.getBlockEntity(p) == null && level.getBlockState(p).is(Blocks.AIR)
                    && level.getBlockState(q).is(Blocks.AIR), "Rollback retained a block or entity");
            h.assertTrue(durable(server, ROOM, both, false), "Rollback did not persist both chunk images");
        } finally {
            // The executor rejects any third image, also during test cleanup.
            apply(server, ROOM, both, false);
        }
    }

    private static void confirmRuntimeCleanup(GameTestHelper h, BlockPos p, BlockPos q) throws IOException {
        var level = h.getLevel();
        var positions = List.of(p, q);
        var left = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
        var right = level.getChunkSource().getChunkNow(q.getX() >> 4, q.getZ() >> 4);
        h.assertTrue(left != null && right != null && left != right, "requires two loaded chunks");
        try {
            var images = List.of(prepare(level, p, "a", AIR, GOLD, false),
                    prepare(level, q, "b", AIR, GOLD, false));
            apply(level.getServer(), ROOM, images, true);
            h.assertTrue(durable(level.getServer(), ROOM, images, true), "runtime setup did not reach disk");
            h.assertTrue(!DeploymentFacilities.confirmRemoval(level, Blocks.GOLD_BLOCK, positions),
                    "cannot confirm a live marker");
            level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(q, Blocks.IRON_BLOCK.defaultBlockState(), 2);
            // Simulate a delayed save in the first chunk. A clean flag alone is not proof.
            left.setUnsaved(false);
            h.assertTrue(!DeploymentFacilities.confirmRemoval(level, Blocks.GOLD_BLOCK, positions)
                    && left.isUnsaved(), "persisted marker lost its retry");
            h.assertTrue(DeploymentFacilities.confirmRemoval(level, Blocks.GOLD_BLOCK, positions)
                    && level.getBlockState(q).is(Blocks.IRON_BLOCK), "do not replace an unrelated block");
            refused(h, () -> DeploymentFacilities.confirmRemoval(level, Blocks.GOLD_BLOCK,
                    java.util.Collections.nCopies(2049, p)), "oversized removal confirmation");
            var remote = p.offset(100000, 0, 0);
            try {
                DeploymentFacilities.confirmRemoval(level, Blocks.GOLD_BLOCK, List.of(remote));
                h.fail("confirmed an unloaded chunk");
            } catch (DeploymentBlocks.Unavailable expected) {
                h.assertTrue(!level.hasChunkAt(remote), "confirmation loaded a chunk");
            }
            System.out.println("PASS runtime cleanup waits for disk, preserves foreign block and never loads chunks");
        } finally {
            for (var pos : positions) {
                if (level.getBlockState(pos).is(Blocks.GOLD_BLOCK) || level.getBlockState(pos).is(Blocks.IRON_BLOCK))
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
            left.setUnsaved(true);
            right.setUnsaved(true);
        }
    }

    private static void measure(GameTestHelper h, BlockPos origin, int count, int round) throws IOException {
        var level = h.getLevel();
        var server = level.getServer();
        h.assertTrue(isClear(level, origin), "Test volume changed");
        long start = System.nanoTime();
        var changes = new ArrayList<Change>(count);
        for (int i = 0; i < count; i++) {
            var p = origin.offset(i & 3, i >> 4, (i >> 2) & 3);
            changes.add(prepare(level, p, "sample-" + i, AIR, GOLD, false));
        }
        long planned = System.nanoTime();
        long applied;
        long flushed;
        try {
            apply(server, ROOM, changes, true);
            applied = System.nanoTime();
            h.assertTrue(durable(server, ROOM, changes, true), "Missing persisted block sample " + count);
            flushed = System.nanoTime();
        } finally {
            apply(server, ROOM, changes, false);
        }
        long reversed = System.nanoTime();
        h.assertTrue(durable(server, ROOM, changes, false), "Missing persisted rollback " + count);
        long end = System.nanoTime();
        // Only the block executor, with no packet handling, definition publication or journal costs.
        System.out.printf(Locale.ROOT, "P05 executor cells=%d round=%d warmup=%s prepareMs=%.3f applyMs=%.3f "
                        + "flushReadMs=%.3f reverseMs=%.3f reverseFlushReadMs=%.3f%n",
                count, round, round == 0, (planned - start) / 1e6, (applied - planned) / 1e6,
                (flushed - applied) / 1e6, (reversed - flushed) / 1e6, (end - reversed) / 1e6);
    }

    /** Find a 4 x 16 x 4 prism with a one-block air border over the empty structure.
     * Only inspect already loaded chunks. Never load a neighbour or clear a pre-existing block. */
    static BlockPos findAirVolume(GameTestHelper h) {
        var center = h.absolutePos(new BlockPos(0, 12, 0));
        int x = center.getX(), z = center.getZ();
        int minX = x & ~15, minZ = z & ~15;
        int insetX = Math.max(minX + 1, Math.min(minX + 11, x - 2));
        int insetZ = Math.max(minZ + 1, Math.min(minZ + 11, z - 2));
        int y = h.getLevel().getMaxBuildHeight()-44;
        for (var origin : List.of(new BlockPos(minX - 2, y, insetZ), new BlockPos(minX + 14, y, insetZ),
                new BlockPos(insetX, y, minZ - 2), new BlockPos(insetX, y, minZ + 14))) {
            if (isClear(h.getLevel(), origin)) return origin;
        }
        throw new IllegalStateException("No loaded empty chunk seam above the test structure");
    }

    private static boolean isClear(ServerLevel level, BlockPos origin) {
        for (var p : BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(4, 16, 4))) {
            var chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
            if (chunk == null || !chunk.getBlockState(p).is(Blocks.AIR)
                    || chunk.getBlockEntity(p, LevelChunk.EntityCreationType.CHECK) != null) return false;
        }
        return true;
    }

    @FunctionalInterface private interface Checked { void run() throws IOException; }

    private static void refused(GameTestHelper h, Checked operation, String message) throws IOException {
        try {
            operation.run();
        } catch (DeploymentBlocks.Unavailable unavailable) {
            throw unavailable;
        } catch (IOException expected) {
            return;
        }
        h.fail(message);
    }
}
