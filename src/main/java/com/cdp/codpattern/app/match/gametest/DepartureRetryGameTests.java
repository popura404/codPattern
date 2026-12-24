package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DepartureRetryGameTests {
    @GameTest(template = "empty", batch = "departure_retry")
    public static void retryLeavesNewItemsAndReentryClearsAgain(GameTestHelper helper) throws Exception {
        var player = MapDeletionGameTests.player(helper);
        var service = RoomTerminationService.get(player.server);
        var map = new CodTdmMap(helper.getLevel(), "leave-" + UUID.randomUUID(),
                new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8))) {
            int clears;
            @Override public void clearPlayerInventory(ServerPlayer member) {
                clears++;
                super.clearPlayerInventory(member);
            }
        };
        var room = RoomTerminationService.id(map);
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        UUID modifier = UUID.randomUUID();
        MapDeletionGameTests.online(player, true);
        FPSMCore.getInstance().registerMap(map.getGameType(), map);
        try {
            map.join(player);
            var generation = service.generation(room);
            service.registerRoundInventory(player);
            player.getInventory().setItem(0, new ItemStack(Items.STICK));
            // An unrelated pending step keeps the source membership after inventory has committed.
            service.registerAttribute(player, "minecraft:generic.movement_speed",
                    new AttributeModifier(modifier, "expected", 1, AttributeModifier.Operation.ADDITION));
            speed.addTransientModifier(new AttributeModifier(modifier, "conflict", 2, AttributeModifier.Operation.ADDITION));
            var origin = service.transferReturnTarget(room, player.getUUID());
            try {
                service.withTransferReturnTarget(player, origin, () -> { map.leave(player); return true; });
                throw new AssertionError("conflicting attribute did not block departure");
            } catch (IllegalStateException expected) {
                helper.assertTrue(expected.getMessage().contains("Attribute ownership conflict") && map.clears == 1
                        && map.hasRegisteredMember(player) && service.playerPending(player.getUUID())
                        && player.getInventory().isEmpty(), "the first leave cleared and retained the pending seat");
            }
            speed.removeModifier(modifier);
            player.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
            service.withTransferReturnTarget(player, origin, () -> { map.leave(player); return true; });
            helper.assertTrue(map.clears == 1 && !map.hasRegisteredMember(player) && !service.playerPending(player.getUUID())
                    && player.getInventory().getItem(0).is(Items.DIAMOND), "retry repeated the outer inventory clear");
            map.join(player);
            helper.assertTrue(generation.equals(service.generation(room)), "same-generation readmission");
            map.leave(player);
            helper.assertTrue(map.clears == 2 && player.getInventory().isEmpty(), "first ordinary leave still clears");
        } finally {
            speed.removeModifier(modifier);
            if (map.hasRegisteredMember(player)) map.leave(player);
            map.resetGame();
            MapDeletionGameTests.online(player, false);
            FPSMCore.getInstance().unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
        }
        helper.succeed();
    }
}
