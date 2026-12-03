package com.cdp.codpattern.app.match.service;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.runtime.termination.PlayerRecoveryRecord;

import java.util.UUID;

/** Only committed handoffs are persisted. The source and destination identities survive a reconnect. */
public record RoomTransferRecord(UUID requestId, RoomViewContext source, RoomId target, UUID targetGeneration,
                                 String team, PlayerRecoveryRecord.Target returnTarget, Stage stage) {
    public enum Stage { LEAVING, JOINING, ENTERING, ROLLING_BACK }

    RoomTransferRecord at(Stage next) {
        return new RoomTransferRecord(requestId, source, target, targetGeneration, team, returnTarget, next);
    }
}
