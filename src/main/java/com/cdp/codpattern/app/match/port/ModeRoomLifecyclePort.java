package com.cdp.codpattern.app.match.port;

import com.cdp.codpattern.app.match.model.JoinRoomRequest;
import com.cdp.codpattern.app.match.model.JoinRoomResult;
import com.cdp.codpattern.app.match.model.LeaveRoomResult;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

public interface ModeRoomLifecyclePort extends ModeRoomIdentityPort {
    /** Read-only destination check while the player still belongs to the source room. */
    default JoinRoomResult checkTransferAdmission(ServerPlayer player, JoinRoomRequest request) {
        return JoinRoomResult.failure(roomId(), "TRANSFER_UNSUPPORTED", "");
    }

    JoinRoomResult join(ServerPlayer player, JoinRoomRequest request);

    LeaveRoomResult leave(ServerPlayer player);

    /** Return true after handling the disconnect (including a decision to retain the seat). */
    default boolean onMemberDisconnected(ServerPlayer player, UUID generation) {
        return false;
    }

    /** Return true after restoring or declining this login. False delegates to the existing map callback. */
    default boolean onMemberReconnected(ServerPlayer player, UUID generation) {
        return false;
    }

    void syncToClient();

    /** Required for every mode; no fallback to mode-dependent victory/reset semantics. */
    com.cdp.codpattern.app.match.runtime.termination.ModeForceEndHandler forceEndHandler();
}
