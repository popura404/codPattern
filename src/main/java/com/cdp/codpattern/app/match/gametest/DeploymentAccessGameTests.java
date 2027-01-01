package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.deployment.DeploymentSessionService;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentAccessGameTests {
    private DeploymentAccessGameTests() { }

    @GameTest(template = "empty", batch = "deployment_access", timeoutTicks = 100)
    public static void staleManagementWindowCannotWrite(GameTestHelper helper) {
        var player = MapToolGameTests.managementAdmin(helper);
        var first = UUID.randomUUID();
        var old = MapAdminRequestPacket.rename(first, 2,
                com.cdp.codpattern.app.match.model.RoomId.of("frontline", "demo"), "rev", "changed");
        try {
            helper.assertTrue(DeploymentSessionService.permits(player, MapAdminRequestPacket.list(first, 1, 0, 0))
                    && DeploymentSessionService.permits(player, old), "management correlation not bound");
            DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                    1, ToolKind.MANAGEMENT, ToolSource.KEY, null));
            helper.assertTrue(!DeploymentSessionService.permits(player, old)
                    && DeploymentSessionService.permits(player, MapAdminRequestPacket.list(UUID.randomUUID(), 1, 0, 0))
                    && !DeploymentSessionService.permits(player, old), "old admin write survived replacement");
        } finally { MapToolGameTests.logout(player); }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "deployment_access", timeoutTicks = 100)
    public static void sessionsRecheckPermissionHandAndTool(GameTestHelper helper) {
        var admin = MapToolGameTests.player(helper, true, new ArrayList<>());
        var denied = MapToolGameTests.player(helper, false, new ArrayList<>());
        var list = MapAdminRequestPacket.Operation.LIST;
        var rename = MapAdminRequestPacket.Operation.RENAME;
        helper.assertTrue(!DeploymentSessionService.permits(admin, list), "permission alone cannot replace a grant");
        for (var kind : ToolKind.values()) {
            helper.assertTrue(DeploymentSessionService.authorized(admin, kind, ToolSource.KEY)
                            && !DeploymentSessionService.authorized(denied, kind, ToolSource.KEY),
                    "empty-hand shortcut must require OP2");
            for (var hand : InteractionHand.values()) {
                var source = ToolSource.of(hand);
                var otherHand = hand == InteractionHand.MAIN_HAND ? ToolSource.OFF_HAND : ToolSource.MAIN_HAND;
                boolean management = kind == ToolKind.MANAGEMENT;
                var opposite = management ? ToolKind.DEPLOYMENT : ToolKind.MANAGEMENT;
                var stack = new ItemStack(management ? FPSMItemRegister.MAP_MANAGEMENT_TOOL.get()
                        : FPSMItemRegister.MAP_DEPLOYMENT_TOOL.get());
                admin.setItemInHand(hand, stack);
                denied.setItemInHand(hand, stack.copy());
                try {
                    helper.assertTrue(DeploymentSessionService.authorized(admin, kind, source)
                                    && !DeploymentSessionService.authorized(admin, opposite, source)
                                    && !DeploymentSessionService.authorized(admin, kind, otherHand)
                                    && !DeploymentSessionService.authorized(denied, kind, source),
                            "tool, hand and permission must match simultaneously");
                    var open = new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(), 1, kind, source, null);
                    DeploymentSessionService.receive(denied, open);
                    DeploymentSessionService.receive(admin, open);
                    helper.assertTrue(!DeploymentSessionService.permits(denied, list)
                                    && DeploymentSessionService.permits(admin, list)
                                    && DeploymentSessionService.permits(admin, rename) == management
                                    && DeploymentSessionService.permits(admin, MapAdminRequestPacket.clearEndPoint(
                                            DeploymentSessionService.authorizedSession(admin), 7,
                                            com.cdp.codpattern.app.match.model.RoomId.of("frontline", "demo"), "old")) == management,
                            "a deployment session can read the catalog but cannot perform management writes");
                    admin.setItemInHand(hand, ItemStack.EMPTY);
                    helper.assertTrue(!DeploymentSessionService.permits(admin, list), "hand change must stop access immediately");
                } finally {
                    admin.setItemInHand(hand, ItemStack.EMPTY);
                    denied.setItemInHand(hand, ItemStack.EMPTY);
                    DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(admin));
                    DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(denied));
                }
            }
        }
        try {
            DeploymentSessionService.receive(admin, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                    1, ToolKind.DEPLOYMENT, ToolSource.KEY, null));
            helper.assertTrue(DeploymentSessionService.permits(admin, list), "key grants work without a held item");
            admin.setHealth(0);
            helper.assertTrue(!DeploymentSessionService.authorized(admin, ToolKind.DEPLOYMENT, ToolSource.KEY)
                    && !DeploymentSessionService.permits(admin, list), "death must invalidate shortcut access");
        } finally {
            DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(admin));
        }
        helper.succeed();
    }
}
