package com.cdp.codpattern.app.match.team;

import com.cdp.codpattern.app.match.ModeCatalog;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.model.*;
import com.cdp.codpattern.app.tdm.TdmModeModule;
import com.cdp.codpattern.app.match.team.TeamRules.TeamSnapshot;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

public final class TeamRegistryCompatTest {
    private static final ResourceLocation THIRD = ResourceLocation.tryBuild("example", "third");
    private static final ResourceLocation RED = ResourceLocation.tryBuild("codpattern", "kortac");
    private static final TeamRules RULES = new TeamRules() {
        @Override public boolean canJoin(List<TeamSnapshot> teams, String target, int diff) {
            return target.equals("third");
        }
    };

    public static void main(String[] args) {
        ModeModule addon = module("addon", List.of(
                mode("fixed", TeamPolicy.FIXED_TEAMS, List.of(descriptor("red"))),
                mode("other", TeamPolicy.FIXED_TEAMS, List.of(descriptor("red"))),
                mode("solo", TeamPolicy.NONE, List.of())), teams -> {
            teams.add("fixed", RED);
            teams.add("cdptacticaltdm", THIRD);
            teams.rules("teamdeathmatch", RULES);
        });
        ModeModule templates = module("templates", List.of(),
                teams -> teams.register(THIRD, new TeamDefinition(descriptor("third"), 5, Optional.of(THIRD))));
        var catalog = ModeCatalog.create(List.of(templates, TdmModeModule.INSTANCE, addon));
        var registry = catalog.teams();
        require(registry.find(THIRD).orElseThrow().icon().orElseThrow().equals(THIRD), "optional icon");
        require(new TeamDescriptor("third", null, "", 0).shortNameKey().equals("third"), "missing translations");
        require(registry.forMode(" TEAMDEATHMATCH ").stream().map(TeamDefinition::name).toList()
                .equals(List.of("kortac", "specgru", "third")), "stable owner-first order");
        require(registry.forMode("cdptdm").size() == 2 && registry.forMode("solo").isEmpty(), "isolated modes");
        require(registry.forMode("fixed").size() == 2 && registry.forMode("other").size() == 1, "local names");
        require(catalog.findDefinition("cdptacticaltdm").orElseThrow().teams().get(2).teamName().equals("third"),
                "mode and team catalog must agree");
        require(registry.rules("cdptacticaltdm") == RULES && registry.rules("frontline") == TeamRules.DEFAULT, "rules");
        var counts = List.of(new TeamSnapshot("a", 0), new TeamSnapshot("third", 1));
        require(RULES.autoJoin(counts, id -> false, 1).orElseThrow().equals("third")
                && RULES.autoJoin(counts, id -> id.equals("third"), 1).isEmpty(), "auto join respects rules and capacity");
        require(TeamRules.DEFAULT.environmentalPoint("a", Set.of("a", "b")).orElseThrow().equals("b")
                && TeamRules.DEFAULT.environmentalPoint("a", Set.of("a", "b", "c")).isEmpty(), "no arbitrary opponent");
        require(TeamRules.highestScore(Map.of("a", 3, "b", 3, "c", 4)).equals("c")
                && TeamRules.highestScore(Map.of("a", 3, "b", 3, "c", 2)).isEmpty(), "multi-team tie");
        reject(teams -> teams.add("fixed", THIRD), "does not accept", addon, templates);
        reject(teams -> teams.add("frontline", RED), "Duplicate or reserved");
        reject(teams -> teams.add("frontline", THIRD), "Unknown team template");
        reject(teams -> teams.register(RED, new TeamDefinition(descriptor("red"), 4)), "Duplicate team template");
        reject(teams -> teams.register(THIRD, new TeamDefinition(descriptor("spectator"), 1)), "Invalid playable");
        reject(teams -> teams.add("solo", THIRD), "does not accept", addon, templates);
        reject(teams -> teams.rules("teamdeathmatch", RULES), "Duplicate team rules", addon, templates);
        System.out.println("PASS team registration, compatibility, isolation and rules");
    }

    private static TeamDescriptor descriptor(String name) {
        return new TeamDescriptor(name, "test." + name, "test." + name + ".short", 0xFF994499);
    }

    private static GameModeDefinition mode(String id, TeamPolicy policy, List<TeamDescriptor> teams) {
        boolean solo = policy == TeamPolicy.NONE;
        return new GameModeDefinition(id, List.of(), id, id, "", teams,
                solo ? ModeFamily.PVP_FREE_FOR_ALL : ModeFamily.PVP_TEAM, policy, JoinPolicy.MODE_DEFINED,
                LifecycleKind.MODE_DEFINED, solo ? ScoreboardKind.PLAYER_SCORE : ScoreboardKind.TEAM_SCORE, Set.of());
    }

    private static ModeModule module(String name, List<GameModeDefinition> modes, Consumer<TeamRegistry.Registrar> setup) {
        return new ModeModule() {
            public ResourceLocation id() { return ResourceLocation.tryBuild("aaa", name); }
            public List<GameModeDefinition> definitions() { return modes; }
            public void registerTeams(TeamRegistry.Registrar teams) { setup.accept(teams); }
        };
    }

    private static void reject(Consumer<TeamRegistry.Registrar> setup, String message, ModeModule... extra) {
        var modules = new java.util.ArrayList<>(List.of(extra));
        modules.add(TdmModeModule.INSTANCE);
        modules.add(module("conflict", List.of(), setup));
        try {
            ModeCatalog.create(modules);
            throw new AssertionError("Expected rejection: " + message);
        } catch (IllegalStateException expected) {
            if (!expected.getMessage().contains(message)) throw expected;
        }
    }

    private static void require(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
