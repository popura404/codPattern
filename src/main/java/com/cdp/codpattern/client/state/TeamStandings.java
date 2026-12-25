package com.cdp.codpattern.client.state;

import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.tdm.model.TdmTeamNames;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The server determines membership. Local descriptors only supply ordering and presentation. */
public final class TeamStandings {
    private final List<String> teams;
    private final Map<String, TeamDescriptor> descriptors;
    private final Map<String, Integer> scores;

    public TeamStandings(List<TeamDescriptor> registered, Map<String, Integer> scores, Set<String> rosterTeams) {
        // Neither the score nor the roster packet guarantees iteration order.
        Set<String> remaining = new TreeSet<>(scores.keySet());
        remaining.addAll(rosterTeams);
        remaining.removeIf(id -> id.isBlank() || "spectator".equalsIgnoreCase(id));
        List<String> ordered = new ArrayList<>();
        Map<String, TeamDescriptor> known = new HashMap<>();
        for (TeamDescriptor descriptor : registered) {
            if (remaining.remove(descriptor.teamName())) {
                ordered.add(descriptor.teamName());
                known.put(descriptor.teamName(), descriptor);
            }
        }
        ordered.addAll(remaining);
        Map<String, Integer> points = new HashMap<>();
        for (String team : ordered) points.put(team, scores.getOrDefault(team, 0));
        this.teams = List.copyOf(ordered);
        this.descriptors = Map.copyOf(known);
        this.scores = Map.copyOf(points);
    }

    public static TeamStandings legacy(int kortac, int specgru) {
        return new TeamStandings(List.of(), Map.of(TdmTeamNames.KORTAC, kortac, TdmTeamNames.SPECGRU, specgru),
                Set.of());
    }

    public List<String> teams() {
        return teams;
    }

    public TeamDescriptor descriptor(String team) {
        return descriptors.get(team);
    }

    public Map<String, Integer> scores() {
        return scores;
    }

    public int score(String team) {
        return scores.getOrDefault(team, 0);
    }

    /** Compare the player's score against the best other team, including ties for first. */
    public int lead(String team) {
        if (teams.size() < 2 || !scores.containsKey(team)) return 0;
        int opponent = Integer.MIN_VALUE;
        for (String id : teams) {
            if (!id.equals(team)) opponent = Math.max(opponent, score(id));
        }
        return Integer.compare(score(team), opponent);
    }
}
