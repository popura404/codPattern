package com.cdp.codpattern.app.match.team;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeFamily;
import com.cdp.codpattern.app.match.model.ScoreboardKind;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.model.TeamPolicy;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Frozen alongside the mode catalog. Templates have global keys, playable names are local to one mode. */
public final class TeamRegistry {
    public interface Registrar {
        void register(ResourceLocation id, TeamDefinition team);
        void add(String gameType, ResourceLocation teamId);
        void rules(String gameType, TeamRules rules);
    }

    private final Map<ResourceLocation, TeamDefinition> templates;
    private final Map<String, List<TeamDefinition>> teams;
    private final Map<String, TeamRules> policies;
    private final Map<String, String> aliases;

    private TeamRegistry(Map<ResourceLocation, TeamDefinition> templates, Map<String, List<TeamDefinition>> teams,
                         Map<String, TeamRules> policies, Map<String, String> aliases) {
        this.templates = Map.copyOf(templates);
        this.teams = Map.copyOf(teams);
        this.policies = Map.copyOf(policies);
        this.aliases = Map.copyOf(aliases);
    }

    public static TeamRegistry current() {
        return ModeModules.catalog().teams();
    }

    public Optional<TeamDefinition> find(ResourceLocation id) {
        return Optional.ofNullable(templates.get(id));
    }

    public List<TeamDefinition> forMode(String gameType) {
        return teams.getOrDefault(canonical(gameType), List.of());
    }

    public TeamRules rules(String gameType) {
        return policies.getOrDefault(canonical(gameType), TeamRules.DEFAULT);
    }

    public static Optional<ResourceLocation> icon(String gameType, String teamName) {
        return current().forMode(gameType).stream().filter(team -> team.name().equals(teamName))
                .findFirst().flatMap(TeamDefinition::icon);
    }

    private String canonical(String gameType) {
        return aliases.getOrDefault(normalize(gameType), "");
    }

    private static String normalize(String name) {
        return Objects.requireNonNullElse(name, "").trim().toLowerCase(Locale.ROOT);
    }

    private record Binding(String mode, ResourceLocation id, boolean owner) {}

    /** Resolve references in a second pass so Forge mod construction order never affects the result. */
    public static TeamRegistry collect(List<ModeModule> modules, Map<String, GameModeDefinition> modes,
                                       Map<String, ResourceLocation> owners, Map<String, String> aliases) {
        Map<ResourceLocation, TeamDefinition> templates = new LinkedHashMap<>();
        Map<String, TeamRules> policies = new LinkedHashMap<>();
        List<Binding> bindings = new ArrayList<>();
        for (ModeModule module : modules) {
            module.registerTeams(new Registrar() {
                @Override
                public void register(ResourceLocation id, TeamDefinition team) {
                    Objects.requireNonNull(id, "team id");
                    if (templates.putIfAbsent(id, Objects.requireNonNull(team)) != null)
                        throw new IllegalStateException("Duplicate team template: " + id);
                    String name = team.name();
                    if (!TeamDefinition.isPlayableName(name))
                        throw new IllegalStateException("Invalid playable team name for " + id + ": " + name);
                }

                private String target(String gameType) {
                    String mode = aliases.get(normalize(gameType));
                    if (mode == null) throw new IllegalStateException("Unknown team mode: " + gameType);
                    TeamPolicy policy = modes.get(mode).teamPolicy();
                    if (policy == TeamPolicy.NONE || (policy != TeamPolicy.DYNAMIC_TEAMS
                            && !module.id().equals(owners.get(mode))))
                        throw new IllegalStateException("Mode does not accept team contributions: " + mode);
                    return mode;
                }

                @Override
                public void add(String gameType, ResourceLocation teamId) {
                    String mode = target(gameType);
                    bindings.add(new Binding(mode, Objects.requireNonNull(teamId), module.id().equals(owners.get(mode))));
                }

                @Override
                public void rules(String gameType, TeamRules rules) {
                    String mode = target(gameType);
                    if (policies.putIfAbsent(mode, Objects.requireNonNull(rules)) != null)
                        throw new IllegalStateException("Duplicate team rules: " + mode);
                }
            });
        }

        Map<String, List<TeamDefinition>> result = new LinkedHashMap<>();
        // Base teams retain their positions even when an extension sorts before the mode owner.
        bindings.sort(java.util.Comparator.comparing(Binding::owner).reversed());
        for (GameModeDefinition mode : modes.values()) {
            String key = mode.gameType();
            Map<String, TeamDefinition> roster = new LinkedHashMap<>();
            for (TeamDescriptor descriptor : mode.teams()) {
                // Legacy modules still own their room capacity and may reuse local names across modes.
                insert(key, roster, new TeamDefinition(descriptor, TeamDefinition.DEFAULT_LIMIT));
            }
            for (Binding binding : bindings) {
                if (!binding.mode().equals(key)) continue;
                TeamDefinition team = templates.get(binding.id());
                if (team == null) throw new IllegalStateException("Unknown team template for " + key + ": " + binding.id());
                insert(key, roster, team);
            }
            if ((mode.teamPolicy() == TeamPolicy.NONE && !roster.isEmpty())
                    || (mode.teamPolicy() == TeamPolicy.SINGLE_COOP_TEAM && roster.size() != 1))
                throw new IllegalStateException("Team count conflicts with policy: " + key);
            if (mode.family() == ModeFamily.PVP_FREE_FOR_ALL && (mode.teamPolicy() != TeamPolicy.NONE
                    || mode.scoreboardKind() != ScoreboardKind.PLAYER_SCORE
                    || mode.hasCapability(ModeCapability.TEAM_SELECTION) || mode.hasCapability(ModeCapability.TEAM_BALANCE)))
                throw new IllegalStateException("Free-for-all requires unteamed players and individual scores: " + key);
            result.put(key, List.copyOf(roster.values()));
        }
        return new TeamRegistry(templates, result, policies, aliases);
    }

    private static boolean reserved(String name) {
        return "spectator".equalsIgnoreCase(name) || TeamRules.TIE.equalsIgnoreCase(name);
    }

    private static void insert(String mode, Map<String, TeamDefinition> roster, TeamDefinition team) {
        String name = normalize(team.name());
        if (name.isEmpty() || reserved(name) || roster.putIfAbsent(name, team) != null)
            throw new IllegalStateException("Duplicate or reserved team name in " + mode + ": " + name);
    }
}
