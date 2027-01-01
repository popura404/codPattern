package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.mixin.accessor.ChunkMapAccessor;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import com.cdp.codpattern.app.match.deployment.api.DeploymentResources;
import net.minecraft.world.level.chunk.*;
import net.minecraftforge.registries.ForgeRegistries;
import java.io.IOException;
import java.util.*;

/** No chunk tickets, generic NBT callbacks, loot or arbitrary block types.
 * Every transition must be between two recognized images, even on the reverse path. */
final class DeploymentBlocks {
    static final String AIR = "minecraft:air";
    static final String BARREL = "minecraft:barrel";
    static final Set<String> SUPPORTED = Set.of("minecraft:gold_block","minecraft:iron_block",
            "minecraft:diamond_block","minecraft:emerald_block",BARREL,"minecraft:glass","minecraft:stone",
            "minecraft:quartz_block","minecraft:lapis_block");
    private static final Set<String> DIRECTIONS = Set.of("north", "south", "east", "west");

    static String image(ResourceLocation block, String facing) {
        if (facing == null && SUPPORTED.contains(block.toString())) return block.toString();
        if (facing == null || !DIRECTIONS.contains(facing) || block.getNamespace().equals("minecraft"))
            throw new IllegalArgumentException("Invalid facility " + block);
        return block + "[facing=" + facing + "]";
    }

    // Reading a journal must not resolve a missing provider's block.
    private static boolean format(String image) {
        return AIR.equals(image) || SUPPORTED.contains(image)
                || image.length() <= 256 && image.matches("[a-z0-9_.-]+:[a-z0-9_./-]+\\[facing=(north|south|east|west)\\]");
    }

    static Set<String> registered(DeploymentResources spec) {
        Set<String> images = new HashSet<>();
        spec.blocks().forEach((kind, block) -> images.add(image(block, spec.horizontalFacings().get(kind))));
        images.add(AIR);
        return images;
    }

    static final class Unavailable extends IOException {
        Unavailable(String message) { super(message); }
    }
    record Change(String dimension,int x,int y,int z,String owner,String before,String after,
                  String beforeEntity,String afterEntity) {
        Change {
            if (owner.isBlank() || owner.length()>128 || ResourceLocation.tryParse(dimension)==null
                    || !format(before)
                    || !format(after)
                    || beforeEntity.length()>8192 || afterEntity.length()>8192)
                throw new IllegalArgumentException("Invalid block image");
        }
        BlockPos pos() { return new BlockPos(x,y,z); }
    }
    private static ServerLevel world(MinecraftServer server, String dimension) throws IOException {
        if (!server.isSameThread()) throw new IOException("Off server thread");
        for (var level : server.getAllLevels())
            if (level.dimension().location().toString().equals(dimension)) return level;
        throw new Unavailable("Dimension unavailable " + dimension);
    }
    private static LevelChunk chunk(ServerLevel level, BlockPos pos) throws IOException {
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos))
            throw new IOException("Outside world " + pos);
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4,pos.getZ() >> 4);
        if (chunk==null) throw new Unavailable("Chunk unavailable " + pos);
        return chunk;
    }
    private static BlockState state(String id) {
        int marker = id.indexOf('[');
        var name = ResourceLocation.parse(marker < 0 ? id : id.substring(0,marker));
        var block = Objects.requireNonNull(ForgeRegistries.BLOCKS.getValue(name));
        if (!name.equals(ForgeRegistries.BLOCKS.getKey(block))) throw new IllegalArgumentException("Missing " + name);
        var result = block.defaultBlockState();
        if (marker < 0) return result;
        var facing = BlockStateProperties.HORIZONTAL_FACING;
        var powered = BlockStateProperties.POWERED;
        if (!result.hasProperty(facing) || result.hasBlockEntity() || !result.getFluidState().isEmpty()
                || !Set.of(facing, powered).containsAll(result.getProperties())
                || result.hasProperty(powered) && result.getValue(powered))
            throw new IllegalArgumentException("Unsupported facility state " + id);
        return result.setValue(facing, Objects.requireNonNull(Direction.byName(id.substring(marker+8,id.length()-1))));
    }
    private static String entity(ServerLevel level, BlockPos pos, String id) {
        if (!BARREL.equals(id)) return "";
        var be = new BarrelBlockEntity(pos,state(id));
        be.setLevel(level);
        return be.saveWithFullMetadata().toString();
    }
    private static boolean matches(LevelChunk chunk, BlockPos pos, String id, String entity) {
        if (!chunk.getBlockState(pos).equals(state(id))
                || !AIR.equals(id) && FacilityReplacements.invalidated(chunk, pos)) return false;
        var be = chunk.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK);
        if (be == null) return entity.isEmpty() && !BARREL.equals(id);
        return BARREL.equals(id) && be instanceof BarrelBlockEntity && be.saveWithFullMetadata().toString().equals(entity);
    }
    static Change prepare(ServerLevel level, BlockPos pos, String owner, String before, String after,
                          boolean repair) throws IOException {
        var chunk = chunk(level,pos);
        if (repair && chunk.getBlockState(pos).is(Blocks.AIR)) before = AIR;
        if (!before.equals(after)) neighbours(level,pos);
        String old = entity(level,pos,before);
        if (!matches(chunk,pos,before,old)) throw new IOException("Unowned or modified block " + pos);
        return new Change(level.dimension().location().toString(),pos.getX(),pos.getY(),pos.getZ(),owner,
                before,after,old,entity(level,pos,after));
    }

    private static void neighbours(ServerLevel level, BlockPos pos) throws IOException {
        for (var side : Direction.values()) {
            var p = pos.relative(side);
            var state = chunk(level,p).getBlockState(p);
            // Do not trigger redstone, fluid, gravity or adjoining container behaviour.
            if (!state.isAir() && (state.hasBlockEntity() || !state.getFluidState().isEmpty()
                    || state.isSignalSource() || state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock
                    || !state.isCollisionShapeFullBlock(level,p)))
                throw new IOException("Unsupported neighbouring block " + p);
        }
    }

    static void apply(MinecraftServer server, RoomId room, List<Change> changes, boolean forward) throws IOException {
        if (changes.isEmpty()) return;
        validate(server,room,changes);
        var level = world(server,changes.get(0).dimension);
        for (int i=0;i<changes.size();i++) {
            var change = changes.get(forward ? i : changes.size()-1-i);
            var pos = change.pos();
            var chunk = chunk(level,pos);
            String target = forward ? change.after : change.before;
            String nbt = forward ? change.afterEntity : change.beforeEntity;
            if (matches(chunk,pos,target,nbt)) continue;
            neighbours(level,pos);
            if (!matches(chunk,pos,forward ? change.before : change.after,forward ? change.beforeEntity : change.afterEntity))
                throw new IOException("Third-party block at " + room + " " + pos);
            if (!FacilityReplacements.replace(level, chunk, pos, state(target))
                    || !matches(chunk,pos,target,nbt)) throw new IOException("Block confirmation failed " + pos);
        }
        for (var c : changes)
            if (!matches(chunk(level,c.pos()),c.pos(),forward ? c.after : c.before,forward ? c.afterEntity : c.beforeEntity))
                throw new IOException("Changed during publication " + c.pos());
    }

    static void validate(MinecraftServer server, RoomId room, List<Change> changes) throws IOException {
        if (changes.size()>256) throw new IOException("Block limit");
        Set<BlockPos> seen = new HashSet<>();
        Set<BlockPos> containers = new HashSet<>();
        if (changes.isEmpty()) return;
        var level = world(server,changes.get(0).dimension);
        for (var c : changes) {
            if (!seen.add(c.pos()) || !changes.get(0).dimension.equals(c.dimension)
                    || !entity(level,c.pos(),c.before).equals(c.beforeEntity)
                    || !entity(level,c.pos(),c.after).equals(c.afterEntity))
                throw new IOException("Bad block manifest " + room + " " + c.pos());
            if (BARREL.equals(c.before) || BARREL.equals(c.after)
                    || c.before.indexOf('[') >= 0 || c.after.indexOf('[') >= 0) containers.add(c.pos());
            var chunk = chunk(level,c.pos());
            if (!matches(chunk,c.pos(),c.before,c.beforeEntity) && !matches(chunk,c.pos(),c.after,c.afterEntity))
                throw new IOException("Unrelated world change " + room + " at " + c.pos());
        }
        for (var container : containers) for (var side : Direction.values())
            if (seen.contains(container.relative(side))) throw new IOException("Adjacent container " + container);
    }

    /** Saving a chunk only queues IO. Check the flushed section palette and full block-entity image. */
    static boolean durable(MinecraftServer server, RoomId room, List<Change> changes, boolean forward) throws IOException {
        if (changes.isEmpty()) return true;
        var level = world(server,changes.get(0).dimension);
        var chunks = new LinkedHashMap<ChunkPos,List<Change>>();
        for (var c : changes) {
            var chunk = chunk(level,c.pos());
            if (!matches(chunk,c.pos(),forward ? c.after : c.before,forward ? c.afterEntity : c.beforeEntity))
                throw new IOException("World differs from decision " + room + " " + c.pos());
            chunks.computeIfAbsent(chunk.getPos(),k -> new ArrayList<>()).add(c);
        }
        if (!flush(level, chunks.keySet())) return false;
        for (var entry : chunks.entrySet()) {
            var saved = readChunk(level, entry.getKey());
            if (saved == null) return false;
            var current = chunk(level, entry.getValue().get(0).pos());
            if (!FacilityReplacements.persisted(current, saved)) {
                current.setUnsaved(true);
                return false;
            }
            var sections = new HashMap<Integer,PalettedContainer<BlockState>>();
            for (var c : entry.getValue()) {
                var observed = savedState(saved, sections, c.pos());
                String entity = "";
                for (var tag : saved.getList("block_entities",Tag.TAG_COMPOUND)) {
                    var be = (CompoundTag) tag;
                    if (be.getInt("x") == c.x && be.getInt("y") == c.y && be.getInt("z") == c.z) {
                        var copy = be.copy();
                        copy.remove("keepPacked");
                        entity = copy.toString();
                    }
                }
                if (!observed.equals(state(forward ? c.after : c.before))
                        || !entity.equals(forward ? c.afterEntity : c.beforeEntity)) {
                    chunk(level,c.pos()).setUnsaved(true);
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Temporary runtime blocks have their own owner ledger. Check its coordinates without
     * creating a deployment transaction, claiming a block or replacing a foreign state.
     */
    static boolean confirmRemoval(ServerLevel level, Block removed, Collection<BlockPos> positions) throws IOException {
        if (level == null || removed == null || removed == Blocks.AIR || positions == null
                || world(level.getServer(), level.dimension().location().toString()) != level)
            throw new IOException("Invalid removal confirmation");
        var chunks = new LinkedHashMap<ChunkPos, Set<BlockPos>>();
        int count = 0;
        for (var input : positions) {
            if (input == null || ++count > 2048) throw new IOException("Invalid removal coordinates");
            var pos = input.immutable();
            var current = chunk(level, pos);
            if (current.getBlockState(pos).is(removed)) return false;
            chunks.computeIfAbsent(current.getPos(), key -> new LinkedHashSet<>()).add(pos);
        }
        if (chunks.isEmpty()) return true;
        if (!flush(level, chunks.keySet())) return false;
        for (var entry : chunks.entrySet()) {
            var saved = readChunk(level, entry.getKey());
            if (saved == null) return false;
            var sections = new HashMap<Integer,PalettedContainer<BlockState>>();
            for (var pos : entry.getValue()) {
                if (savedState(saved, sections, pos).is(removed)) {
                    chunk(level, pos).setUnsaved(true);
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean flush(ServerLevel level, Set<ChunkPos> chunks) throws IOException {
        var storage = level.getChunkSource().chunkMap;
        for (var key : chunks) {
            var current = level.getChunkSource().getChunkNow(key.x, key.z);
            if (current == null) throw new Unavailable("Chunk unavailable " + key);
            if (current.isUnsaved() && !((ChunkMapAccessor) storage).codpattern$save(current)) {
                current.setUnsaved(true);
                return false;
            }
        }
        storage.flushWorker();
        return true;
    }

    private static CompoundTag readChunk(ServerLevel level, ChunkPos key) throws IOException {
        final CompoundTag saved;
        try {
            saved = level.getChunkSource().chunkMap.read(key).join().orElse(null);
        } catch (java.util.concurrent.CompletionException failure) {
            throw new IOException("Cannot read flushed chunk " + key, failure);
        }
        if (saved == null) return null;
        if (!saved.contains("xPos", Tag.TAG_INT) || saved.getInt("xPos") != key.x
                || !saved.contains("zPos", Tag.TAG_INT) || saved.getInt("zPos") != key.z
                || !saved.contains("sections", Tag.TAG_LIST))
            throw new IOException("Invalid flushed chunk " + key);
        return saved;
    }

    private static BlockState savedState(CompoundTag saved, Map<Integer,PalettedContainer<BlockState>> sections,
                                         BlockPos pos) throws IOException {
        int y = pos.getY() >> 4;
        if (!sections.containsKey(y)) {
            for (var tag : saved.getList("sections", Tag.TAG_COMPOUND)) {
                var section = (CompoundTag) tag;
                if (!section.contains("Y", Tag.TAG_BYTE) || section.getByte("Y") != y) continue;
                if (sections.containsKey(y) || !section.contains("block_states", Tag.TAG_COMPOUND))
                    throw new IOException("Invalid saved section " + pos);
                var palette = PalettedContainer.codecRW(Block.BLOCK_STATE_REGISTRY, BlockState.CODEC,
                        PalettedContainer.Strategy.SECTION_STATES, Blocks.AIR.defaultBlockState())
                        .parse(NbtOps.INSTANCE, section.getCompound("block_states")).result();
                if (palette.isEmpty()) throw new IOException("Unreadable saved palette " + pos);
                sections.put(y, palette.get());
            }
        }
        var cells = sections.get(y);
        if (cells == null) throw new IOException("Missing saved section " + pos);
        return cells.get(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
    }
}
