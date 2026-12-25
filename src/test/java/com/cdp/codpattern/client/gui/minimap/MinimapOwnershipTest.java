package com.cdp.codpattern.client.gui.minimap;

import com.cdp.codpattern.app.match.model.MinimapArea;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.verification.phase7.MainOnlyVerificationBootstrap;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Two independent gameplay modules exercise the same state used by the client facade. */
public final class MinimapOwnershipTest {
    public static void main(String[] args) {
        MainOnlyVerificationBootstrap.install();
        teamModes();
        sharedObjectives();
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
        state.show(mode, tdm, b);
        state.submit(radar, tdm, jamming);
        require(state.arena().equals(b) && state.jammed(), "missing live map before disconnect");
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

    private static void teamModes() {
        var world = id("world");
        var bounds = new MinimapArea(world, -21, -9, 16, 33);
        for (String type : List.of("frontline", "teamdeathmatch", "hardpoint")) {
            var room = new RoomViewContext(UUID.randomUUID(), RoomId.of(type, "mill"), UUID.randomUUID(), UUID.randomUUID());
            var key = room.room().encode();
            var session = new MinimapState().enter(key, world);
            for (String phase : List.of("COUNTDOWN", "WARMUP", "PLAYING", "ENDED", "WAITING")) {
                var view = new ModeRuntimeStateSnapshot(key, phase, 5, List.of(), Map.of(), List.of(), 1);
                var request = TdmMinimap.Request.from(room, view, bounds);
                if ("PLAYING".equals(phase) && !type.equals("hardpoint")) {
                    require(request != null && request.matches(session), "missing map for " + type);
                    require(request.arena().equals(new MinimapData.Arena(-21, -9, 16, 33)), "wrong bounds");
                    require(!request.matches(new MinimapState().enter(key, id("other"))), "wrong dimension");
                    require(!request.matches(new MinimapState().enter(type + "|other", world)), "wrong room");
                    require(TdmMinimap.Request.from(room, view, null) == null, "legacy packet created a map");
                    require(TdmMinimap.Request.from(room, view, new MinimapArea(world, 1, 0, 1, 1)) == null, "empty arena");
                } else {
                    require(request == null, "unexpected team map for " + type + " " + phase);
                }
            }
        }
    }

    private static void sharedObjectives() {
        var style = new MinimapData.Style(0xFF96E3DC, 1f, 0, false, false);
        var point = new MinimapData.Marker(MinimapData.OBJECTIVE, 2, 2, 0, Component.literal("A"), style);
        var same = new MinimapData.Marker(MinimapData.OBJECTIVE, 2, 2, 0, Component.literal("A"), style);
        var other = new MinimapData.Marker(MinimapData.OBJECTIVE, 3, 2, 0, Component.literal("B"), style);
        var mode = new MinimapData.Layer(false, List.of(point, other), null);
        var radar = new MinimapData.Layer(false, List.of(same), null);
        var arena = new MinimapData.Arena(0, 0, 8, 8);
        require(MinimapOverlay.contacts(arena, List.of(mode, radar), 0, 0).size() == 2, "duplicate objective");
        require(MinimapOverlay.contacts(arena, List.of(radar), 0, 0).size() == 1, "standalone objective lost");
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("fixture", path);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
