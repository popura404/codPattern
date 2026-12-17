package com.cdp.codpattern.app.match.team;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class FreeForAllCompatTest {
    public static void main(String[] args) {
        UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3), viewer = new UUID(0, 4);
        FreeForAll room = new FreeForAll();
        require(room.winner().isEmpty() && room.join(a) && room.join(b) && room.join(c), "admission");
        require(room.isEnemy(a, b) && room.isEnemy(c, a) && !room.isEnemy(a, a)
                && !room.isEnemy(viewer, b) && !room.isEnemy(b, null), "participant hostility");
        require(!room.recordKill(a, a) && !room.recordKill(viewer, b) && !room.recordKill(a, viewer)
                && !room.recordDeath(viewer) && !room.addScore(viewer, 100), "invalid scoring");
        require(room.recordKill(a, b) && room.recordKill(a, c) && !room.join(a), "duplicate join");
        require(room.recordDeath(a) && room.recordKill(a, b), "environmental death");
        require(room.stats(a).orElseThrow().equals(new FreeForAll.Stats(3, 3, 1, 1, 2))
                && room.stats(b).orElseThrow().deaths() == 2, "combat stats and streaks");
        var scores = room.scores();
        require(scores.equals(Map.of(a, 3, b, 0, c, 0)) && room.winner().orElseThrow().equals(a), "unique leader");
        require(room.addScore(b, 3) && room.winner().isEmpty(), "top tie");
        require(room.addScore(c, 4) && room.winner().orElseThrow().equals(c), "higher score breaks tie");
        var roster = room.roster(id -> id.equals(b) ? null :
                new FreeForAll.Presence(id.equals(a) ? "Alpha" : "Charlie", true, true, false, 40));
        require(roster.equals(Map.of("players", List.of(
                new PlayerInfo(c, "Charlie", true, 0, 1, 0, true, false, 40),
                new PlayerInfo(a, "Alpha", true, 3, 1, 2, true, false, 40)))),
                "roster hides offline rows and keeps bonus points distinct from kills");
        require(room.leave(c) && !room.isEnemy(c, a) && room.stats(c).isEmpty()
                && room.winner().isEmpty(), "departed participant cannot win");
        room.reset();
        require(room.playerCount() == 2 && room.scores().equals(Map.of(a, 0, b, 0))
                && room.stats(a).orElseThrow().equals(new FreeForAll.Stats(0, 0, 0, 0, 0)), "new round");
        require(room.addScore(a, -3) && room.addScore(b, -2) && room.winner().orElseThrow().equals(b),
                "penalties may leave every player below zero");
        room.reset();
        require(room.addScore(a, Integer.MAX_VALUE) && !room.addScore(a, 1) && !room.recordKill(a, b)
                && room.stats(b).orElseThrow().deaths() == 0, "overflow cannot partially update a kill");
        room.clear();
        require(room.playerCount() == 0 && room.winner().isEmpty() && scores.get(a) == 3, "detached score snapshot");
        System.out.println("PASS free-for-all scoring and roster");
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
