package com.cdp.codpattern.compat.tacz.event;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.tacz.guns.api.event.common.GunFireEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID)
public final class TdmOpeningGunfire {
    private TdmOpeningGunfire() {
    }

    public static boolean blocked(LivingEntity shooter) {
        if (shooter instanceof ServerPlayer player) {
            return FPSMCore.initialized()
                    && FPSMCore.getInstance().getMapByPlayerWithSpec(player).orElse(null) instanceof CodTdmMap map
                    && isOpening(map.readPort().phaseName())
                    && (BuiltInGameModes.isFrontline(map.getGameType()) || BuiltInGameModes.isTeamDeathMatch(map.getGameType()));
        }
        return shooter != null && shooter.level().isClientSide() && Boolean.TRUE.equals(
                DistExecutor.unsafeCallWhenOn(Dist.CLIENT, () -> () -> Client.blocked(shooter)));
    }

    private static boolean isOpening(String phase) {
        return "COUNTDOWN".equals(phase) || "WARMUP".equals(phase);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onFire(GunFireEvent event) {
        // A burst accepted before the vote may still have individual rounds scheduled.
        if (blocked(event.getShooter())) {
            event.setCanceled(true);
        }
    }

    private static final class Client {
        private static boolean blocked(LivingEntity shooter) {
            return shooter == Minecraft.getInstance().player && isOpening(ClientMatchState.currentPhase())
                    && BuiltInGameModes.isTeamMatchRoom(ClientMatchState.roomContextName());
        }
    }
}
