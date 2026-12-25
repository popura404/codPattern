package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentPickingGameTests {
    private static final Vec3 DOWN = new Vec3(0, -1, 0);

    private DeploymentPickingGameTests() { }

    @GameTest(template = "empty", batch = "deployment_picking")
    public static void sidesFluidsClearanceAndRuntimeEdges(GameTestHelper helper) {
        var level = helper.getLevel();
        var block = helper.absolutePos(new BlockPos(0, 5, 0));
        var feet = block.above();
        var above = block.getCenter().add(0, 2, 0);
        var left = block.getCenter().add(-1.5, 0, 0);
        var area = new AreaData(block.offset(2, 4, 2), block.offset(-2, 0, -2));
        var cells = List.of(block, feet, feet.above(), block.west(), block.west(2));
        var previous = cells.stream().map(level::getBlockState).toList();
        try {
            cells.forEach(pos -> level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2));
            for (var target : List.of(Blocks.STONE, Blocks.CHEST)) {
                level.setBlock(block, target.defaultBlockState(), 2);
                var top = DeploymentPicking.trace(level, above, DOWN);
                var side = DeploymentPicking.trace(level, left, new Vec3(1, 0, 0));
                helper.assertTrue(top.valid() && top.face() == Direction.UP && top.block().equals(block)
                                && side.valid() && side.face() == Direction.WEST && side.block().equals(block),
                        "two faces must select the same block: " + top + " / " + side);
                helper.assertTrue(DeploymentPicking.spawnError(level, top, area).isEmpty()
                                && DeploymentPicking.spawnError(level, side, area).equals("top_face"),
                        "only the top can support a spawn: " + target);
            }
            level.setBlock(block, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(feet, Blocks.WATER.defaultBlockState(), 2);
            var water = DeploymentPicking.trace(level, above, DOWN);
            helper.assertTrue(water.error().equals("fluid") && water.block().equals(feet)
                            && DeploymentPicking.standing(level, feet, area).equals("fluid"),
                    "a water surface cannot be clicked through to reach the floor");
            level.setBlock(feet, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(feet.above(), Blocks.STONE.defaultBlockState(), 2);
            helper.assertTrue(DeploymentPicking.standing(level, feet, area).equals("clearance"), "blocked head");
            level.setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 2);
            var min = block.offset(-2, 0, -2);
            helper.assertTrue(DeploymentPicking.standing(level, feet, new AreaData(min, block.offset(0, 3, 1))).equals("outside_x")
                            && DeploymentPicking.standing(level, feet, new AreaData(min, block.offset(1, 1, 1))).equals("outside_y")
                            && DeploymentPicking.standing(level, feet, new AreaData(min, block.offset(1, 3, 0))).equals("outside_z"),
                    "runtime membership excludes each high boundary");
            for (var partial : List.of(Blocks.OAK_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE)) {
                level.setBlock(block, partial.defaultBlockState(), 2);
                helper.assertTrue(DeploymentPicking.standing(level, feet, area).equals("partial_height"),
                        "invalid integral spawn support: " + partial);
            }
            level.setBlock(block, Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true), 2);
            helper.assertTrue(DeploymentPicking.trace(level, above, DOWN).error().equals("fluid"), "waterlogged support");
            level.setBlock(block, Blocks.MAGMA_BLOCK.defaultBlockState(), 2);
            helper.assertTrue(DeploymentPicking.standing(level, feet, area).equals("unsafe"), "hazardous support");
            level.setBlock(block, Blocks.AIR.defaultBlockState(), 2);
            helper.assertTrue(DeploymentPicking.standing(level, feet, area).equals("support"), "missing support");
        } finally {
            for (int i = 0; i < cells.size(); i++) level.setBlock(cells.get(i), previous.get(i), 2);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "deployment_picking")
    public static void unloadedAndUntrackedRaysAreRejected(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = MapToolGameTests.player(helper, true, new ArrayList<>());
        var near = helper.absolutePos(new BlockPos(0, 5, 0));
        player.setPos(near.getX() + 0.5, near.getY(), near.getZ() + 0.5);
        var origin = player.getEyePosition();
        var fake = new DeploymentPicking.Hit(origin, DOWN, near, Direction.UP, "");
        helper.assertTrue(DeploymentPicking.verify(player, fake, false).equals("unloaded"),
                "a synthetic player has not been sent chunks even inside the test region");
        var remote = new Vec3(-29_000_000.5, 100, -29_000_000.5);
        int loaded = level.getChunkSource().getLoadedChunksCount();
        var forged = new DeploymentPicking.Hit(remote, DOWN, near, Direction.UP, "");
        helper.assertTrue(DeploymentPicking.verify(player, forged, false).equals("too_far")
                        && DeploymentPicking.trace(level, remote, DOWN).error().equals("unloaded")
                        && DeploymentPicking.standing(level, BlockPos.containing(remote), null).equals("unloaded")
                        && level.getChunkSource().getLoadedChunksCount() == loaded,
                "picking must not load unknown chunks");
        helper.assertTrue(!DeploymentPicking.trace(level, origin, Vec3.ZERO).valid()
                        && !DeploymentPicking.trace(level, origin, new Vec3(0, Double.NaN, 0)).valid(),
                "invalid direction");
        helper.succeed();
    }
}
