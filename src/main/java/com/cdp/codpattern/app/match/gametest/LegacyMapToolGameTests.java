package com.cdp.codpattern.app.match.gametest;

import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import com.phasetranscrystal.fpsmatch.common.item.MapCreatorTool;
import com.phasetranscrystal.fpsmatch.common.item.SpawnPointTool;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionAction;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionHit;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.SpawnSafetyValidator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class LegacyMapToolGameTests {
    private LegacyMapToolGameTests() { }

    // Use literal, historical keys and IDs so changing a constant cannot also change the fixture.
    private static ItemStack load(String item, CompoundTag data) {
        CompoundTag saved = new CompoundTag();
        saved.putString("id", "codpattern:" + item);
        saved.putByte("Count", (byte) 1);
        saved.put("tag", data.copy());
        return ItemStack.of(saved);
    }

    @GameTest(template = "empty", batch = "map_tools")
    public static void oldCreatorAndPointTagsSurviveInventoryRoundTrip(GameTestHelper helper) {
        var a = new BlockPos(12, 70, -3);
        var b = new BlockPos(-10, -32, -50);
        var data = new CompoundTag();
        data.putString("SelectedType", "cdptdm");
        data.putString("DraftMapName", "北港");
        data.putLong("BlockPos1", a.asLong());
        data.putLong("BlockPos2", b.asLong());
        data.putString("UnknownToolField", "keep");
        var creator = load("map_creator_tool", data);
        helper.assertTrue(creator.is(FPSMItemRegister.MAP_CREATOR_TOOL.get())
                        && MapCreatorTool.getSelectedType(creator).equals("frontline")
                        && MapCreatorTool.getDraftMapName(creator).equals("北港")
                        && a.equals(MapCreatorTool.getBlockPos(creator, "BlockPos1"))
                        && b.equals(MapCreatorTool.getBlockPos(creator, "BlockPos2")),
                "creator item ID, alias, draft and packed positions");
        helper.assertTrue(creator.save(new CompoundTag()).getCompound("tag").equals(data),
                "reading creator tags must not migrate the alias or discard unknown keys");

        data.putString("SelectedType", "cdptacticaltdm");
        data.putString("SelectedMap", "北港");
        data.putString("SelectedTeam", "nondefault-team");
        data.putString("SelectedSpawnPointKind", "DYNAMIC_CANDIDATE");
        data.putString("SelectedEditMode", "POINT");
        data.putLong("SelectedAreaPos1", a.asLong());
        data.putLong("SelectedAreaPos2", b.asLong());
        var tool = load("spawn_point_tool", data);
        helper.assertTrue(tool.is(FPSMItemRegister.SPAWN_POINT_TOOL.get())
                        && SpawnPointTool.getSelectedType(tool).equals("teamdeathmatch")
                        && SpawnPointTool.getSelectedMap(tool).equals("北港")
                        && SpawnPointTool.getSelectedTeam(tool).equals("nondefault-team")
                        && SpawnPointTool.getSelectedKind(tool).equals("DYNAMIC_CANDIDATE")
                        && !SpawnPointTool.isAreaMode(tool)
                        && a.equals(SpawnPointTool.getAreaPos1(tool))
                        && b.equals(SpawnPointTool.getAreaPos2(tool)),
                "point tool must retain team identity, mode alias, layer and hidden area tags");
        helper.assertTrue(tool.save(new CompoundTag()).getCompound("tag").equals(data),
                "reading point context must not rewrite inventory data");
        data.putString("BlockPos2", "invalid");
        var partial = load("map_creator_tool", data);
        helper.assertTrue(MapCreatorTool.getBlockPos(partial, "BlockPos2") == null
                        && a.equals(MapCreatorTool.getBlockPos(partial, "BlockPos1")),
                "a malformed second corner cannot silently become the origin");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "map_tools")
    public static void creatorUsesClickedBlockAndRuntimeKeepsHalfOpenBounds(GameTestHelper helper) {
        var player = MapToolGameTests.player(helper, true, new ArrayList<>());
        var item = FPSMItemRegister.MAP_CREATOR_TOOL.get();
        var stack = new ItemStack(item);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var clicked = helper.absolutePos(new BlockPos(1, 1, 1));
        helper.getLevel().setBlockAndUpdate(clicked, Blocks.CHEST.defaultBlockState());
        item.handleWorldInteraction(player, stack, ToolInteractionAction.LEFT_CLICK_BLOCK,
                ToolInteractionHit.fromClicked(clicked, Direction.WEST));
        item.handleWorldInteraction(player, stack, ToolInteractionAction.RIGHT_CLICK_BLOCK,
                ToolInteractionHit.fromClicked(clicked, Direction.UP));
        helper.assertTrue(clicked.equals(MapCreatorTool.getBlockPos(stack, "BlockPos1"))
                        && clicked.equals(MapCreatorTool.getBlockPos(stack, "BlockPos2")),
                "side and top of the same chest select one block");
        var low = new BlockPos(10, 64, -3);
        var high = new BlockPos(12, 66, -1);
        var area = new AreaData(high, low);
        helper.assertTrue(area.getBlockInclusiveAABB().getXsize() == 3
                        && area.getBlockInclusiveAABB().contains(high.getCenter())
                        && area.isBlockPosInArea(low) && !area.isBlockPosInArea(low.east(2))
                        && !area.isBlockPosInArea(low.above(2)) && !area.isBlockPosInArea(low.south(2)),
                "inclusive block preview must not expand legacy runtime bounds");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "map_tools")
    public static void runtimeSpawnChecksFeetAndHeadAboveSupport(GameTestHelper helper) {
        var player = MapToolGameTests.player(helper, true, new ArrayList<>());
        var level = helper.getLevel();
        var support = helper.absolutePos(new BlockPos(1, 1, 1));
        var feet = support.above();
        level.setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(feet, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(feet.above(), Blocks.AIR.defaultBlockState());
        var spawn = new SpawnPointData(level.dimension(), feet, -80, 35);
        helper.assertTrue(SpawnSafetyValidator.isSafe(level, player, spawn),
                "a spawn stores the foot block above its support");
        level.setBlockAndUpdate(feet.above(), Blocks.STONE.defaultBlockState());
        helper.assertTrue(!SpawnSafetyValidator.isSafe(level, player, spawn), "blocked head");
        level.setBlockAndUpdate(feet.above(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(feet, Blocks.STONE.defaultBlockState());
        helper.assertTrue(!SpawnSafetyValidator.isSafe(level, player, spawn), "blocked feet");
        helper.assertTrue(spawn.equals(new SpawnPointData(level.dimension(), feet, -80, 0))
                && spawn.getPitch() == 35, "runtime equality ignores legacy pitch, storage must retain it");
        helper.succeed();
    }
}
