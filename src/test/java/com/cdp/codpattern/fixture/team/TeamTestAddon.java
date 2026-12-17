package com.cdp.codpattern.fixture.team;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.match.model.JoinPolicy;
import com.cdp.codpattern.app.match.model.LifecycleKind;
import com.cdp.codpattern.app.match.model.ModeFamily;
import com.cdp.codpattern.app.match.model.ScoreboardKind;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.model.TeamPolicy;
import com.cdp.codpattern.app.match.team.TeamDefinition;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.app.match.team.TeamRules;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.Set;

/** Separate Forge fixture for TDM extensions and unteamed admission. */
@Mod(TeamTestAddon.MOD_ID)
public final class TeamTestAddon implements ModeModule {
    static final String MOD_ID = "team_fixture";
    static final String AMBER = "amber";
    static final String FFA = "team_fixture_ffa";

    public TeamTestAddon() {
        ModeModules.contribute(this);
    }

    @Override public ResourceLocation id() {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, "module");
    }

    @Override public List<GameModeDefinition> definitions() {
        return List.of(new GameModeDefinition(FFA, List.of(), "mode.team_fixture.ffa", "mode.team_fixture.ffa", "",
                List.of(), ModeFamily.PVP_FREE_FOR_ALL, TeamPolicy.NONE, JoinPolicy.MODE_DEFINED,
                LifecycleKind.MODE_DEFINED, ScoreboardKind.PLAYER_SCORE, Set.of()));
    }

    @Override public void registerTeams(TeamRegistry.Registrar teams) {
        var id = ResourceLocation.fromNamespaceAndPath(MOD_ID, AMBER);
        var amber = new TeamDescriptor(AMBER, "team.team_fixture.amber", "team.team_fixture.amber.short", 0xFFF7BC55);
        teams.register(id, new TeamDefinition(amber, 4));
        teams.add(BuiltInGameModes.TEAM_DEATHMATCH, id);
        teams.rules(BuiltInGameModes.TEAM_DEATHMATCH, new TeamRules() {
            @Override public int killPoints(String killerTeam, String victimTeam) {
                return 3;
            }
        });
    }
}
