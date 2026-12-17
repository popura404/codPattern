package com.cdp.codpattern.app.match.team;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * One server-thread scoreboard per free-for-all room. The mode admits participants,
 * keeps spectators separate, and calls the scoring methods only during live play.
 */
public final class FreeForAll {
    /** Transport key for the shared roster packet. Never register this as a team. */
    public static final String ROSTER_KEY = "players";
    private final Map<UUID, Stats> players = new LinkedHashMap<>();

    public record Stats(int score, int kills, int deaths, int streak, int maxKillStreak) {
        private static final Stats ZERO = new Stats(0, 0, 0, 0, 0);
    }

    public record Presence(String name, boolean ready, boolean alive, boolean invincible, int pingMs) {
        public Presence {
            Objects.requireNonNull(name, "name");
        }
    }

    public boolean join(UUID player) {
        return player != null && players.putIfAbsent(player, Stats.ZERO) == null;
    }

    /** A permanent departure removes the player's score. Keep the entry during a reconnect grace period. */
    public boolean leave(UUID player) {
        return players.remove(player) != null;
    }

    public boolean contains(UUID player) {
        return players.containsKey(player);
    }

    public int playerCount() {
        return players.size();
    }

    public boolean isEnemy(UUID first, UUID second) {
        return contains(first) && contains(second) && !first.equals(second);
    }

    /** Awards one point and records both sides of a kill. Invalid pairings leave all stats unchanged. */
    public boolean recordKill(UUID killer, UUID victim) {
        if (!isEnemy(killer, victim)) return false;
        Stats s = players.get(killer);
        if (s.score() == Integer.MAX_VALUE) return false;
        int streak = s.streak() + 1;
        players.put(killer, new Stats(s.score() + 1, s.kills() + 1, s.deaths(),
                streak, Math.max(s.maxKillStreak(), streak)));
        return recordDeath(victim);
    }

    /** Use for suicide or environmental death. No player receives a point. */
    public boolean recordDeath(UUID victim) {
        return players.computeIfPresent(victim, (id, s) ->
                new Stats(s.score(), s.kills(), s.deaths() + 1, 0, s.maxKillStreak())) != null;
    }

    /** Allows mode-specific bonuses and penalties without changing kill counts. */
    public boolean addScore(UUID player, int delta) {
        Stats s = players.get(player);
        if (s == null || delta == 0) return false;
        long updated = (long) s.score() + delta;
        if (updated < Integer.MIN_VALUE || updated > Integer.MAX_VALUE) return false;
        players.put(player, new Stats((int) updated, s.kills(), s.deaths(), s.streak(), s.maxKillStreak()));
        return true;
    }

    public Optional<Stats> stats(UUID player) {
        return Optional.ofNullable(players.get(player));
    }

    public Map<UUID, Integer> scores() {
        Map<UUID, Integer> result = new LinkedHashMap<>();
        players.forEach((id, stats) -> result.put(id, stats.score()));
        return Collections.unmodifiableMap(result);
    }

    /** Empty when there are no participants or the highest score is tied. */
    public Optional<UUID> winner() {
        return TeamRules.uniqueLeader(scores());
    }

    /**
     * Snapshot for RoomRosterSyncCoordinator. Return null for an offline member to omit their row.
     * PlayerInfo carries combat statistics. Use scores() for custom points.
     */
    public Map<String, List<PlayerInfo>> roster(Function<UUID, Presence> lookup) {
        List<PlayerInfo> rows = new ArrayList<>();
        players.forEach((id, stats) -> {
            Presence p = lookup.apply(id);
            if (p != null) rows.add(new PlayerInfo(id, p.name(), p.ready(), stats.kills(), stats.deaths(),
                    stats.maxKillStreak(), p.alive(), p.invincible(), p.pingMs()));
        });
        rows.sort(Comparator.<PlayerInfo>comparingInt(row -> players.get(row.uuid()).score()).reversed()
                .thenComparingInt(PlayerInfo::deaths).thenComparing(PlayerInfo::name, String.CASE_INSENSITIVE_ORDER));
        return Map.of(ROSTER_KEY, List.copyOf(rows));
    }

    /** Begin a fresh round with the current participants. */
    public void reset() {
        players.replaceAll((id, stats) -> Stats.ZERO);
    }

    public void clear() {
        players.clear();
    }
}
