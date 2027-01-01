package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Layer;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.mojang.logging.LogUtils;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Client-only entry point. Register from client setup, after verifying the host API.
 * An editor emits typed field values into the current draft. It cannot publish a map.
 * Rendering receives projected anchor bounds in logical screen coordinates. */
public final class DeploymentComponents {
    private DeploymentComponents() {}
    public interface Component {
        default boolean edit(Layer layer, Element element, Consumer<Map<String,List<String>>> accept) { return false; }
        default boolean render(Layer layer, Element element, GuiGraphics graphics,
                               Map<String,Rect2i> anchors, boolean selected) { return false; }
        default void release() {}
    }

    private static final Map<String,Component> REGISTERED = new ConcurrentHashMap<>();
    private static final Set<String> DISABLED = ConcurrentHashMap.newKeySet();

    public static void register(ResourceLocation id, Component component) {
        if (REGISTERED.putIfAbsent(id.toString(),Objects.requireNonNull(component)) != null)
            throw new IllegalStateException("Duplicate client deployment component " + id);
    }

    public static boolean supports(Layer layer) {
        return layer != null && (layer.component().isEmpty() ||
                REGISTERED.containsKey(layer.component()) && !DISABLED.contains(layer.component()));
    }

    static boolean edit(Layer layer, Element element, Consumer<Map<String,List<String>>> accept) {
        if (!supports(layer) || layer.component().isEmpty() || element == null) return false;
        try {
            return REGISTERED.get(layer.component()).edit(layer,element,accept);
        } catch (RuntimeException | LinkageError failure) {
            disable(layer,failure);
            return false;
        }
    }

    static boolean render(Layer layer, Element element, GuiGraphics graphics, Map<String,Rect2i> anchors,
                          boolean selected) {
        if (!supports(layer) || layer.component().isEmpty()) return false;
        // External components can still use the existing Forge rendering contract.
        UiCanvas.flush();
        graphics.pose().pushPose();
        try {
            return REGISTERED.get(layer.component()).render(layer,element,graphics,Map.copyOf(anchors),selected);
        } catch (RuntimeException | LinkageError failure) {
            disable(layer,failure);
            return false;
        } finally { graphics.pose().popPose(); }
    }

    private static void disable(Layer layer, Throwable failure) {
        DISABLED.add(layer.component());
        LogUtils.getLogger().warn("Disabling deployment component {}",layer.component(),failure);
    }

    @net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid="codpattern",
            bus=net.minecraftforge.fml.common.Mod.EventBusSubscriber.Bus.MOD,
            value=net.minecraftforge.api.distmarker.Dist.CLIENT)
    public static final class Reload {
        private Reload() {}
        @net.minecraftforge.eventbus.api.SubscribeEvent
        public static void register(net.minecraftforge.client.event.RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) manager -> {
                var client = net.minecraft.client.Minecraft.getInstance();
                DeploymentContentPages.reload();
                if (client.screen instanceof DeploymentScreen) client.setScreen(null);
                else release();
            });
        }
    }

    static void release() {
        REGISTERED.forEach((key,component) -> {
            try { component.release(); }
            catch (RuntimeException | LinkageError failed) {
                LogUtils.getLogger().warn("Unable to release deployment component {}",key,failed);
            }
        });
        DISABLED.clear();
    }
}
