package com.cdp.codpattern.client.gui.minimap;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.model.MinimapArea;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientRoomViews;
import net.minecraft.resources.ResourceLocation;

/** Frontline and Team Deathmatch own one display request, independent of radar layers. */
public final class TdmMinimap {
    private static final ResourceLocation SOURCE = ResourceLocation.fromNamespaceAndPath(CodPatternConstants.MOD_ID, "team_modes");
    private static Request request;
    private static MinimapClient.Session shown;

    private TdmMinimap() {}

    record Request(RoomViewContext membership, String room, ResourceLocation dimension, MinimapData.Arena arena) {
        static Request from(RoomViewContext membership, ModeRuntimeStateSnapshot phase, MinimapArea bounds) {
            if (membership == null || phase == null || bounds == null || !"PLAYING".equals(phase.phaseKey())
                    || !membership.room().encode().equals(phase.roomKey()) || !BuiltInGameModes.isTeamMatchRoom(phase.roomKey())
                    || bounds.maxX() <= bounds.minX() || bounds.maxZ() <= bounds.minZ()) return null;
            return new Request(membership, phase.roomKey(), bounds.dimension(),
                    new MinimapData.Arena(bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ()));
        }

        boolean matches(MinimapClient.Session session) {
            return session != null && room.equals(session.room()) && dimension.equals(session.dimension());
        }
    }

    public static void update(ModeRuntimeStateSnapshot phase, MinimapArea bounds) {
        Request next = Request.from(ClientRoomViews.current(), phase, bounds);
        if (next == null) {
            close();
        } else if (!next.equals(request)) {
            if (shown != null && !next.matches(shown)) close();
            request = next;
            shown = null;
            tick();
        }
    }

    /** A phase can arrive before the local level has switched to the arena dimension. */
    public static void tick() {
        if (request == null) return;
        if (!request.membership().equals(ClientRoomViews.current()) || !"PLAYING".equals(ClientMatchState.currentPhase())) {
            close();
            return;
        }
        var session = MinimapClient.currentSession().orElse(null);
        if (shown != session && request.matches(session)) {
            MinimapClient.show(SOURCE, session, request.arena());
            shown = session;
        }
    }

    private static void close() {
        if (shown != null) MinimapClient.hide(SOURCE, shown);
        shown = null;
        request = null;
    }
}
