package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentSessionService.Session;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.phasetranscrystal.fpsmatch.common.item.MapCreatorToolModes;

/** The two built-in tools can only narrow a V1 grant. Management has its own catalog. */
final class DeploymentSources {
    private DeploymentSources() {}

    static boolean allows(Session session, String mode, Access action) {
        if (session == null || action == null || mode == null || mode.isBlank()
                || DeploymentSessionService.find(session.owner) != session) return false;
        var catalog = ModeModules.catalog();
        String canonical = catalog.canonicalize(mode);
        if (session.grant.kind() == ToolKind.MANAGEMENT) return action == Access.READ;
        var provider = catalog.deploymentProvider(canonical);
        if (provider.isEmpty()) return false;
        boolean general = provider.get().descriptor().unifiedAccess().contains(action);
        return switch (session.grant.source()) {
            case LEGACY_CREATOR -> general && catalog.deployment(canonical).isPresent()
                    && MapCreatorToolModes.supports(canonical);
            case LEGACY_SPAWN -> general && catalog.deployment(canonical).isPresent();
            case MAIN_HAND, OFF_HAND, KEY -> general;
        };
    }
}
