package com.phasetranscrystal.fpsmatch.common.item;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.editor.ModeMapEditorSchemaRegistry;
import com.cdp.codpattern.app.tdm.model.TdmClientModePresentations;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

public final class TdmToolText {
    private TdmToolText() {
    }

    public static MutableComponent modeName(String type) {
        if (type.isBlank()) return Component.literal("-");
        return GameModeRegistry.find(type)
                .map(mode -> Component.translatableWithFallback(mode.displayNameKey(), type))
                .orElseGet(() -> Component.literal(type));
    }

    public static MutableComponent editMode(boolean area) {
        return area ? Component.translatable("gui.fpsm.spawn_point_tool.area")
                : Component.translatable("gui.fpsm.spawn_point_tool.point");
    }

    public static MutableComponent layerName(String type, String layer, boolean area) {
        if (layer.isBlank()) return Component.literal("-");
        return ModeMapEditorSchemaRegistry.find(type)
                .flatMap(schema -> area
                        ? schema.areaLayer(layer).map(def -> def.displayNameKey())
                        : schema.pointLayer(layer).map(def -> def.displayNameKey()))
                .filter(key -> !key.isBlank())
                .map(key -> Component.translatableWithFallback(key, layer))
                .orElseGet(() -> Component.literal(layer));
    }

    static Component itemName(String translationKey) {
        return Component.translatable(
                translationKey,
                teamDeathmatchLabel(),
                frontlineLabel()
        );
    }

    static Component applicableModesTooltip() {
        return Component.translatable(
                "tooltip.codpattern.applicable_modes",
                teamDeathmatchLabel(),
                frontlineLabel()
        );
    }

    private static MutableComponent teamDeathmatchLabel() {
        return coloredModeLabel(
                "mode.codpattern.teamdeathmatch.tool_name",
                TdmClientModePresentations.TEAM_DEATHMATCH_ACCENT_COLOR
        );
    }

    private static MutableComponent frontlineLabel() {
        return coloredModeLabel(
                "mode.codpattern.frontline.tool_name",
                TdmClientModePresentations.FRONTLINE_ACCENT_COLOR
        );
    }

    private static MutableComponent coloredModeLabel(String translationKey, int argbColor) {
        return Component.translatable(translationKey)
                .withStyle(style -> style.withColor(argbColor & 0xFFFFFF));
    }
}
