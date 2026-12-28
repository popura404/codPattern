package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.DeploymentAccess;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.deployment.api.DeploymentToolBinding;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.registries.ForgeRegistries;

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
                            == descriptor.keyboard().contains(action), "shortcut elevated " + entry.getKey() + "/" + action);
            }
        } finally {
            logout(admin);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "deployment_sources", timeoutTicks = 100)
    public static void boundToolsRequireOriginalItemAndTag(GameTestHelper helper) {
        var actor = MapToolGameTests.player(helper, true, new ArrayList<>());
        try {
            var unknown = ResourceLocation.fromNamespaceAndPath("codpattern", "unregistered");
            helper.assertTrue(DeploymentAccess.open(actor, unknown, InteractionHand.MAIN_HAND).isEmpty()
                    && !DeploymentSessionService.editing(actor), "unregistered item authorized");
        } finally {
            logout(actor);
        }
        // Run once per actual contributed binding, without a hard-coded addon dependency.
        ModeModules.catalog().deploymentProviders().forEach((mode, provider) -> {
            for (var binding : provider.descriptor().tools())
                for (var hand : binding.hands()) checkBinding(helper, mode, binding, hand);
        });
        helper.succeed();
    }

    private static void checkBinding(GameTestHelper helper, String mode, DeploymentToolBinding binding,
                                     InteractionHand hand) {
        var admin = MapToolGameTests.player(helper, true, new ArrayList<>());
        var denied = MapToolGameTests.player(helper, false, new ArrayList<>());
        var stack = new ItemStack(ForgeRegistries.ITEMS.getValue(binding.item()));
        stack.getOrCreateTag().putString("Owner", "original");
        admin.setItemInHand(hand, stack);
        denied.setItemInHand(hand, stack.copy());
        try {
            var other = hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            helper.assertTrue(DeploymentAccess.open(denied, binding.id(), hand).isEmpty()
                    && DeploymentAccess.open(admin, binding.id(), other).isEmpty(), "permission and hand");
            var handle = DeploymentAccess.open(admin, binding.id(), hand).orElseThrow();
            var available = DeploymentAccess.catalog(admin, handle);
            helper.assertTrue(available.size() == 1 && available.get(0).mode().equals(mode)
                    && available.get(0).access().equals(binding.access()), "dedicated action intersection");
            var page = MapAdminRequestPacket.list(UUID.randomUUID(), 1, 0, 0).process(admin);
            var expected = MapManagementService.listWithErrors(admin.server, mode::equals);
            helper.assertTrue(page.modes().size() == 1 && page.modes().get(0).id().equals(mode)
                    && page.maps().stream().allMatch(m -> m.roomId().gameType().equals(mode))
                    && page.total() == expected.maps().size() && page.errorCount() == expected.errors().size(),
                    "another mode leaked into the dedicated directory");
            var s = DeploymentSessionService.find(admin);
            DeploymentSessionService.receive(admin, new MapToolRequest(MapToolRequest.Action.READ, handle.session(), 2,
                    ToolKind.DEPLOYMENT, ToolSource.of(hand), RoomId.of("frontline", "probe")));
            helper.assertTrue(s.baseline == null && s.sequence == 0, "V1 read accepted a dedicated grant");
            helper.assertTrue(DeploymentAccess.isCurrent(admin, handle), "live binding probe");
            stack.getOrCreateTag().putString("Owner", "different");
            helper.assertTrue(DeploymentSessionService.find(admin) == null, "changed NBT retained grant");
            stack.getOrCreateTag().putString("Owner", "original");
            helper.assertTrue(DeploymentSessionService.find(admin) == null, "expired grant resurrected");
            var replacement = DeploymentAccess.open(admin, binding.id(), hand).orElseThrow();
            helper.assertTrue(!replacement.session().equals(handle.session()), "reused grant");
            admin.setItemInHand(hand, stack.copy());
            helper.assertTrue(!DeploymentSessionService.editing(admin), "different stack with same item and NBT");
            var counts = DeploymentDiagnostics.inspect(admin.server).expired();
            helper.assertTrue(counts.containsKey(DeploymentDiagnostics.Reason.TAG)
                    && counts.containsKey(DeploymentDiagnostics.Reason.ITEM), "binding invalidation diagnostics");
        } finally {
            logout(admin);
            logout(denied);
        }
    }

    @GameTest(template = "empty", batch = "deployment_sources", timeoutTicks = 100)
    public static void reasonAndCurrentHandleNeverRenewAGrant(GameTestHelper helper) {
        var actor = MapToolGameTests.player(helper, true, new ArrayList<>());
        try {
            open(actor, ToolSource.KEY);
            var first = DeploymentSessionService.find(actor);
            var handle = new DeploymentAccess.Handle(first.grant.session(), first.grant.world(), first.grant.dimension());
            int tick = --first.touched;
            helper.assertTrue(DeploymentAccess.isCurrent(actor, handle) && first.touched == tick,
                    "probe renewed or rejected an active grant");
            open(actor, ToolSource.KEY);
            var current = DeploymentSessionService.find(actor);
            helper.assertTrue(!DeploymentAccess.isCurrent(actor, handle), "old handle revived after replacement");
            long prior = DeploymentDiagnostics.inspect(actor.server).oldHandleSessions();
            for (int i = 0; i < 2; i++) try {
                DeploymentAccess.catalog(actor, handle);
                helper.fail("old handle still reads catalog");
            } catch (SecurityException expected) {
                helper.assertTrue("expired".equals(expected.getMessage()), "old API must preserve its exception contract");
            }
            helper.assertTrue(DeploymentDiagnostics.inspect(actor.server).oldHandleSessions() == prior + 1,
                    "duplicate rejected handles must be counted once per active grant");
            current.touched -= 36001;
            var now = new DeploymentAccess.Handle(current.grant.session(), current.grant.world(), current.grant.dimension());
            helper.assertTrue(!DeploymentAccess.isCurrent(actor, now), "timed-out handle revived");
            var stats = DeploymentDiagnostics.inspect(actor.server);
            for (var reason : java.util.List.of(DeploymentDiagnostics.Reason.TIMEOUT, DeploymentDiagnostics.Reason.REPLACED))
                helper.assertTrue(stats.expired().getOrDefault(reason, 0L) > 0L, "missing invalidation category " + reason);
            DeploymentDiagnostics.failed(actor.server, "not-a-public-code-" + now.session());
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
                var grant = session.grant;
                var token = new DeploymentAccess.Handle(grant.session(), grant.world(), grant.dimension());
                long before = DeploymentDiagnostics.inspect(player.server).expired().getOrDefault(reason, 0L);
                sent.clear();
                switch (reason) {
                    case PERMISSION -> allowed.set(false);
                    case DIMENSION -> DeploymentSessionService.dimension(new PlayerEvent.PlayerChangedDimensionEvent(
                            player, player.level().dimension(), net.minecraft.world.level.Level.NETHER));
                    case DISCONNECTED -> logout(player);
                    default -> throw new AssertionError(reason);
                }
                helper.assertTrue(!DeploymentAccess.isCurrent(player, token), "authority survived " + reason);
                allowed.set(true);
                helper.assertTrue(!DeploymentAccess.isCurrent(player, token), "authority revived " + reason);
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
