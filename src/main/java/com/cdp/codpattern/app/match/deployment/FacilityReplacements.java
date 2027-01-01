package com.cdp.codpattern.app.match.deployment;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Removal invalidates the old manifest even if an identical block is put back. Store this
 * negative evidence in the same chunk image as the block. An absent tag is a legacy chunk.
 * Chunk decoding runs on workers, so use the actual chunk as key and guard the weak index.
 */
@Mod.EventBusSubscriber(modid = "codpattern")
public final class FacilityReplacements {
    private static final String KEY = "codpattern:removed_facilities_v1";
    private static final Map<LevelChunk, Evidence> CHUNKS = new WeakHashMap<>();
    private static final ThreadLocal<Write> ACTIVE = new ThreadLocal<>();

    private FacilityReplacements() {}

    private static final class Evidence {
        private final Set<Integer> positions = new HashSet<>();
        private Tag unreadable;

        private Tag tag() {
            if (unreadable != null) return unreadable.copy();
            return positions.isEmpty() ? null : new IntArrayTag(positions.stream().mapToInt(i -> i).sorted().toArray());
        }
    }

    private static int key(BlockPos pos) {
        return (pos.getY() << 8) | ((pos.getZ() & 15) << 4) | (pos.getX() & 15);
    }

    @SubscribeEvent
    public static void load(ChunkDataEvent.Load event) {
        if (event.getChunk() instanceof LevelChunk chunk && event.getData().contains(KEY))
            load(chunk, event.getData().get(KEY));
    }

    private static synchronized void load(LevelChunk chunk, Tag raw) {
        var evidence = new Evidence();
        if (raw instanceof IntArrayTag ints && ints.size() <= chunk.getHeight() * 256) {
            for (int value : ints.getAsIntArray()) {
                if (chunk.isOutsideBuildHeight(value >> 8) || !evidence.positions.add(value)) {
                    evidence.unreadable = raw.copy();
                    break;
                }
            }
        } else {
            // Keep unknown or damaged data verbatim and deny claims in this chunk.
            evidence.unreadable = raw.copy();
        }
        CHUNKS.put(chunk, evidence);
    }

    @SubscribeEvent
    public static void save(ChunkDataEvent.Save event) {
        if (event.getChunk() instanceof LevelChunk chunk) {
            Tag tag = tag(chunk);
            if (tag != null) event.getData().put(KEY, tag);
        }
    }

    private static synchronized Tag tag(LevelChunk chunk) {
        var evidence = CHUNKS.get(chunk);
        return evidence == null ? null : evidence.tag();
    }

    static boolean persisted(LevelChunk chunk, CompoundTag saved) {
        return Objects.equals(tag(chunk), saved.get(KEY));
    }

    static synchronized boolean invalidated(LevelChunk chunk, BlockPos pos) {
        var evidence = CHUNKS.get(chunk);
        return evidence != null && (evidence.unreadable != null || evidence.positions.contains(key(pos)));
    }

    private static synchronized void invalidate(LevelChunk chunk, BlockPos pos) {
        if (CHUNKS.computeIfAbsent(chunk, ignored -> new Evidence()).positions.add(key(pos)))
            chunk.setUnsaved(true);
    }

    private record Write(ServerLevel level, BlockPos pos, BlockState before, BlockState after) {}

    static void removed(ServerLevel level, BlockPos pos, BlockState before, BlockState after) {
        if (before.isAir() || before.is(after.getBlock())
                && before.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING)
                        .equals(after.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING))) return;
        var expected = ACTIVE.get();
        if (expected != null && expected.level == level && expected.pos.equals(pos)
                && expected.before.equals(before) && expected.after.equals(after)) {
            ACTIVE.remove(); // A nested change, even to this cell, is a separate write.
            return;
        }
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Off-thread facility change");
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) throw new IllegalStateException("Missing facility chunk at " + pos);
        invalidate(chunk, pos);
    }

    static boolean replace(ServerLevel level, LevelChunk chunk, BlockPos pos, BlockState target) throws IOException {
        var before = chunk.getBlockState(pos);
        boolean revoked = invalidated(chunk, pos);
        if (revoked) {
            // Only a verified transition from air may establish a new physical claim. Remove
            // the old mark before callbacks so any intervening third-party write revokes again.
            synchronized (FacilityReplacements.class) {
                var evidence = CHUNKS.get(chunk);
                if (!before.isAir() || evidence.unreadable != null)
                    throw new IOException("Invalidated facility at " + pos);
                evidence.positions.remove(key(pos));
            }
        }
        var outer = ACTIVE.get();
        ACTIVE.set(new Write(level, pos, before, target));
        boolean replaced = false;
        try {
            replaced = level.setBlock(pos, target,
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS)
                    && chunk.getBlockState(pos).equals(target);
            return replaced;
        } finally {
            if (outer == null) ACTIVE.remove();
            else ACTIVE.set(outer);
            if (revoked && !replaced) invalidate(chunk, pos);
        }
    }
}
