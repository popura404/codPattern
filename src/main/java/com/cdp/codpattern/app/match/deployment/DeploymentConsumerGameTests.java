package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.gametest.MapToolGameTests;
import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.*;
import com.cdp.codpattern.network.map.*;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.*;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.*;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentConsumerGameTests {
    private DeploymentConsumerGameTests() {}

    @GameTest(template = "empty", batch = "deployment_consumer", timeoutTicks = 200)
    public static void registeredToolCreatesAndReadsWithoutTeams(GameTestHelper h) {
        var catalog = ModeModules.catalog();
        for (var p : catalog.deploymentProviders().values()) {
            var d = p.descriptor();
            if (!d.create() || catalog.deployment(d.mode()).isPresent()) continue;
            for (var binding : d.tools()) if (binding.access().contains(Access.CREATE)) {
                exercise(h, d, binding);
                break;
            }
        }
        h.succeed();
    }

    private static void exercise(GameTestHelper h, DeploymentDescriptor descriptor, DeploymentToolBinding tool) {
        var level = h.getLevel();
        var player = MapToolGameTests.player(h, true, new ArrayList<>());
        var hand = tool.hands().iterator().next();
        player.setItemInHand(hand, new ItemStack(ForgeRegistries.ITEMS.getValue(tool.item())));
        var a = h.absolutePos(new BlockPos(0, 5, 0));
        var b = a.offset(4, 0, 4);
        var oldA = level.getBlockState(a);
        var oldB = level.getBlockState(b);
        var room = RoomId.of(descriptor.mode(), "训练-" + UUID.randomUUID().toString().substring(0, 7));
        var core = FPSMCore.getInstance();
        try {
            level.setBlock(a, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(b, Blocks.STONE.defaultBlockState(), 2);
            player.setPos(Vec3.atBottomCenterOf(a.above()));
            level.addNewPlayer(player);
            var down = new Vec3(0,-1,0);
            var create = new DeploymentCreation(room.gameType(), room.mapName(),
                    DeploymentPicking.trace(level, a.getCenter().add(0,2,0), down),
                    DeploymentPicking.trace(level, b.getCenter().add(0,2,0), down), a.getY(), a.getY() + 6);
            var token = DeploymentAccess.open(player, tool.id(), hand).orElseThrow();
            var id = UUID.randomUUID();
            var digest = DeploymentAccess.digest(create);
            h.assertTrue(DeploymentCommands.creation(DeploymentCommands.create(create)).equals(create), "creation body");
            var queued = DeploymentAccess.create(player, token, id, create);
            h.assertTrue("queued".equals(queued.error()) && !core.isRegistered(room.gameType(), room.mapName()),
                    "creation must wait for the shared queue " + queued);
            DeploymentSessionService.flushOne(player.server);
            var result = DeploymentAccess.creationStatus(player, token, room, id, digest);
            h.assertTrue(result.success() && result.room().equals(room), "creation failed " + result);
            var view = DeploymentAccess.read(player, token, room);
            h.assertTrue(view.revision().equals(result.revision()) && view.elements().isEmpty()
                    && DeploymentPayload.decode(DeploymentPayload.encode(view)).equals(view), "new baseline mismatch");
            var summary = MapManagementService.deploymentSummary(player.server, room, result.revision());
            h.assertTrue(!summary.counts().isEmpty() && summary.counts().stream().allMatch(c -> c.count() == 0)
                    && summary.equals(DeploymentSummaryWire.decode(DeploymentSummaryWire.encode(summary))),
                    "empty map summary " + summary);
            h.assertTrue(result.equals(DeploymentAccess.create(player, token, id, create)), "creation replay");
            DeploymentAccess.close(player, token);
            var renewed = DeploymentAccess.open(player, tool.id(), hand).orElseThrow();
            h.assertTrue(DeploymentAccess.creationStatus(player, renewed, room, id, digest).equals(result),
                    "reconnect must read durable creation result");
            DeploymentAccess.close(player, renewed);
            System.out.println("PASS external deployment factory, summary, status and replay " + room);
        } finally {
            DeploymentSessionService.logout(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(player));
            core.getMapByTypeWithName(room.gameType(), room.mapName()).ifPresent(map -> {
                core.unregisterMap(map);
                ((ModeMapMutationProvider) ModeMapPersistenceRegistry.find(room.gameType()).orElseThrow()).retire(map);
            });
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            level.setBlock(a, oldA, 2);
            level.setBlock(b, oldB, 2);
        }
    }
}
