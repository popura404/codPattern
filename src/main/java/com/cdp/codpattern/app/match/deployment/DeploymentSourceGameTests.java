package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.gametest.DeploymentClientGameTests;
import com.cdp.codpattern.network.map.DeploymentFrame;
import com.cdp.codpattern.network.map.DeploymentPayload;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentSourceGameTests {
    private DeploymentSourceGameTests() {}

    @GameTest(template = "empty", batch = "deployment_sources", timeoutTicks = 100)
    public static void catalogIsFilteredBeforeCounting(GameTestHelper helper) {
        ServerPlayer admin = MapToolGameTests.player(helper, true, new ArrayList<>());
        try {
            var request = MapAdminRequestPacket.list(UUID.randomUUID(), 1, 0, 0);
            helper.assertTrue(request.process(admin).code() == MapAdminResponsePacket.Code.DENIED,
                    "a random request UUID is not a server grant");
            var none = MapManagementService.listWithErrors(admin.server, mode -> false);
            helper.assertTrue(none.maps().isEmpty() && none.errors().isEmpty()
                    && MapManagementService.modes(admin.server, mode -> false).isEmpty(), "hidden providers leak no counts");
            admin.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(FPSMItemRegister.MAP_CREATOR_TOOL.get()));
            open(admin, ToolSource.LEGACY_CREATOR);
            var legacy = DeploymentSessionService.find(admin);
            var list = request.process(admin);
            helper.assertTrue(list.modes().size() == 2 && list.modes().stream()
                    .allMatch(m -> DeploymentSchema.find(m.id()).isPresent()), "legacy creator scope");
            helper.assertTrue(MapAdminRequestPacket.detail(request.session(), 2, RoomId.of("frontline", "hidden"))
                    .process(admin).code() == MapAdminResponsePacket.Code.DENIED, "deployment grant cannot read admin details");
            open(admin, ToolSource.KEY);
            var key = DeploymentSessionService.find(admin);
            helper.assertTrue(!DeploymentSources.allows(legacy, "frontline", Access.READ), "replaced grant expired");
            for (var entry : ModeModules.catalog().deploymentProviders().entrySet()) {
                var descriptor = entry.getValue().descriptor();
                for (var action : Access.values())
                    helper.assertTrue(DeploymentSources.allows(key, entry.getKey(), action)
                            == descriptor.unifiedAccess().contains(action), "shortcut elevated " + entry.getKey() + "/" + action);
            }
        } finally {
            logout(admin);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "deployment_sources", timeoutTicks = 100)
    public static void unifiedSourcesRequireOriginalStackAndNeverAcceptExtensionOpen(GameTestHelper helper) {
        int checks = 0;
        for (var source : java.util.List.of(ToolSource.KEY, ToolSource.MAIN_HAND, ToolSource.OFF_HAND)) {
            var admin = MapToolGameTests.player(helper, true, new ArrayList<>());
            var denied = MapToolGameTests.player(helper, false, new ArrayList<>());
            try {
                if (source.hand() != null) {
                    var stack = new ItemStack(FPSMItemRegister.MAP_DEPLOYMENT_TOOL.get());
                    denied.setItemInHand(source.hand(), stack.copy());
                    var other = source == ToolSource.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
                    admin.setItemInHand(other, stack);
                    open(admin, source);
                    helper.assertTrue(!DeploymentSessionService.editing(admin), "wrong hand authorized");
                    admin.setItemInHand(other, ItemStack.EMPTY);
                }
                open(denied, source);
                helper.assertTrue(!DeploymentSessionService.editing(denied), "non-admin grant");
                try (var client = new DeploymentClientGameTests(admin, source)) {
                    var s = DeploymentSessionService.find(admin);
                    var catalog = client.negotiate();
                    helper.assertTrue(catalog.size() >= 2 && catalog.containsKey("frontline")
                            && catalog.containsKey("teamdeathmatch"), "missing providers");
                    for (var entry : ModeModules.catalog().deploymentProviders().entrySet()) {
                        var descriptor = entry.getValue().descriptor();
                        for (var action : Access.values()) {
                            helper.assertTrue(DeploymentSources.allows(s, entry.getKey(), action)
                                    == descriptor.unifiedAccess().contains(action), "source elevated " + source + "/" + action);
                            checks++;
                        }
                    }
                    var previous = s.sequence;
                    var body = DeploymentPayload.pack(512, b -> {
                        b.writeResourceLocation(net.minecraft.resources.ResourceLocation.parse("deployment_fixture:practice_tool"));
                        b.writeEnum(InteractionHand.MAIN_HAND);
                    });
                    client.submit("open", UUID.randomUUID(), body);
                    client.submit("grant", UUID.randomUUID(), new byte[0]);
                    var unknown = DeploymentFrame.split(UUID.randomUUID(), UUID.randomUUID(), 99, "grant", body).get(0);
                    helper.assertTrue(!DeploymentGateway.mayDeliver(admin, unknown)
                            && s.sequence == previous && s == DeploymentSessionService.find(admin),
                            "obsolete action changed the grant, sequence or delivery");
                    if (source.hand() != null) {
                        var original = admin.getItemInHand(source.hand());
                        admin.setItemInHand(source.hand(), original.copy());
                        helper.assertTrue(DeploymentSessionService.find(admin) == null, "same ID replacement retained authority");
                        admin.setItemInHand(source.hand(), original);
                        helper.assertTrue(DeploymentSessionService.find(admin) == null, "restored stack revived grant");
                    } else {
                        admin.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(net.minecraft.world.item.Items.BLAZE_ROD));
                        helper.assertTrue(DeploymentSessionService.find(admin) == s, "keyboard bound to item");
                    }
                }
            } finally {
                logout(admin);
                logout(denied);
            }
        }
        helper.assertTrue(checks >= 24, "no source checks ran");
        System.out.println("PASS unified OPEN key/main/offhand, obsolete frames, replaced items " + checks);
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "deployment_sources", timeoutTicks = 100)
    public static void staleSessionsNeverRenewAGrant(GameTestHelper helper) {
        var actor = MapToolGameTests.player(helper, true, new ArrayList<>());
        try (var client = new DeploymentClientGameTests(actor, ToolSource.KEY)) {
            var first = DeploymentSessionService.find(actor);
            int tick = --first.touched;
            helper.assertTrue(client.session().equals(DeploymentSessionService.authorizedSession(actor)) && first.touched == tick,
                    "probe renewed or rejected an active grant");
            open(actor, ToolSource.KEY);
            var current = DeploymentSessionService.find(actor);
            helper.assertTrue(!current.grant.session().equals(client.session()), "old grant revived after replacement");
            long prior = DeploymentDiagnostics.inspect(actor.server).oldHandleSessions();
            for (int i = 0; i < 2; i++) try {
                client.negotiate();
                helper.fail("old grant still reads catalog");
            } catch (IllegalStateException expected) {
                helper.assertTrue("expired".equals(expected.getMessage()), "stale session response");
            }
            helper.assertTrue(DeploymentDiagnostics.inspect(actor.server).oldHandleSessions() == prior + 1,
                    "duplicate rejected sessions must be counted once per active grant");
            current.touched -= 36001;
            helper.assertTrue(DeploymentSessionService.authorizedSession(actor) == null, "timed-out session revived");
            var stats = DeploymentDiagnostics.inspect(actor.server);
            for (var reason : java.util.List.of(DeploymentDiagnostics.Reason.TIMEOUT, DeploymentDiagnostics.Reason.REPLACED))
                helper.assertTrue(stats.expired().getOrDefault(reason, 0L) > 0L, "missing invalidation category " + reason);
            DeploymentDiagnostics.failed(actor.server, "not-a-public-code-" + current.grant.session());
            helper.assertTrue("other".equals(DeploymentDiagnostics.inspect(actor.server).lastFailure()), "provider data leaked");
        } finally {
            logout(actor);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "deployment_sources", timeoutTicks = 100)
    public static void lostAuthorityAndLifecycleInvalidateOnlyOnce(GameTestHelper helper) {
        var allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
        var sent = new ArrayList<net.minecraft.network.protocol.Packet<?>>();
        var player = MapToolGameTests.player(helper, allowed::get, sent);
        try {
            for (var reason : java.util.List.of(DeploymentDiagnostics.Reason.PERMISSION,
                    DeploymentDiagnostics.Reason.DIMENSION, DeploymentDiagnostics.Reason.DISCONNECTED)) {
                open(player, ToolSource.KEY);
                var session = DeploymentSessionService.find(player);
                long before = DeploymentDiagnostics.inspect(player.server).expired().getOrDefault(reason, 0L);
                sent.clear();
                switch (reason) {
                    case PERMISSION -> allowed.set(false);
                    case DIMENSION -> DeploymentSessionService.dimension(new PlayerEvent.PlayerChangedDimensionEvent(
                            player, player.level().dimension(), net.minecraft.world.level.Level.NETHER));
                    case DISCONNECTED -> logout(player);
                    default -> throw new AssertionError(reason);
                }
                helper.assertTrue(DeploymentSessionService.authorizedSession(player) == null, "authority survived " + reason);
                allowed.set(true);
                helper.assertTrue(DeploymentSessionService.authorizedSession(player) == null, "authority revived " + reason);
                helper.assertTrue(DeploymentDiagnostics.inspect(player.server).expired().getOrDefault(reason, 0L) == before + 1,
                        "duplicate invalidation " + reason);
                helper.assertTrue(sent.isEmpty() == (reason == DeploymentDiagnostics.Reason.DISCONNECTED),
                        "notify only online owners " + reason);
            }
        } finally {
            logout(player);
        }
        helper.succeed();
    }

    private static void open(ServerPlayer admin, ToolSource source) {
        DeploymentSessionService.receive(admin, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                1, ToolKind.DEPLOYMENT, source, null));
    }

    private static void logout(ServerPlayer player) {
        DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
    }
}
