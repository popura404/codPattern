package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentSessionService.Session;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.deployment.api.DeploymentToolBinding;
import com.phasetranscrystal.fpsmatch.common.item.MapCreatorToolModes;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Objects;
import java.util.UUID;

/** Resolve extension authority from the frozen server catalog and the actual held stack. */
final class DeploymentSources {
    private DeploymentSources() {}

    static Session open(ServerPlayer player, ResourceLocation binding, InteractionHand hand) {
        if (player == null || binding == null || hand == null || !player.server.isSameThread()
                || !player.isAlive() || !ToolAccessHelper.hasAdminAccess(player)
                || player.connection == null || !player.connection.connection.isConnected()) return null;
        for (var source : ModeModules.catalog().deploymentProviders().values()) {
            var descriptor = source.descriptor();
            for (var tool : descriptor.tools()) {
                if (!tool.id().equals(binding)) continue;
                if (!matches(tool, hand, player.getItemInHand(hand))) return null;
                var grant = new ToolGrant(UUID.randomUUID(), ToolKind.DEPLOYMENT, ToolSource.of(hand),
                        player.level().dimension().location().toString(), ToolWorldIdentity.get(player.server));
                var session = new Session(player, grant, descriptor.mode(), tool);
                DeploymentSessionService.install(session);
                return session;
            }
        }
        return null;
    }

    private static boolean matches(DeploymentToolBinding tool, InteractionHand hand, ItemStack stack) {
        return tool.hands().contains(hand) && !stack.isEmpty()
                && tool.item().equals(ForgeRegistries.ITEMS.getKey(stack.getItem()));
    }

    static boolean valid(Session session) {
        var player = session.owner;
        var grant = session.grant;
        if (session.binding == null) return DeploymentSessionService.authorized(player, grant.kind(), grant.source());
        return player.isAlive() && ToolAccessHelper.hasAdminAccess(player)
                && matches(session.binding, grant.source().hand(), session.openedStack)
                && Objects.equals(session.openedTag, session.openedStack.getTag());
    }

    static boolean allows(Session session, String mode, Access action) {
        if (session == null || action == null || mode == null || mode.isBlank()
                || DeploymentSessionService.find(session.owner) != session) return false;
        var catalog = ModeModules.catalog();
        String canonical = catalog.canonicalize(mode);
        // Keep non-deployable modes manageable. A keyboard grant cannot expose a dedicated-only mode.
        if (session.grant.kind() == ToolKind.MANAGEMENT)
            return action == Access.READ && (session.grant.source() != ToolSource.KEY
                    || catalog.deploymentProvider(canonical).map(p -> p.descriptor().keyboard().contains(Access.READ))
                    .orElse(true));
        if (session.binding != null)
            return canonical.equals(session.boundMode) && session.binding.access().contains(action);
        var provider = catalog.deploymentProvider(canonical);
        if (provider.isEmpty()) return false;
        boolean general = provider.get().descriptor().keyboard().contains(action);
        return switch (session.grant.source()) {
            case LEGACY_CREATOR -> general && catalog.deployment(canonical).isPresent()
                    && MapCreatorToolModes.supports(canonical);
            case LEGACY_SPAWN -> general && catalog.deployment(canonical).isPresent();
            // The universal item must not elevate a shortcut into a dedicated-only action.
            case MAIN_HAND, OFF_HAND, KEY -> general;
        };
    }
}
