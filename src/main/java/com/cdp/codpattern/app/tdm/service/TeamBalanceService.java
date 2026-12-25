package com.cdp.codpattern.app.tdm.service;

import com.cdp.codpattern.app.match.team.TeamRules;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/** Original addon entry points, using the same default policy as registered modes. */
public final class TeamBalanceService {
    public record TeamSnapshot(String name, int playerCount) {}

    private TeamBalanceService() {}

    private static List<TeamRules.TeamSnapshot> snapshot(List<TeamSnapshot> teams) {
        return teams.stream().map(team -> new TeamRules.TeamSnapshot(team.name(), team.playerCount())).toList();
    }

    public static Optional<String> chooseAutoJoinTeam(List<TeamSnapshot> teams, Predicate<String> full, int maxTeamDiff) {
        return TeamRules.DEFAULT.autoJoin(snapshot(teams), full, maxTeamDiff);
    }

    public static boolean canJoinWithBalance(List<TeamSnapshot> teams, String joiningTeam, int maxTeamDiff) {
        return TeamRules.DEFAULT.canJoin(snapshot(teams), joiningTeam, maxTeamDiff);
    }

    public static boolean canSwitchWithBalance(List<TeamSnapshot> teams, String currentTeam, String targetTeam,
                                               int maxTeamDiff) {
        return TeamRules.DEFAULT.canSwitch(snapshot(teams), currentTeam, targetTeam, maxTeamDiff);
    }
}
