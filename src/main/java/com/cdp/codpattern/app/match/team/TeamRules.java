package com.cdp.codpattern.app.match.team;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/** Stateless mode policy shared by rooms. The enemy relation must be identical on both sides. */
public interface TeamRules {
    TeamRules DEFAULT = new TeamRules() {};
    String TIE = "TIE";
    record TeamSnapshot(String name, int playerCount) {}

    default boolean isEnemy(String first, String second) {
        return !first.equals(second);
    }

    default boolean canJoin(List<TeamSnapshot> teams, String target, int maxDifference) {
        return balancedAfter(teams, null, target, maxDifference);
    }

    default boolean canSwitch(List<TeamSnapshot> teams, String current, String target, int maxDifference) {
        return balancedAfter(teams, current, target, maxDifference);
    }

    private static boolean balancedAfter(List<TeamSnapshot> teams, String current, String target, int maxDifference) {
        if (maxDifference < 0 || teams.isEmpty()) return true;
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (TeamSnapshot team : teams) {
            int size = team.playerCount();
            if (team.name().equals(current)) size = Math.max(0, size - 1);
            if (team.name().equals(target)) size++;
            min = Math.min(min, size);
            max = Math.max(max, size);
        }
        return max - min <= maxDifference;
    }

    default Optional<String> autoJoin(List<TeamSnapshot> teams, Predicate<String> full, int maxDifference) {
        return teams.stream().sorted(Comparator.comparingInt(TeamSnapshot::playerCount))
                .map(TeamSnapshot::name)
                .filter(name -> !full.test(name) && canJoin(teams, name, maxDifference))
                .findFirst();
    }

    default int killPoints(String killerTeam, String victimTeam) {
        return 1;
    }

    /** Preserve the two-side rule. With multiple opponents there is no implicit beneficiary. */
    default Optional<String> environmentalPoint(String victimTeam, Set<String> teams) {
        if (!teams.contains(victimTeam) || teams.size() != 2) return Optional.empty();
        return teams.stream().filter(other -> !other.equals(victimTeam) && isEnemy(victimTeam, other)).findFirst();
    }

    default boolean victoryReached(Map<String, Integer> scores, int ticks, int timeLimitTicks, int scoreLimit) {
        return ticks >= timeLimitTicks || scores.values().stream().anyMatch(score -> score >= scoreLimit);
    }

    /** Return the winning local ID, or the empty string for a draw. */
    default String winner(Map<String, Integer> scores) {
        return highestScore(scores);
    }

    static String highestScore(Map<String, Integer> scores) {
        return uniqueLeader(scores).orElse("");
    }

    static <K> Optional<K> uniqueLeader(Map<K, Integer> scores) {
        int best = Integer.MIN_VALUE;
        K winner = null;
        boolean tied = false;
        for (var entry : scores.entrySet()) {
            int score = entry.getValue();
            if (winner == null || score > best) {
                best = score;
                winner = entry.getKey();
                tied = false;
            } else if (score == best) {
                tied = true;
            }
        }
        return tied ? Optional.empty() : Optional.ofNullable(winner);
    }
}
