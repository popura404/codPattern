package com.cdp.codpattern.compat.fpsmatch;

import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.compat.fpsmatch.map.CodTacticalTdmMap;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** Isolates mode callbacks at the room/generation that entered each synchronous operation. */
public final class RoomTickDispatch {
    private RoomTickDispatch() { }

    public static void tickMap(BaseMap map) {
        var rules = new MapRules(map);
        boolean advanced = run(map, "map_rules", rules);
        // Rules may delete this instance and register a replacement with the same room id.
        if (advanced && FPSMCore.initialized() && FPSMCore.getInstance().isRegistered(map))
            run(map, "map_sync", rules::sync);
    }

    /** Publication reuse is valid only inside this dispatch, never for another call in the same tick. */
    private static final class MapRules implements Consumer<Optional<UUID>> {
        private final BaseMap map;
        private Optional<UUID> rosterTick;

        private MapRules(BaseMap map) { this.map = map; }

        @Override
        public void accept(Optional<UUID> generation) {
            if (map.recoveryBlocked() || FpsMatchCoreGateway.roomHandle(map).flatMap(ModeRoomHandle::tickPort).isPresent()) {
                return;
            }
            if (map.victoryGoal()) map.victory();
            map.tick();
            if (map.getClass() == CodTdmMap.class || map.getClass() == CodTacticalTdmMap.class) {
                rosterTick = generation;
            }
        }

        private void sync(Optional<UUID> generation) {
            if (rosterTick != null && rosterTick.equals(generation) && !map.recoveryBlocked()) {
                ((CodTdmMap) map).syncAfterRosterTick();
            } else {
                map.syncToClient();
            }
        }
    }

    public static boolean run(BaseMap map, String stage, Consumer<Optional<UUID>> callback) {
        try {
            RoomTerminationService service = RoomTerminationService.get(map.getServerLevel().getServer());
            RoomId room = RoomTerminationService.id(map);
            if (service.tickFaulted(room)) return false;
            Optional<UUID> generation = service.existingGeneration(room);
            try {
                com.cdp.codpattern.app.match.service.ServerRoomViews.withRoom(room, () -> callback.accept(generation));
                return true;
            } catch (RuntimeException | LinkageError failure) {
                LogUtils.getLogger().error("Room {} generation {} failed during {}", room, generation, stage, failure);
                service.failTick(map, generation.orElse(null), stage, failure);
            }
        } catch (RuntimeException | LinkageError failure) {
            LogUtils.getLogger().error("Room {} could not dispatch or recover {}", map.mapName, stage, failure);
        }
        return false;
    }
}
