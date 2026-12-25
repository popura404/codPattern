package com.cdp.codpattern.verification;

import com.cdp.codpattern.app.match.ModeCatalog;
import com.cdp.codpattern.app.match.deployment.DeploymentAdapter;
import com.cdp.codpattern.app.match.deployment.DeploymentContributor;
import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.tdm.TdmModeModule;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Set;

final class DeploymentCatalogChecks {
    private DeploymentCatalogChecks() { }

    static void verify() {
        var frontline = DeploymentSchema.find("cdptdm").orElseThrow();
        var tactical = DeploymentSchema.find("cdptacticaltdm").orElseThrow();
        if (frontline.dynamic() || !frontline.create() || !frontline.resize()
                || !tactical.supports(SpawnPointKind.DYNAMIC_CANDIDATE, DeploymentSchema.Action.MERGE)
                || tactical.supports(SpawnPointKind.INITIAL, DeploymentSchema.Action.MERGE)
                || DeploymentSchema.find("unregistered").isPresent()) throw new AssertionError("deployment discovery");

        DeploymentAdapter adapter = (handle, schema) -> new DeploymentAdapter.Content(List.of(schema.mode()), List.of());
        var fixture = new DeploymentContributor("test:fixture", frontline, adapter);
        var catalog = catalog(fixture);
        var binding = catalog.deployment("CDPTDM").orElseThrow();
        if (!binding.adapter().read(null, binding.schema()).teams().equals(List.of("frontline"))
                || catalog.deployment("teamdeathmatch").isPresent()) throw new AssertionError("contributor dispatch");
        reject(fixture, fixture);
        reject(fixture, new DeploymentContributor("test:second", frontline, adapter));
        reject(new DeploymentContributor("test:missing", new DeploymentSchema("unknown", false, false, frontline.layers()), adapter));
        var layer = frontline.layers().get(0);
        var invalid = new DeploymentSchema.Layer(layer.kind(), layer.definition(), layer.pick(), layer.parameters(),
                Set.of(DeploymentSchema.Action.MERGE));
        reject(new DeploymentContributor("test:merge",
                new DeploymentSchema(frontline.mode(), false, false, List.of(invalid)), adapter));
    }

    private static ModeCatalog catalog(DeploymentContributor... contributions) {
        return ModeCatalog.create(List.of(new ModeModule() {
            public ResourceLocation id() { return ResourceLocation.fromNamespaceAndPath("test", "deployment"); }
            public List<GameModeDefinition> definitions() { return TdmModeModule.INSTANCE.definitions(); }
            public List<DeploymentContributor> deploymentContributors() { return List.of(contributions); }
        }));
    }

    private static void reject(DeploymentContributor... invalid) {
        try {
            catalog(invalid);
            throw new AssertionError("invalid deployment contribution accepted");
        } catch (IllegalStateException expected) {
            if (!expected.getMessage().contains("deployment")) throw expected;
        }
    }
}
