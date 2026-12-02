package com.cdp.codpattern.app.match.runtime.termination;

import com.cdp.codpattern.app.match.model.RoomId;
import java.util.UUID;

/** Identity captured by the server, never supplied as an authority by a client. */
public record ForceEndContext(RoomId roomId, UUID generation, UUID operationId,
                              String actor, String reason, String cleanupActor, String cleanupReason,
                              boolean resumedAfterRestart) {
    /** Original constructor used by already compiled modes. */
    public ForceEndContext(RoomId roomId, UUID generation, UUID operationId, String actor, String reason) {
        this(roomId, generation, operationId, actor, reason, actor, reason, false);
    }

    public String triggerReason() {
        return resumedAfterRestart ? "SERVER_RECOVERY" : cleanupReason == null ? reason : cleanupReason;
    }

    public String triggerActor() {
        return resumedAfterRestart ? "server" : cleanupActor == null ? actor : cleanupActor;
    }
}
