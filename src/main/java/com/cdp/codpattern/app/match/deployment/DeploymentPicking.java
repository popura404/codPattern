package com.cdp.codpattern.app.match.deployment;

import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Same world-space ray on both sides. The editor never asks the server for a chunk ticket. */
public final class DeploymentPicking {
    public static final int MAX_CAMERA_XZ = 112;
    public static final int MAX_CAMERA_Y = 96;
    public static final int RANGE = 512;
    // Top view spans at most 192 blocks on either axis. Its pixel origins can reach the viewport corners.
    private static final double TOP_OFFSET = Math.hypot(96, 96);
    private static final VoxelShape FOOTPRINT = Shapes.box(0.2, 0.999, 0.2, 0.8, 1, 0.8);
    private static final VoxelShape CHEST_FOOTPRINT = FOOTPRINT.move(0, -0.125, 0);
    private static final AABB BODY = new AABB(0.2, 0, 0.2, 0.8, 1.8, 0.8);

    private DeploymentPicking() { }

    public record Hit(Vec3 origin, Vec3 direction, BlockPos block, Direction face, String error) {
        public Hit { block = block.immutable(); }
        public boolean valid() { return "".equals(error); }
    }

    public static Hit trace(Level level, Vec3 origin, Vec3 direction) {
        return trace(level, origin, direction, null);
    }

    private static Hit trace(Level level, Vec3 origin, Vec3 direction, ServerPlayer viewer) {
        if (level == null || !finite(origin) || !finite(direction) || direction.lengthSqr() < 1.0e-10
                || !Double.isFinite(direction.lengthSqr()) || !Level.isInSpawnableBounds(BlockPos.containing(origin)))
            return new Hit(Vec3.ZERO, Vec3.ZERO, BlockPos.ZERO, Direction.UP, "miss");
        var view = new LoadedView(level, viewer);
        var ray = direction.normalize();
        var end = origin.add(ray.scale(RANGE));
        return BlockGetter.traverseBlocks(origin, end, view, (world, pos) -> {
            var state = world.getBlockState(pos);
            if (world.unknown) return new Hit(origin, ray, pos, Direction.UP, "unloaded");
            if (state.isAir()) return null;
            var fluid = state.getFluidState();
            var hit = world.clipWithInteractionOverride(origin, end, pos, state.getShape(world, pos), state);
            if (!fluid.isEmpty() && hit == null) hit = fluid.getShape(world, pos).clip(origin, end, pos);
            if (world.unknown) return new Hit(origin, ray, pos, Direction.UP, "unloaded");
            if (hit == null) return null;
            String error = !fluid.isEmpty() ? "fluid"
                    : !level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos) ? "border" : "";
            return new Hit(origin, ray, pos, hit.getDirection(), error);
        }, world -> new Hit(origin, ray, BlockPos.ZERO, Direction.UP, "miss"));
    }

    private static boolean finite(Vec3 v) {
        return v != null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    public static BlockPos target(com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Pick pick,
                                  Hit hit, BlockPos feet) {
        return switch (pick) {
            case FEET -> feet;
            case STANDING, ABOVE -> hit.block().above();
            case BLOCK -> hit.block();
            case ADJACENT -> hit.block().relative(hit.face());
        };
    }

    static String destination(ServerPlayer player, BlockPos pos, boolean mustReplace) {
        return destination(player.serverLevel(), player, pos, mustReplace);
    }

    static String retained(Level level, BlockPos pos, boolean mustReplace) {
        return destination(level, null, pos, mustReplace);
    }

    private static String destination(Level level, ServerPlayer player, BlockPos pos, boolean mustReplace) {
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) return "border";
        var view = new LoadedView(level, player);
        var state = view.getBlockState(pos);
        if (view.unknown) return "unloaded";
        if (!state.getFluidState().isEmpty()) return "fluid";
        return mustReplace && (!state.canBeReplaced() || state.hasBlockEntity()) ? "changed" : "";
    }

    /** Called after grant and dimension checks. Never use a client-supplied face or location alone. */
    public static String verify(ServerPlayer player, Hit hit, boolean spawn) {
        if (player == null || !player.isAlive() || hit == null || !hit.valid()
                || !finite(hit.origin()) || !finite(hit.direction())) return "miss";
        var delta = hit.origin().subtract(player.getEyePosition());
        boolean top = hit.direction().x == 0 && hit.direction().z == 0 && hit.direction().y < 0;
        if (Math.abs(delta.y) > MAX_CAMERA_Y + 0.01
                || delta.horizontalDistance() > MAX_CAMERA_XZ + (top ? TOP_OFFSET : 0) + 0.01) return "too_far";
        var level = player.serverLevel();
        var current = trace(level, hit.origin(), hit.direction(), player);
        if (!current.valid()) return current.error();
        if (!current.block().equals(hit.block()) || current.face() != hit.face()) return "changed";
        return spawn ? spawnError(level, current, null) : "";
    }

    public static String spawnError(Level level, Hit hit, AreaData area) {
        if (hit == null) return "miss";
        if (!hit.valid()) return hit.error();
        if (hit.face() != Direction.UP) return "top_face";
        return standing(level, hit.block().above(), area);
    }

    /** Check the normal standing player, independent of the administrator's pose or camera. */
    public static String standing(Level level, BlockPos feet, AreaData area) {
        if (level == null || feet == null) return "unloaded";
        var ground = feet.below();
        var head = feet.above();
        if (!level.isInWorldBounds(ground) || !level.isInWorldBounds(head)
                || !level.getWorldBorder().isWithinBounds(feet)) return "border";
        if (area != null) {
            var box = area.getAABB();
            var center = feet.getCenter();
            if (center.x < box.minX || center.x >= box.maxX) return "outside_x";
            if (center.y < box.minY || center.y >= box.maxY) return "outside_y";
            if (center.z < box.minZ || center.z >= box.maxZ) return "outside_z";
        }
        var world = new LoadedView(level, null);
        var support = world.getBlockState(ground);
        var lower = world.getBlockState(feet);
        var upper = world.getBlockState(head);
        if (world.unknown) return "unloaded";
        if (!support.getFluidState().isEmpty() || !lower.getFluidState().isEmpty() || !upper.getFluidState().isEmpty())
            return "fluid";
        if (unsafe(support) || unsafe(lower) || unsafe(upper)) return "unsafe";
        var shape = support.getCollisionShape(world, ground);
        if (world.unknown) return "unloaded";
        if (shape.isEmpty()) return "support";
        // Chests have a flat lid 1/8 below the spawn anchor. The player settles on the lid after teleporting.
        boolean chest = support.getBlock() instanceof AbstractChestBlock<?>;
        if (shape.max(Direction.Axis.Y) != (chest ? 0.875 : 1.0)
                || Shapes.joinIsNotEmpty(chest ? CHEST_FOOTPRINT : FOOTPRINT, shape, BooleanOp.ONLY_FIRST))
            return "partial_height";
        if (!lower.getCollisionShape(world, feet).isEmpty() || !upper.getCollisionShape(world, head).isEmpty())
            return "clearance";
        if (world.unknown) return "unloaded";
        return level.noCollision(BODY.move(feet)) ? "" : "clearance";
    }

    private static boolean unsafe(BlockState state) {
        return state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CACTUS) || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.WITHER_ROSE) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.POWDER_SNOW) || CampfireBlock.isLitCampfire(state);
    }

    /** Block shapes may query neighbours. Restrict those lookups too, including block entities. */
    private static final class LoadedView implements BlockGetter {
        private final Level level;
        private final ServerPlayer viewer;
        private LevelChunk current;
        private boolean unknown;

        private LoadedView(Level level, ServerPlayer viewer) {
            this.level = level;
            this.viewer = viewer;
        }

        private LevelChunk find(BlockPos pos) {
            int x = pos.getX() >> 4;
            int z = pos.getZ() >> 4;
            if (current != null && current.getPos().x == x && current.getPos().z == z) return current;
            current = level.getChunkSource().getChunkNow(x, z);
            // ChunkMap sends ticking chunks to players in the tracking set. Spawn chunks alone do not qualify.
            if (current == null || viewer != null && (!current.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)
                    || !viewer.serverLevel().getChunkSource().chunkMap.getPlayers(current.getPos(), false).contains(viewer))) {
                unknown = true;
                current = null;
            }
            return current;
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            var chunk = find(pos);
            return chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(pos);
        }

        @Override public BlockEntity getBlockEntity(BlockPos pos) {
            var chunk = find(pos);
            return chunk == null ? null : chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        }

        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public int getHeight() { return level.getHeight(); }
        @Override public int getMinBuildHeight() { return level.getMinBuildHeight(); }
    }
}
