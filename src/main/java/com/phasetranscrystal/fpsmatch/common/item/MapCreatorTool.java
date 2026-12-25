package com.phasetranscrystal.fpsmatch.common.item;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.phasetranscrystal.fpsmatch.common.item.tool.CreatorToolItem;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionAction;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionHit;
import com.phasetranscrystal.fpsmatch.common.item.tool.WorldToolItem;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

public class MapCreatorTool extends CreatorToolItem implements WorldToolItem {
    public static final String BLOCK_POS_TAG_1 = "BlockPos1";
    public static final String BLOCK_POS_TAG_2 = "BlockPos2";
    public static final String DRAFT_MAP_NAME_TAG = "DraftMapName";

    public MapCreatorTool(Properties properties) {
        super(properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        return Component.translatable("item.codpattern.map_creator_tool");
    }

    @Override
    public void handleWorldInteraction(ServerPlayer player, ItemStack stack, ToolInteractionAction action, ToolInteractionHit hit) {
        if (!ToolAccessHelper.ensureAdminAccess(player)) {
            return;
        }
        switch (action) {
            case LEFT_CLICK_BLOCK -> {
                if (hit == null) {
                    return;
                }
                BlockPos clickedPos = hit.clickedBlockPos();
                setBlockPos(stack, BLOCK_POS_TAG_1, clickedPos);
                player.displayClientMessage(Component.translatable("message.fpsm.map_creator_tool.set_pos1", formatPos(clickedPos))
                        .withStyle(ChatFormatting.AQUA), true);
            }
            case RIGHT_CLICK_BLOCK -> {
                if (hit == null) {
                    return;
                }
                BlockPos clickedPos = hit.clickedBlockPos();
                setBlockPos(stack, BLOCK_POS_TAG_2, clickedPos);
                player.displayClientMessage(Component.translatable("message.fpsm.map_creator_tool.set_pos2", formatPos(clickedPos))
                        .withStyle(ChatFormatting.AQUA), true);
            }
            case CTRL_RIGHT_CLICK -> player.displayClientMessage(
                    Component.translatable("tooltip.fpsm.map_creator.ctrl_right_click"), true);
        }
    }

    public void syncHeldPreview(ServerPlayer player, ItemStack stack) {
        LegacyHeldPreviews.CREATOR.sync(player, stack);
    }

    public static void clearHeldPreview(ServerPlayer player) {
        LegacyHeldPreviews.CREATOR.clear(player);
    }

    public static void setSelectedType(ItemStack stack, String selectedType) {
        setStringTag(stack, TYPE_TAG, GameModeRegistry.canonicalize(selectedType));
    }

    public static String getSelectedType(ItemStack stack) {
        return GameModeRegistry.canonicalize(getStringTag(stack, TYPE_TAG));
    }

    public static void setDraftMapName(ItemStack stack, String draftMapName) {
        setStringTag(stack, DRAFT_MAP_NAME_TAG, draftMapName);
    }

    public static String getDraftMapName(ItemStack stack) {
        return getStringTag(stack, DRAFT_MAP_NAME_TAG);
    }

    public static void setBlockPos(ItemStack stack, String tag, BlockPos pos) {
        CompoundTag compoundTag = stack.getOrCreateTag();
        if (pos == null) {
            compoundTag.remove(tag);
            return;
        }
        compoundTag.putLong(tag, pos.asLong());
    }

    public static BlockPos getBlockPos(ItemStack stack, String tag) {
        CompoundTag compoundTag = stack.getTag();
        if (compoundTag == null || !compoundTag.contains(tag, Tag.TAG_LONG)) {
            return null;
        }
        return BlockPos.of(compoundTag.getLong(tag));
    }

    public static String formatPos(BlockPos pos) {
        return pos == null ? "-" : pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag isAdvanced) {
        super.appendHoverText(stack, level, tooltip, isAdvanced);
        tooltip.add(TdmToolText.applicableModesTooltip());
        tooltip.add(Component.translatable("tooltip.fpsm.separator").withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.translatable("tooltip.fpsm.map_creator.selected.type")
                .append(": ")
                .append((getSelectedType(stack).isBlank()
                        ? Component.translatable("tooltip.fpsm.none")
                        : TdmToolText.modeName(getSelectedType(stack))).withStyle(ChatFormatting.AQUA)));
        tooltip.add(Component.translatable("tooltip.fpsm.map_creator.selected.name")
                .append(": ")
                .append(Component.literal(getDraftMapName(stack).isBlank()
                        ? Component.translatable("tooltip.fpsm.none").getString()
                        : getDraftMapName(stack)).withStyle(ChatFormatting.GREEN)));
        tooltip.add(Component.translatable("tooltip.fpsm.map_creator.selected.pos1")
                .append(": ")
                .append(Component.literal(formatPos(getBlockPos(stack, BLOCK_POS_TAG_1))).withStyle(ChatFormatting.YELLOW)));
        tooltip.add(Component.translatable("tooltip.fpsm.map_creator.selected.pos2")
                .append(": ")
                .append(Component.literal(formatPos(getBlockPos(stack, BLOCK_POS_TAG_2))).withStyle(ChatFormatting.YELLOW)));
        tooltip.add(Component.translatable("tooltip.fpsm.separator").withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.translatable("tooltip.fpsm.map_creator.left_click"));
        tooltip.add(Component.translatable("tooltip.fpsm.map_creator.right_click"));
        tooltip.add(Component.translatable("tooltip.fpsm.map_creator.ctrl_right_click"));
    }
}
