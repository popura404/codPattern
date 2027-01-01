package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentAction;
import com.cdp.codpattern.app.match.deployment.api.DeploymentAction.Scope;
import com.cdp.codpattern.app.match.deployment.api.DeploymentContentPolicy;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.model.RoomId;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import dev.cdp.fixture.DeploymentFixture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/** Additional practice rules. The host checks the session, selected room, revision and element. */
enum PracticeContent implements DeploymentContentPolicy {
    INSTANCE;

    static final String PREFIX = "deployment.deployment_fixture.practice.content.";
    static final List<DeploymentAction> ACTIONS = List.of(
            action("map_notes", Scope.MAP, Access.SAVE, "", false),
            action("global_notes", Scope.GLOBAL, Access.SAVE, "", false),
            action("gate_notes", Scope.ELEMENT, Access.SAVE, "checkpoint", false),
            action("pick", Scope.MAP, Access.SAVE, "", true),
            action("inspect", Scope.MAP, Access.READ, "", false));

    private static DeploymentAction action(String path, Scope scope, Access access, String layer, boolean picking) {
        return new DeploymentAction(ResourceLocation.fromNamespaceAndPath(DeploymentFixture.MOD_ID, path),
                PREFIX + path, scope, access, layer, picking);
    }

    @Override public boolean allows(ServerPlayer player, DeploymentAction action, RoomId target, boolean write) {
        return ToolAccessHelper.hasAdminAccess(player) && supports(action, target, write);
    }

    static boolean supports(DeploymentAction action, RoomId target, boolean write) {
        if (action == null || !ACTIONS.contains(action) || write && action.access() != Access.SAVE) return false;
        // The global page has no selected room. A separate check is required for each room it references.
        return target == null ? action.scope() == Scope.GLOBAL : PracticeModule.MODE.equals(target.gameType());
    }
}
