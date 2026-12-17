package com.cdp.codpattern.client.state;

import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.app.tdm.model.TdmTeamNames;
import com.cdp.codpattern.app.tdm.service.TdmSettlementTiming;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The final roster and pause-aware monotonic clock for a single match presentation. */
public final class TdmSettlementState {
    private final TeamStandings standings;
    private final String winningTeam;
    private final Map<String, List<PlayerInfo>> rosters;
    private final Map<UUID, String> teamByPlayer = new HashMap<>();
    private long startNanos;
    private long pausedAtNanos;
    private boolean paused;

    TdmSettlementState(int kortacScore, int specgruScore, Map<String, List<PlayerInfo>> players,
                       int remainingTicks, long nowNanos) {
        this(kortacScore, specgruScore, players, remainingTicks, nowNanos, "");
    }

    TdmSettlementState(int kortacScore, int specgruScore, Map<String, List<PlayerInfo>> players,
                       int remainingTicks, long nowNanos, String forcedWinnerTeam) {
        this(TeamStandings.legacy(kortacScore, specgruScore), players, remainingTicks, nowNanos, forcedWinnerTeam);
    }

    TdmSettlementState(TeamStandings standings, Map<String, List<PlayerInfo>> players,
                       int remainingTicks, long nowNanos, String forcedWinnerTeam) {
        this.standings = standings;
        this.winningTeam = TeamRules.TIE.equals(forcedWinnerTeam) ? ""
                : forcedWinnerTeam != null && standings.scores().containsKey(forcedWinnerTeam)
                ? forcedWinnerTeam : TeamRules.highestScore(standings.scores());
        Map<String, List<PlayerInfo>> snapshot = new HashMap<>();
        players.forEach((team, members) -> {
            snapshot.put(team, List.copyOf(members));
            members.forEach(member -> teamByPlayer.put(member.uuid(), team));
        });
        rosters = Map.copyOf(snapshot);
        // Older servers did not send a remaining time for ENDED.
        int elapsedTicks = remainingTicks > 0 ? Math.max(0, TdmSettlementTiming.TOTAL_TICKS - remainingTicks) : 0;
        startNanos = nowNanos - elapsedTicks * 50_000_000L;
    }

    public Map<String, List<PlayerInfo>> rosters() {
        return rosters;
    }

    public TeamStandings standings() {
        return standings;
    }

    public int kortacScore() {
        return standings.score(TdmTeamNames.KORTAC);
    }

    public int specgruScore() {
        return standings.score(TdmTeamNames.SPECGRU);
    }

    /** Empty only for a draw. The winning team can have fewer points. */
    public String winningTeam() {
        return winningTeam;
    }

    public static String winnerFromScores(int kortacScore, int specgruScore) {
        if (kortacScore == specgruScore) return "";
        return kortacScore > specgruScore ? TdmTeamNames.KORTAC : TdmTeamNames.SPECGRU;
    }

    public String teamOf(UUID player) {
        return teamByPlayer.getOrDefault(player, "");
    }

    public double elapsedSeconds(long nowNanos, boolean gamePaused) {
        if (gamePaused != paused) {
            if (gamePaused) {
                pausedAtNanos = nowNanos;
            } else {
                startNanos += nowNanos - pausedAtNanos;
            }
            paused = gamePaused;
        }
        long elapsedNanos = (paused ? pausedAtNanos : nowNanos) - startNanos;
        return Math.min(TdmSettlementTiming.TOTAL_TICKS / 20.0, Math.max(0L, elapsedNanos) / 1_000_000_000.0);
    }
}
