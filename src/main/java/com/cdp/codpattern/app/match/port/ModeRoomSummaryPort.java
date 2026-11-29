package com.cdp.codpattern.app.match.port;

import com.cdp.codpattern.app.match.model.RoomSummaryMetric;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;

public interface ModeRoomSummaryPort extends ModeRoomIdentityPort {
    String lifecycleStateKey();

    boolean isJoinable();

    boolean isRunning();

    /** Called for a joined, living participant in an opted-in mode. Override for custom combat phases. */
    default boolean allowsDamageDirection(ServerPlayer victim) {
        return isRunning() && "PLAYING".equals(lifecycleStateKey());
    }

    int playerCount();

    int maxPlayers();

    int remainingTimeTicks();

    List<RoomSummaryMetric> metrics();

    AreaData mapArea();

    String dimensionId();

    /** Whether this mode can inspect its configured match-end teleport point. */
    default boolean supportsConfiguredEndPoint() {
        return false;
    }

    /** The configured point, if present; this never supplies a recovery fallback. */
    default Optional<SpawnPointData> configuredEndPoint() {
        return Optional.empty();
    }
}
