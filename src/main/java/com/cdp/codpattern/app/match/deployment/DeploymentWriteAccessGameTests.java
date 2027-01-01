package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Entry;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Layer;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.cdp.codpattern.network.map.LegacyToolBinding;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import com.phasetranscrystal.fpsmatch.common.item.SpawnPointTool;
import com.phasetranscrystal.fpsmatch.common.service.MapCreationService;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.INITIAL;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentWriteAccessGameTests {
    private static void submit(ServerPlayer player, UUID token, UUID op, long seq, Object payload,
                               Supplier<DeploymentResult> action) {
        DeploymentWrites.enqueue(player, token, op, seq, payload, () -> "", action, null);
    }

    @GameTest(template = "empty", batch = "deployment_sessions", timeoutTicks = 100)
    public static void legacyBindingChecksSessionHandAndIdentity(GameTestHelper helper) {
        var player = MapToolGameTests.player(helper, true, new ArrayList<>());
        var source = ToolSource.LEGACY_SPAWN;
        var stack = new ItemStack(FPSMItemRegister.SPAWN_POINT_TOOL.get());
        stack.getOrCreateTag().putString("Extension", "keep");
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        helper.assertTrue(DeploymentSessionService.authorized(player, ToolKind.DEPLOYMENT, source)
                && !DeploymentSessionService.authorized(player, ToolKind.DEPLOYMENT, ToolSource.LEGACY_CREATOR)
                && !DeploymentSessionService.authorized(player, ToolKind.MANAGEMENT, source)
                && !DeploymentSessionService.authorized(player, ToolKind.DEPLOYMENT, ToolSource.MAIN_HAND), "exact tool");
        String name = "binding-" + UUID.randomUUID().toString().substring(0, 7);
        var result = MapCreationService.instance().createMap(player, "frontline", name, BlockPos.ZERO, new BlockPos(8, 8, 8));
        helper.assertTrue(result.success(), "binding map");
        var room = RoomId.of("frontline", name);
        try {
            DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                    1, ToolKind.DEPLOYMENT, source, null));
            var session = DeploymentSessionService.find(player);
            var token = session.grant.session();
            DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.READ, token, 2,
                    ToolKind.DEPLOYMENT, source, room));
            var base = session.baseline;
            String team = base.teams().get(0);
            DeploymentSessionService.bind(player, new LegacyToolBinding(token, 3, room, "stale", team, INITIAL));
            DeploymentSessionService.bind(player, new LegacyToolBinding(token, 4, room, base.revision(), "missing", INITIAL));
            helper.assertTrue(SpawnPointTool.getSelectedMap(stack).isEmpty(), "no fallback binding");
            DeploymentSessionService.bind(player, new LegacyToolBinding(token, 5, room, base.revision(), team, INITIAL));
            helper.assertTrue(SpawnPointTool.getSelectedMap(stack).equals(name) && SpawnPointTool.getSelectedTeam(stack).equals(team)
                    && stack.getTag().getString("Extension").equals("keep")
                    && DeploymentSnapshot.capture(player.server, room).equals(base), "bind only the old tool");
            var replacement = stack.copy();
            SpawnPointTool.setSelectedMap(replacement, "Different");
            player.setItemInHand(InteractionHand.MAIN_HAND, replacement);
            DeploymentSessionService.bind(player, new LegacyToolBinding(token, 6, room, base.revision(), team, INITIAL));
            helper.assertTrue(DeploymentSessionService.find(player) == null
                    && SpawnPointTool.getSelectedMap(replacement).equals("Different"),
                    "a different stack of the same tool cannot inherit a pending binding");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.setItemInHand(InteractionHand.OFF_HAND, stack);
            helper.assertTrue(!DeploymentSessionService.authorized(player, ToolKind.DEPLOYMENT, source)
                    && DeploymentSessionService.find(player) == null, "legacy tool requires main hand");
        } finally {
            DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
            FPSMCore.getInstance().unregisterMap(result.map());
            result.map().getMapTeams().retireCreatedScoreboardTeams();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "deployment_sessions", timeoutTicks = 100)
    public static void replayIdentityAndLogout(GameTestHelper helper) {
        var first = MapToolGameTests.player(helper, true, new ArrayList<>());
        var second = MapToolGameTests.player(helper, true, new ArrayList<>());
        var calls = new AtomicInteger();
        var room = RoomId.of("frontline", "Session");
        Supplier<DeploymentResult> operation = () -> new DeploymentResult(room, "r" + calls.incrementAndGet(), "");
        try {
            var grant = open(first);
            var other = open(second);
            var id = UUID.randomUUID();
            submit(first, grant, id, 2, "request", operation);
            submit(first, grant, id, 2, "request", operation);
            submit(first, grant, id, 3, "tampered", operation);
            submit(second, grant, id, 3, "request", operation);
            submit(second, other, id, 2, "request", operation);
            helper.assertTrue(calls.get() == 0, "writes must wait until the server tick");
            DeploymentSessionService.flushOne(first.server);
            helper.assertTrue(calls.get() == 1 && DeploymentSessionService.find(first).sequence == 2,
                    "one authorized write per tick in arrival order");
            submit(first, grant, id, 2, "request", operation);
            submit(first, grant, UUID.randomUUID(), 2, "stale", operation);
            DeploymentSessionService.flushOne(first.server);
            helper.assertTrue(calls.get() == 2, "second session was starved");
            submit(first, grant, UUID.randomUUID(), 4, "another", operation);
            submit(second, other, UUID.randomUUID(), 5, "logout", operation);
            first.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(second));
            DeploymentSessionService.flushOne(first.server);
            DeploymentSessionService.flushOne(first.server);
            submit(second, other, UUID.randomUUID(), 3, "late", operation);
            helper.assertTrue(calls.get() == 2, "hand and connection binding or session isolation failed");
            String dim = first.level().dimension().location().toString();
            var baseline = new DeploymentSnapshot(room, "1", dim, BlockPos.ZERO, new BlockPos(10, 20, 10),
                    List.of("kortac"), List.of(), "", false);
            var forged = new Point(-1, "kortac", INITIAL, dim, new BlockPos(2, 3, 4), 0, 0);
            var patch = new DeploymentChangeSet(room, "1", List.of(new Layer("kortac", INITIAL,
                    List.of(new Entry(forged, null)))));
            helper.assertTrue(DeploymentValidation.check(first, baseline, patch).equals("miss"),
                    "coordinates must not substitute for a world hit");
        } finally {
            DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(first));
            DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(second));
        }
        helper.succeed();
    }

    private static UUID open(ServerPlayer player) {
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(FPSMItemRegister.MAP_DEPLOYMENT_TOOL.get()));
        DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                1, ToolKind.DEPLOYMENT, ToolSource.MAIN_HAND, null));
        return DeploymentSessionService.find(player).grant.session();
    }
}
