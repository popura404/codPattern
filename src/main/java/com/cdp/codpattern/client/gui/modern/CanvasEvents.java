package com.cdp.codpattern.client.gui.modern;

import com.cdp.codpattern.client.gui.minimap.MinimapOverlay;
import com.cdp.codpattern.client.gui.overlay.TdmSettlementRenderer;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.GameShuttingDownEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Complete only batches actually opened by COD, before later overlays can cover them. */
@Mod.EventBusSubscriber(modid = "codpattern", value = Dist.CLIENT)
public final class CanvasEvents {
    private CanvasEvents() {}

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void screen(ScreenEvent.Render.Post event) { UiCanvas.finish(); }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void overlay(RenderGuiOverlayEvent.Post event) { UiCanvas.finish(); }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hud(RenderGuiEvent.Post event) { UiCanvas.finish(); }

    private static void reload() {
        MinimapOverlay.reset();
        TdmSettlementRenderer.clearCache();
        UiCanvas.reload();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void shutdown(GameShuttingDownEvent event) {
        reload();
        UiCanvas.close();
    }

    @Mod.EventBusSubscriber(modid = "codpattern", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Reload {
        @SubscribeEvent
        public static void register(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) manager -> reload());
        }
    }
}
