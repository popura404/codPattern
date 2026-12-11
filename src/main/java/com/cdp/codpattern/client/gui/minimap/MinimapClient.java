package com.cdp.codpattern.client.gui.minimap;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.client.ClientMatchState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/** Client-thread API for gameplay modules. Registration can be done in enqueued client setup. */
public final class MinimapClient {
    /** Identity token for one occurrence of a room in one client world. Retain it for deferred updates. */
    public static final class Session {
        private final String room;
        private final ResourceLocation dimension;
        final float pixelsPerBlock;

        Session(String room, ResourceLocation dimension) {
            this.room = room;
            this.dimension = dimension;
            this.pixelsPerBlock = BuiltInGameModes.isTeamMatchRoom(room) ? 1.25f : 1f;
        }

        public String room() { return room; }
        public ResourceLocation dimension() { return dimension; }
    }

    /** Frame rectangle in scaled GUI coordinates, right and bottom exclusive. */
    public record Bounds(int x, int y, int side) {
        public int right() { return x + side; }
        public int bottom() { return y + side; }
    }

    private static final MinimapState STATE = new MinimapState();
    private static final Map<ResourceLocation, MinimapData.MarkerRenderer> RENDERERS = new LinkedHashMap<>();
    private static final Map<ResourceLocation, BooleanSupplier> SUPPRESSORS = new LinkedHashMap<>();
    private static ClientLevel world;

    private MinimapClient() {}

    private static Session syncSession() {
        var mc = Minecraft.getInstance();
        String room = ClientMatchState.roomContextName();
        Session previous = STATE.session();
        if (mc.level == null || mc.player == null || room.isBlank()) {
            if (previous != null) reset();
            return null;
        }
        if (previous != null && world == mc.level && previous.room().equals(room)) return previous;
        reset();
        world = mc.level;
        return STATE.enter(room, world.dimension().location());
    }

    /** Resolve on the client thread after the local player's room context is synchronized. */
    public static Optional<Session> currentSession() {
        return Optional.ofNullable(syncSession());
    }

    /** First active request supplies the geometry. Updating a request preserves its position. */
    public static void show(ResourceLocation source, Session session, MinimapData.Arena arena) {
        syncSession();
        STATE.show(Objects.requireNonNull(source), session, Objects.requireNonNull(arena));
    }

    /** Withdraw only this source. The last withdrawal immediately drops the terrain cache. */
    public static void hide(ResourceLocation source, Session session) {
        syncSession();
        boolean wasRequested = STATE.arena() != null;
        STATE.hide(source, session);
        if (wasRequested && STATE.arena() == null) MinimapOverlay.reset();
    }

    /** Publish data independently of display ownership. Stale session tokens are ignored. */
    public static void submit(ResourceLocation source, Session session, MinimapData.Layer layer) {
        syncSession();
        STATE.submit(Objects.requireNonNull(source), session, Objects.requireNonNull(layer));
    }

    public static void clearLayer(ResourceLocation source, Session session) {
        syncSession();
        STATE.clearLayer(source, session);
    }

    /** Register a drawing and visibility rule for a namespaced marker type. */
    public static void registerRenderer(ResourceLocation type, MinimapData.MarkerRenderer renderer) {
        if (RENDERERS.putIfAbsent(Objects.requireNonNull(type), Objects.requireNonNull(renderer)) != null) {
            throw new IllegalStateException("Duplicate minimap marker renderer: " + type);
        }
    }

    /** A special camera can temporarily hide the map without revoking a gameplay request. */
    public static void registerSuppression(ResourceLocation source, BooleanSupplier suppressed) {
        if (SUPPRESSORS.putIfAbsent(Objects.requireNonNull(source), Objects.requireNonNull(suppressed)) != null) {
            throw new IllegalStateException("Duplicate minimap suppression: " + source);
        }
    }

    public static Optional<Bounds> visibleBounds(int guiHeight) {
        if (syncSession() == null || arena() == null || Minecraft.getInstance().options.hideGui) return Optional.empty();
        for (var suppressor : SUPPRESSORS.values()) if (suppressor.getAsBoolean()) return Optional.empty();
        return Optional.of(bounds(guiHeight));
    }

    static Bounds bounds(int guiHeight) {
        return new Bounds(8, 8, Mth.clamp(guiHeight / 3 + 14, 56, 112));
    }

    static MinimapData.Arena arena() { return STATE.arena(); }
    static float pixelsPerBlock() { return STATE.session().pixelsPerBlock; }
    static boolean jammed() { return STATE.jammed(); }
    static Collection<MinimapData.Layer> layers() { return STATE.layers(); }
    static MinimapData.MarkerRenderer renderer(ResourceLocation type) { return RENDERERS.get(type); }

    /** Called by CDP when a match ends or its room/world is removed. Registration survives matches. */
    public static void reset() {
        STATE.clear();
        world = null;
        MinimapOverlay.reset();
    }

    public static void endMatch(String room) {
        Session session = STATE.session();
        if (session != null && session.room().equals(room)) reset();
    }
}
