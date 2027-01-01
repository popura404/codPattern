package com.phasetranscrystal.fpsmatch.common.item;

import com.cdp.codpattern.app.match.deployment.DeploymentSessionService;
import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.phasetranscrystal.fpsmatch.FPSMatch;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import com.phasetranscrystal.fpsmatch.common.packet.AddAreaDataS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.AddPointDataS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.RemoveDebugDataByPrefixS2CPacket;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import com.phasetranscrystal.fpsmatch.util.PreviewColorUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.WeakHashMap;

/** Server-thread snapshots. The full authorized layer belongs to the deployment screen only. */
@Mod.EventBusSubscriber(modid = FPSMatch.MODID)
public final class LegacyHeldPreviews {
    static final LegacyHeldPreviews CREATOR = new LegacyHeldPreviews("map_creator", "HeldMapCreatorPreviewState");
    static final LegacyHeldPreviews SPAWN = new LegacyHeldPreviews("spawn_point", "HeldSpawnPointPreviewState");
    private static final int LIMIT = 16;
    private static final int INTERVAL = 10;
    private record Marker(String team, int color, int index, BlockPos pos, float yaw) {}
    private record Preview(String type, String name, AreaData area, List<Marker> points, boolean limited) {}
    private static final class View {
        int last;
        Preview preview;
    }
    private final WeakHashMap<ServerPlayer, View> viewers = new WeakHashMap<>();
    private final String prefix, oldTag;

    private LegacyHeldPreviews(String name, String oldTag) {
        this.prefix = "held_tool_preview:" + name + ":";
        this.oldTag = oldTag;
    }

    void sync(ServerPlayer player, ItemStack stack) {
        if (player == null) return;
        if (!player.isAlive() || !ToolAccessHelper.hasAdminAccess(player) || DeploymentSessionService.editing(player)) {
            clear(player);
            return;
        }
        var view = viewers.get(player);
        if (view != null && player.tickCount - view.last < INTERVAL) return;
        if (view == null) {
            view = new View();
            viewers.put(player, view);
            player.getPersistentData().remove(oldTag);
        }
        view.last = player.tickCount;
        var next = this == CREATOR ? creator(stack) : points(player, stack);
        if (java.util.Objects.equals(next, view.preview)) return;
        String key = prefix + player.getUUID() + ":";
        if (view.preview != null) FPSMatch.sendToPlayer(player, new RemoveDebugDataByPrefixS2CPacket(key));
        boolean limited = view.preview != null && view.preview.limited;
        view.preview = next;
        if (next == null) return;
        var name = next.name.isBlank() ? Component.translatable("gui.fpsm.map_creator.draft") : Component.literal(next.name);
        FPSMatch.sendToPlayer(player, new AddAreaDataS2CPacket(key + "area", name,
                PreviewColorUtil.getMapPreviewColor(next.type), next.area));
        for (var marker : next.points) {
            FPSMatch.sendToPlayer(player, new AddPointDataS2CPacket(key + marker.team + ":" + marker.index,
                    Component.literal(marker.team + " #" + (marker.index + 1)), marker.color,
                    Vec3.atCenterOf(marker.pos), marker.yaw));
        }
        if (!limited && next.limited)
            player.displayClientMessage(Component.translatable("screen.codpattern.deploy.legacy_preview_limit"), true);
    }

    private static Preview creator(ItemStack stack) {
        var first = MapCreatorTool.getBlockPos(stack, MapCreatorTool.BLOCK_POS_TAG_1);
        var second = MapCreatorTool.getBlockPos(stack, MapCreatorTool.BLOCK_POS_TAG_2);
        if (first == null || second == null) return null;
        String type = MapCreatorTool.getSelectedType(stack);
        if (!type.isBlank() && !MapCreatorToolModes.supports(type)) return null;
        String name = MapCreatorTool.getDraftMapName(stack).trim();
        return new Preview(type.isBlank() ? "draft" : type, name.length() <= 64 ? name : "",
                new AreaData(first, second), List.of(), false);
    }

    private static Preview points(ServerPlayer player, ItemStack stack) {
        String type = SpawnPointTool.getSelectedType(stack);
        String name = SpawnPointTool.getSelectedMap(stack).trim();
        if (type.isBlank() || name.isBlank() || DeploymentSchema.find(type).isEmpty()
                || SpawnPointTool.isAreaMode(stack)) return null;
        var map = FPSMCore.getInstance().getMapByTypeWithName(type, name).orElse(null);
        if (map == null || map.getServerLevel() != player.serverLevel()) return null;
        String layer = SpawnPointTool.getSelectedKind(stack);
        if (!SpawnPointTool.availableKindsForType(type).contains(layer)) return null;
        var kind = SpawnPointKind.fromSerializedName(layer);
        var teams = map.getMapTeams().getTeams().stream().sorted(Comparator.comparing(team -> team.name)).toList();
        var points = new ArrayList<Marker>(LIMIT);
        int quota = Math.max(1, LIMIT / Math.max(1, teams.size()));
        int remaining = LIMIT;
        boolean limited = false;
        for (int index = 0; index < teams.size(); index++) {
            var team = teams.get(index);
            int size = team.getSpawnPointCount(kind);
            int take = Math.min(size, Math.min(quota, remaining));
            remaining -= take;
            if (take < size) limited = true;
            int color = PreviewColorUtil.getPointPreviewColor(type, index);
            for (int i = 0; i < take; i++) {
                var point = team.getSpawnPointAt(kind, i);
                if (point.getDimension().equals(player.level().dimension()))
                    points.add(new Marker(team.name, color, i, point.getPosition().immutable(), point.getYaw()));
            }
        }
        return new Preview(type, map.getMapName(), map.getMapArea(), List.copyOf(points), limited);
    }

    void clear(ServerPlayer player) {
        var prior = viewers.remove(player);
        if (prior != null && prior.preview != null && player.connection != null)
            FPSMatch.sendToPlayer(player, new RemoveDebugDataByPrefixS2CPacket(prefix + player.getUUID() + ":"));
    }

    private static void clearBoth(ServerPlayer player) {
        CREATOR.clear(player);
        SPAWN.clear(player);
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            player.getPersistentData().remove(CREATOR.oldTag);
            player.getPersistentData().remove(SPAWN.oldTag);
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            CREATOR.viewers.remove(player);
            SPAWN.viewers.remove(player);
        }
    }

    @SubscribeEvent public static void changedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clearBoth(player);
    }

    @SubscribeEvent public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clearBoth(player);
    }

    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        CREATOR.viewers.clear();
        SPAWN.viewers.clear();
    }
}
