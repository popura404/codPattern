package com.phasetranscrystal.fpsmatch.common.item;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.editor.ModeMapEditorSchemas;
import com.phasetranscrystal.fpsmatch.common.item.tool.CreatorToolItem;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionAction;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionHit;
import com.phasetranscrystal.fpsmatch.common.item.tool.WorldToolItem;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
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

public class SpawnPointTool extends CreatorToolItem implements WorldToolItem {
    public static final String EDIT_MODE_POINT = "POINT";
    public static final String EDIT_MODE_AREA = "AREA";

    private static final String EDIT_MODE_TAG = "SelectedEditMode";
    private static final String KIND_TAG = "SelectedSpawnPointKind";
    private static final String AREA_LAYER_TAG = "SelectedAreaLayer";
    private static final String AREA_POS_1_TAG = "SelectedAreaPos1";
    private static final String AREA_POS_2_TAG = "SelectedAreaPos2";

    public SpawnPointTool(Properties properties) {
        super(properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        return TdmToolText.itemName("item.codpattern.spawn_point_tool");
    }

    @Override
    public void handleWorldInteraction(ServerPlayer player, ItemStack stack, ToolInteractionAction action, ToolInteractionHit hit) {
        if (!ToolAccessHelper.ensureAdminAccess(player)) {
            return;
        }
        // The legacy packet cannot establish a draft or write a map. Use the granted deployment screen.
        player.displayClientMessage(Component.translatable("tooltip.fpsm.spawn_point_tool.ctrl_right_click"), true);
    }

    public void syncHeldPreview(ServerPlayer player, ItemStack stack) {
        LegacyHeldPreviews.SPAWN.sync(player, stack);
    }

    public static void clearHeldPreview(ServerPlayer player) {
        LegacyHeldPreviews.SPAWN.clear(player);
    }

    public static void setSelectedType(ItemStack stack, String selectedType) {
        setStringTag(stack, TYPE_TAG, GameModeRegistry.canonicalize(selectedType));
    }

    public static String getSelectedType(ItemStack stack) {
        return GameModeRegistry.canonicalize(getStringTag(stack, TYPE_TAG));
    }

    public static void setSelectedMap(ItemStack stack, String selectedMap) {
        setStringTag(stack, MAP_TAG, selectedMap);
    }

    public static String getSelectedMap(ItemStack stack) {
        return getStringTag(stack, MAP_TAG);
    }

    public static void setSelectedTeam(ItemStack stack, String selectedTeam) {
        setStringTag(stack, TEAM_TAG, selectedTeam);
    }

    public static String getSelectedTeam(ItemStack stack) {
        return getStringTag(stack, TEAM_TAG);
    }

    public static void setSelectedKind(ItemStack stack, String selectedKind) {
        setStringTag(stack, KIND_TAG, selectedKind);
    }

    public static String getSelectedKind(ItemStack stack) {
        String stored = getStringTag(stack, KIND_TAG);
        return normalizeSelectedKind(getSelectedType(stack), stored);
    }

    public static List<String> availableKindsForType(String gameType) {
        return ModeMapEditorSchemas.spawnPointLayerKeys(gameType);
    }

    public static String normalizeSelectedKind(String gameType, String selectedKind) {
        List<String> availableKinds = availableKindsForType(gameType);
        if (selectedKind != null && availableKinds.contains(selectedKind)) {
            return selectedKind;
        }
        return SpawnPointKind.INITIAL.serializedName();
    }

    public static void setEditMode(ItemStack stack, String editMode) {
        setStringTag(stack, EDIT_MODE_TAG, normalizeEditMode(editMode, getSelectedType(stack)));
    }

    public static String getEditMode(ItemStack stack) {
        return normalizeEditMode(getStringTag(stack, EDIT_MODE_TAG), getSelectedType(stack));
    }

    public static boolean isAreaMode(ItemStack stack) {
        return EDIT_MODE_AREA.equals(getEditMode(stack));
    }

    public static String normalizeEditMode(String editMode, String gameType) {
        if (EDIT_MODE_AREA.equalsIgnoreCase(editMode) && !availableAreaLayersForType(gameType).isEmpty()) {
            return EDIT_MODE_AREA;
        }
        return EDIT_MODE_POINT;
    }

    public static void setSelectedAreaLayer(ItemStack stack, String selectedAreaLayer) {
        setStringTag(stack, AREA_LAYER_TAG, selectedAreaLayer);
    }

    public static String getSelectedAreaLayer(ItemStack stack) {
        String stored = getStringTag(stack, AREA_LAYER_TAG);
        return normalizeSelectedAreaLayer(getSelectedType(stack), stored);
    }

    public static List<String> availableAreaLayersForType(String gameType) {
        return ModeMapEditorSchemas.areaLayerKeys(gameType);
    }

    public static String normalizeSelectedAreaLayer(String gameType, String selectedAreaLayer) {
        List<String> availableLayers = availableAreaLayersForType(gameType);
        if (selectedAreaLayer != null && availableLayers.contains(selectedAreaLayer)) {
            return selectedAreaLayer;
        }
        return availableLayers.isEmpty() ? "" : availableLayers.get(0);
    }

    public static void setAreaPos1(ItemStack stack, BlockPos pos) {
        setBlockPos(stack, AREA_POS_1_TAG, pos);
    }

    public static void setAreaPos2(ItemStack stack, BlockPos pos) {
        setBlockPos(stack, AREA_POS_2_TAG, pos);
    }

    public static BlockPos getAreaPos1(ItemStack stack) {
        return getBlockPos(stack, AREA_POS_1_TAG);
    }

    public static BlockPos getAreaPos2(ItemStack stack) {
        return getBlockPos(stack, AREA_POS_2_TAG);
    }

    private static void setBlockPos(ItemStack stack, String tag, BlockPos pos) {
        CompoundTag compoundTag = stack.getOrCreateTag();
        if (pos == null) {
            compoundTag.remove(tag);
            return;
        }
        compoundTag.putLong(tag, pos.asLong());
    }

    private static BlockPos getBlockPos(ItemStack stack, String tag) {
        CompoundTag compoundTag = stack.getTag();
        if (compoundTag == null || !compoundTag.contains(tag, Tag.TAG_LONG)) {
            return null;
        }
        return BlockPos.of(compoundTag.getLong(tag));
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag isAdvanced) {
        super.appendHoverText(stack, level, tooltip, isAdvanced);
        tooltip.add(TdmToolText.applicableModesTooltip());
        tooltip.add(Component.translatable("tooltip.fpsm.separator").withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.translatable("gui.fpsm.spawn_point_tool.edit_mode")
                .append(": ")
                .append(TdmToolText.editMode(isAreaMode(stack)).withStyle(ChatFormatting.AQUA)));
        tooltip.add(Component.translatable("tooltip.fpsm.spawn_point_tool.selected.type")
                .append(": ")
                .append((getSelectedType(stack).isBlank()
                        ? Component.translatable("tooltip.fpsm.none")
                        : TdmToolText.modeName(getSelectedType(stack))).withStyle(ChatFormatting.AQUA)));
        tooltip.add(Component.translatable("tooltip.fpsm.spawn_point_tool.selected.map")
                .append(": ")
                .append(Component.literal(getSelectedMap(stack).isBlank()
                        ? Component.translatable("tooltip.fpsm.none").getString()
                        : getSelectedMap(stack)).withStyle(ChatFormatting.GREEN)));
        tooltip.add(Component.translatable("tooltip.fpsm.spawn_point_tool.selected.team")
                .append(": ")
                .append(Component.literal(getSelectedTeam(stack).isBlank()
                        ? Component.translatable("tooltip.fpsm.none").getString()
                        : getSelectedTeam(stack)).withStyle(ChatFormatting.YELLOW)));
        tooltip.add(Component.translatable("tooltip.fpsm.spawn_point_tool.selected.kind")
                .append(": ")
                .append(TdmToolText.layerName(getSelectedType(stack), getSelectedKind(stack), false).withStyle(ChatFormatting.GOLD)));
        if (isAreaMode(stack)) {
            tooltip.add(Component.translatable("gui.fpsm.spawn_point_tool.area_layer")
                    .append(": ")
                    .append(TdmToolText.layerName(getSelectedType(stack), getSelectedAreaLayer(stack), true).withStyle(ChatFormatting.GOLD)));
            tooltip.add(Component.translatable("gui.fpsm.map_creator.pos1")
                    .append(": ")
                    .append(Component.literal(MapCreatorTool.formatPos(getAreaPos1(stack))).withStyle(ChatFormatting.YELLOW)));
            tooltip.add(Component.translatable("gui.fpsm.map_creator.pos2")
                    .append(": ")
                    .append(Component.literal(MapCreatorTool.formatPos(getAreaPos2(stack))).withStyle(ChatFormatting.YELLOW)));
        }
        tooltip.add(Component.translatable("tooltip.fpsm.separator").withStyle(ChatFormatting.GOLD));
        if (isAreaMode(stack)) {
            tooltip.add(Component.translatable("tooltip.fpsm.map_creator.left_click"));
            tooltip.add(Component.translatable("tooltip.fpsm.map_creator.right_click"));
        } else {
            tooltip.add(Component.translatable("tooltip.fpsm.spawn_point_tool.left_click"));
        }
        tooltip.add(Component.translatable("tooltip.fpsm.spawn_point_tool.ctrl_right_click"));
    }
}
