package com.cdp.codpattern.event.client;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.tacz.guns.client.gui.GunRefitScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class TaczRefitScreenBlocker {
    private TaczRefitScreenBlocker() {
    }

    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (shouldBlock(event.getNewScreen())) {
            event.setCanceled(true);
            notifyPlayer(Minecraft.getInstance());
        }
    }

    public static boolean isNativeScreen(Screen screen) {
        return screen != null && screen.getClass() == GunRefitScreen.class;
    }

    public static boolean shouldBlock(Screen screen) {
        return isNativeScreen(screen) && ClientModeRuntimeState.restrictsNativeRefit();
    }

    public static void closeIfRestricted(Minecraft minecraft) {
        if (shouldBlock(minecraft.screen)) {
            // TaCZ saves the held gun's laser color in its normal close callback.
            minecraft.screen.onClose();
            notifyPlayer(minecraft);
        }
    }

    private static void notifyPlayer(Minecraft minecraft) {
        if (minecraft.player != null) {
            minecraft.player.sendSystemMessage(Component.translatable("message.codpattern.refit.tacz_screen_disabled"));
        }
    }
}
