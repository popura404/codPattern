package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Entry;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Layer;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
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
            DeploymentWrites.submit(first, grant, id, 2, "request", operation);
            DeploymentWrites.submit(first, grant, id, 2, "request", operation);
            DeploymentWrites.submit(first, grant, id, 3, "tampered", operation);
            DeploymentWrites.submit(first, grant, UUID.randomUUID(), 2, "stale", operation);
            DeploymentWrites.submit(second, grant, id, 3, "request", operation);
            helper.assertTrue(calls.get() == 1, "replayed or impersonated write executed");
            DeploymentWrites.submit(second, other, id, 2, "request", operation);
            first.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            DeploymentWrites.submit(first, grant, UUID.randomUUID(), 4, "another", operation);
            DeploymentSessionService.logout(new PlayerEvent.PlayerLoggedOutEvent(second));
            DeploymentWrites.submit(second, other, UUID.randomUUID(), 3, "late", operation);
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
