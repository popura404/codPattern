package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.app.match.model.RoomId;
import com.phasetranscrystal.fpsmatch.common.item.MapCreatorTool;
import com.phasetranscrystal.fpsmatch.common.item.SpawnPointTool;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;

import java.nio.charset.StandardCharsets;

/** A one-shot, read-only interpretation of the original stack. Never trust legacy list indices. */
public record LegacyDeployment(boolean creator, String mode, String name, Hit first, Hit second,
                               String team, SpawnPointKind kind, Hit point, float yaw, String warning) {
    public static LegacyDeployment capture(Player player, ToolSource source, BlockPos clicked) {
        var stack = player.getMainHandItem();
        if (source == ToolSource.LEGACY_CREATOR) {
            var a = MapCreatorTool.getBlockPos(stack, MapCreatorTool.BLOCK_POS_TAG_1);
            var b = MapCreatorTool.getBlockPos(stack, MapCreatorTool.BLOCK_POS_TAG_2);
            var first = corner(player, a);
            var second = corner(player, b);
            var name = MapCreatorTool.getDraftMapName(stack);
            boolean usable = name.length() <= 64 && name.getBytes(StandardCharsets.UTF_8).length <= 100
                    && name.codePoints().noneMatch(Character::isISOControl);
            boolean partial = !usable || a != null && first == null || b != null && second == null;
            return new LegacyDeployment(true, MapCreatorTool.getSelectedType(stack), usable ? name : "", first, second,
                    "", null, null, 0, partial ? "legacy_partial" : "");
        }
        if (source != ToolSource.LEGACY_SPAWN) return null;
        var tag = stack.getTag();
        String layer = tag == null ? "" : tag.getString("SelectedSpawnPointKind");
        SpawnPointKind kind = null;
        if (tag != null && !"AREA".equalsIgnoreCase(tag.getString("SelectedEditMode"))) {
            for (var type : SpawnPointKind.values()) if (type.serializedName().equals(layer)) kind = type;
        }
        Hit point = null;
        String warning = "";
        if (clicked != null) {
            point = DeploymentPicking.trace(player.level(), player.getEyePosition(), player.getLookAngle());
            warning = !point.valid() ? point.error() : !point.block().equals(clicked) ? "changed"
                    : DeploymentPicking.spawnError(player.level(), point, null);
            if (!warning.isEmpty()) point = null;
        }
        return new LegacyDeployment(false, SpawnPointTool.getSelectedType(stack), SpawnPointTool.getSelectedMap(stack),
                null, null, SpawnPointTool.getSelectedTeam(stack), kind, point, player.getYRot(), warning);
    }

    private static Hit corner(Player player, BlockPos pos) {
        if (pos == null) return null;
        var eye = player.getEyePosition();
        var hit = DeploymentPicking.trace(player.level(), eye, pos.getCenter().subtract(eye));
        return hit.valid() && pos.equals(hit.block()) ? hit : null;
    }

    RoomId room() {
        return creator || mode.isBlank() || name.isBlank() ? null : RoomId.of(mode, name);
    }

    String fill(CreationDraft draft) {
        var schema = com.cdp.codpattern.app.match.deployment.DeploymentSchema.find(draft.mode());
        if (schema.isEmpty() || !schema.get().create() || !mode.isBlank()
                && com.cdp.codpattern.app.match.deployment.DeploymentSchema.find(mode)
                        .filter(source -> source.mode().equals(draft.mode())).isEmpty()) return "legacy_target";
        if (draft.dirty()) return "legacy_existing";
        if (!name.isBlank()) draft.name(name);
        if (first != null) draft.move(1, first);
        if (second != null) draft.move(2, second);
        return warning.isEmpty() ? "legacy_imported" : warning;
    }
}
