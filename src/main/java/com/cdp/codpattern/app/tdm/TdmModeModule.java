package com.cdp.codpattern.app.tdm;

import com.cdp.codpattern.app.match.deployment.DeploymentContributor;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.app.tdm.model.TdmGameModeDefinitions;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** Built-in Frontline and Team Deathmatch module. */
public final class TdmModeModule implements ModeModule {
    public static final TdmModeModule INSTANCE = new TdmModeModule();
    private static final ResourceLocation ID = new ResourceLocation("codpattern", "team_modes");
    private TdmModeModule() {
    }

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public List<GameModeDefinition> definitions() {
        return TdmGameModeDefinitions.definitions();
    }

    @Override
    public void registerTeams(TeamRegistry.Registrar teams) {
        TdmGameModeDefinitions.registerTeams(teams);
    }

    @Override
    public List<DeploymentContributor> deploymentContributors() {
        return definitions().stream().map(TdmDeploymentAdapter::contribute).toList();
    }
}
