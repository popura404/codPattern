package com.cdp.codpattern.client.gui.minimap;

import com.cdp.codpattern.verification.phase7.MainOnlyVerificationBootstrap;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** Two independent gameplay modules exercise the same state used by the client facade. */
public final class MinimapOwnershipTest {
    public static void main(String[] args) {
        MainOnlyVerificationBootstrap.install();
        var state = new MinimapState();
        var mode = id("mode");
        var event = id("event");
        var radar = id("radar");
        var dimension = id("world");
        var a = new MinimapData.Arena(-40, 20, 90, 60);
        var b = new MinimapData.Arena(0, 0, 32, 16);
        var session = state.enter("game|arena", dimension);
        var jamming = new MinimapData.Layer(true, List.of(), null);
        var empty = new MinimapData.Layer(false, List.of(), null);
        state.submit(radar, session, jamming);
        require(state.arena() == null && state.jammed(), "radar data opened the map");
        state.show(mode, session, b);
        state.show(event, session, b);
        state.show(mode, session, a);
        require(state.arena().equals(a), "updating one request changed its priority");
        state.submit(mode, session, empty);
        state.clearLayer(radar, session);
        require(!state.jammed() && state.layers().size() == 1 && state.arena().equals(a), "clearing data removed another owner");
        state.hide(mode, session);
        require(state.arena().equals(b), "closing one source hid the other");
        state.hide(event, session);
        require(state.arena() == null && state.layers().size() == 1, "hiding discarded independent data");
        state.show(event, session, b);
        state.submit(radar, session, jamming);
        var next = state.enter("game|arena", dimension);
        state.show(mode, session, a);
        state.submit(radar, session, jamming);
        require(state.arena() == null && state.layers().isEmpty(), "stale token leaked into next match");
        state.show(event, next, b);
        state.submit(radar, next, jamming);
        state.hide(event, session);
        state.clearLayer(radar, session);
        require(state.arena().equals(b) && state.jammed(), "old callback cleared new match");
        var frontline = state.enter("frontline|arena", dimension);
        state.show(mode, frontline, b);
        require(frontline.pixelsPerBlock == 1.25f, "Frontline terrain scale");
        var addon = state.enter("hardpoint|arena", dimension);
        state.show(mode, addon, b);
        require(addon.pixelsPerBlock == 1f, "same arena retained the preceding mode's zoom");
        var tdm = state.enter("teamdeathmatch|arena", dimension);
        require(tdm.pixelsPerBlock == 1.25f, "Team Deathmatch terrain scale");
        state.clear();
        require(state.session() == null && state.arena() == null && !state.jammed(), "disconnect retained state");
        var scan = new MinimapData.Scan(80, 40, 3, 20);
        require(scan.progress(87, 0) == 0.5f && scan.progress(119, 0) == 1f && scan.progress(120, 0) < 0,
                "scan stopped following the server snapshot");
        require(MinimapClient.bounds(540).equals(new MinimapClient.Bounds(8, 8, 112))
                && MinimapClient.bounds(90).equals(new MinimapClient.Bounds(8, 8, 56))
                && MinimapClient.bounds(240).bottom() == 102 && MinimapClient.bounds(800).side() == 112,
                "GUI-scaled frame changed");
        System.out.println("Minimap ownership, lifecycle, scan and GUI bounds passed");
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("fixture", path);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
