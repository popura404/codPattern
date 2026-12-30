package com.cdp.codpattern.event.client;

import com.cdp.codpattern.client.gui.modern.PauseMenuEntry;
import com.cdp.codpattern.client.gui.screen.ModeSelectScreen;
import com.cdp.codpattern.network.handler.ClientPacketHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;

@Mod.EventBusSubscriber(modid = "codpattern", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class CreateMenuButtonsHandler {
    private static List<PauseMenuEntry> entries = List.of();

    @SubscribeEvent
    public static void addButtons(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof PauseScreen screen)) return;
        detach(); // A resize rebuilds the existing pause menu without closing it.
        if (event.getListenersList().isEmpty()) return;
        entries = List.of(
                new PauseMenuEntry(screen, 24, "screen.codpattern.backpack.manage_button",
                        ClientPacketHandler::handleOpenBackpackScreen),
                new PauseMenuEntry(screen, 48, "screen.codpattern.room.button",
                        () -> Minecraft.getInstance().setScreen(new ModeSelectScreen(screen))));
        entries.forEach(event::addListener);
    }

    @SubscribeEvent
    public static void closing(ScreenEvent.Closing event) {
        if (event.getScreen() instanceof PauseScreen) detach();
    }

    private static void detach() {
        entries.forEach(PauseMenuEntry::detach);
        entries = List.of();
    }
}
