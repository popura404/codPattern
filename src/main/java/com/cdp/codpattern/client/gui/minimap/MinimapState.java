package com.cdp.codpattern.client.gui.minimap;

import net.minecraft.resources.ResourceLocation;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Per-match state. Display ownership and data ownership deliberately have separate lifetimes. */
final class MinimapState {
    private MinimapClient.Session session;
    private final Map<ResourceLocation, MinimapData.Arena> requests = new LinkedHashMap<>();
    private final Map<ResourceLocation, MinimapData.Layer> sources = new LinkedHashMap<>();
    private final Collection<MinimapData.Layer> layers = Collections.unmodifiableCollection(sources.values());

    MinimapClient.Session session() {
        return session;
    }

    MinimapClient.Session enter(String room, ResourceLocation dimension) {
        clear();
        session = new MinimapClient.Session(room, dimension);
        return session;
    }

    void clear() {
        session = null;
        requests.clear();
        sources.clear();
    }

    void show(ResourceLocation source, MinimapClient.Session match, MinimapData.Arena arena) {
        if (match != null && session == match) requests.put(source, arena);
    }

    void hide(ResourceLocation source, MinimapClient.Session match) {
        if (match != null && session == match) requests.remove(source);
    }

    void submit(ResourceLocation source, MinimapClient.Session match, MinimapData.Layer layer) {
        if (match != null && session == match) sources.put(source, layer);
    }

    void clearLayer(ResourceLocation source, MinimapClient.Session match) {
        if (match != null && session == match) sources.remove(source);
    }

    MinimapData.Arena arena() {
        return requests.isEmpty() ? null : requests.values().iterator().next();
    }

    Collection<MinimapData.Layer> layers() {
        return layers;
    }

    boolean jammed() {
        for (var layer : layers) if (layer.jammed()) return true;
        return false;
    }
}
