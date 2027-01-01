package com.phasetranscrystal.fpsmatch.common;

import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import com.phasetranscrystal.fpsmatch.common.item.MapCreatorTool;
import com.phasetranscrystal.fpsmatch.common.item.SpawnPointTool;
import com.phasetranscrystal.fpsmatch.FPSMatch;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = FPSMatch.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class FPSMEvents {
    private FPSMEvents() {
    }

    @SubscribeEvent
    public static void onPlayerTickEvent(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }

        ItemStack stack = player.getMainHandItem();
        boolean allowed = ToolAccessHelper.hasAdminAccess(player);
        if (allowed && stack.is(FPSMItemRegister.MAP_CREATOR_TOOL.get())) {
            FPSMItemRegister.MAP_CREATOR_TOOL.get().syncHeldPreview(player, stack);
            SpawnPointTool.clearHeldPreview(player);
        } else if (allowed && stack.is(FPSMItemRegister.SPAWN_POINT_TOOL.get())) {
            FPSMItemRegister.SPAWN_POINT_TOOL.get().syncHeldPreview(player, stack);
            MapCreatorTool.clearHeldPreview(player);
        } else {
            MapCreatorTool.clearHeldPreview(player);
            SpawnPointTool.clearHeldPreview(player);
        }
    }
}
