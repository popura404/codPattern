package com.cdp.codpattern.compat.fpsmatch.map;

import com.cdp.codpattern.app.tdm.model.TdmGamePhase;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Map;

/** Counts both built-in sync entry points without replacing the production roster coordinator. */
public final class WaitingRoomSyncCompatTest {
    private static final class Port implements CodTdmClientSyncPort {
        boolean occupied;
        TdmGamePhase phase = TdmGamePhase.WAITING;
        int rosters, audiences, scores, keys;

        public boolean hasMembers() { return occupied; }
        public String roomKey() { keys++; return "frontline|test"; }
        public Map<String, List<PlayerInfo>> getTeamPlayers(boolean includeOffline) {
            rosters++;
            return Map.of("a", List.of());
        }
        public List<ServerPlayer> getJoinedPlayers() { audiences++; return List.of(); }
        public List<ServerPlayer> getSpectatorPlayers() { audiences++; return List.of(); }
        Map<String, Integer> scores() { scores++; return Map.of("a", 0); }
    }

    private static void publish(CodTdmClientSyncCoordinator sync, int ticks, boolean immediate) {
        for (int i = 0; i < ticks; i++) {
            sync.tick();
            if (immediate) sync.syncAfterRosterTick();
            else sync.syncToClient();
        }
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        var port = new Port();
        var sync = new CodTdmClientSyncCoordinator(port, () -> port.phase, () -> 0, () -> 0,
                port::scores, () -> "", () -> { throw new AssertionError("minimap outside PLAYING"); });
        publish(sync, 200, true);
        publish(sync, 200, false);
        int empty = port.rosters, audiences = port.audiences, scores = port.scores, keys = port.keys;
        port.occupied = true; // Retained roster member, no live connection.
        publish(sync, 200, true);
        int paired = port.rosters - empty;
        publish(sync, 200, false);
        int explicit = port.rosters - paired - empty;
        System.out.printf("Waiting room, 200 pairs per path: empty rosters=%d audience reads=%d scores=%d room keys=%d retained paired=%d explicit=%d%n",
                empty, audiences, scores, keys, paired, explicit);
        if (empty != 0 || audiences != 0 || scores != 0 || keys != 0 || paired != 200 || explicit != 400)
            throw new AssertionError("Waiting room work did not follow actual membership");
        var manager = CodTdmRoomManager.getInstance();
        var dirty = CodTdmRoomManager.class.getDeclaredField("roomListDirty");
        dirty.setAccessible(true);
        int maxMarks = 0;
        for (int round = 1; round <= 3; round++) {
            int marks = 0;
            for (int tick = 0; tick < 1200; tick++) {
                dirty.setBoolean(manager, false);
                publish(sync, 1, true);
                if (dirty.getBoolean(manager)) marks++;
            }
            System.out.printf("Lobby retained seat round=%d ticks=1200 dirtyTicks=%d%n", round, marks);
            maxMarks = Math.max(maxMarks, marks);
        }
        if (maxMarks != 0) throw new AssertionError("unchanged roster invalidated lobby");
        port.occupied = false;
        int occupied = port.rosters;
        publish(sync, 200, true);
        publish(sync, 200, false);
        if (port.rosters != occupied) throw new AssertionError("empty after final departure");
        port.phase = TdmGamePhase.COUNTDOWN;
        publish(sync, 1, true);
        if (port.rosters == occupied) throw new AssertionError("countdown must remain active");
        System.out.println("PASS waiting room synchronization");
    }
}
