package com.cdp.codpattern.app.match.port;

import com.cdp.codpattern.app.match.model.ModeRoomTickContext;

/** Owns gameplay advancement for a room. FPSMatch continues to publish the map's normal client sync. */
public interface ModeRoomTickPort extends ModeRoomIdentityPort {
    void tick(ModeRoomTickContext context);
}
