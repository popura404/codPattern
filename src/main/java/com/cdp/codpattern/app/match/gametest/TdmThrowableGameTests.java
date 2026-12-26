package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.compat.fpsmatch.map.CodTacticalTdmMap;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.compat.lrtactical.LrTacticalGatewayProvider;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.core.throwable.ThrowableInventoryState;
import com.cdp.codpattern.core.throwable.ThrowableStopReason;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** Opt-in namespace. Run with the optional LR Tactical mod in an isolated GameTest world. */
@GameTestHolder("codpattern_throwables")
@PrefixGameTestTemplate(false)
public final class TdmThrowableGameTests {
    private TdmThrowableGameTests() {}

    @GameTest(template = "empty", batch = "tdm_throwables")
    public static void cancelAndThrowInBothModes(GameTestHelper helper) throws Exception {
        var lr = LrTacticalGatewayProvider.gateway();
        helper.assertTrue(lr.isLoaded(), "Enable LR Tactical for the throwable GameTest");
        var smoke = lr.fillThrowableCategory().stream()
                .filter(s -> lr.isThrowableStack(s) && s.getDescriptionId().contains("smoke")).findFirst().orElseThrow();
        smoke.setCount(1);
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(1, 2, 1));
        var area = new AreaData(origin.offset(-2, -2, -2), origin.offset(3, 3, 3));
        for (boolean tactical : new boolean[]{false, true}) {
            var name = "throw-" + UUID.randomUUID().toString().substring(0, 8);
            var map = tactical ? new CodTacticalTdmMap(level, name, area) : new CodTdmMap(level, name, area);
            var point = new SpawnPointData(level.dimension(), origin, 0, 0);
            var team = map.getMapTeams().getTeams().get(0);
            team.addSpawnPointData(point);
            map.setMatchEndTeleportPoint(point);
            var player = MapDeletionGameTests.player(helper);
            var box = player.getBoundingBox().inflate(3);
            java.util.function.Predicate<Entity> projectile = entity -> LrTacticalGatewayProvider.MOD_ID.equals(
                    BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace());
            helper.assertTrue(level.getEntitiesOfClass(Entity.class, box, projectile).isEmpty(), "occupied test space");
            FPSMCore.getInstance().registerMap(map.getGameType(), map);
            try {
                MapDeletionGameTests.online(player, true);
                map.join(team.name, player);
                map.startGame();
                int opening = MatchOpeningTiming.beforeTeleportTicks() + MatchOpeningTiming.afterTeleportTicks();
                for (int tick = 0; tick < opening; tick++) map.tick();
                helper.assertTrue(map.readPort().isPlayingPhase(), "expected live match");
                var original = new ItemStack(Items.STICK, 3);
                player.setItemInHand(InteractionHand.MAIN_HAND, original.copy());
                ThrowableInventoryService.seedThrowableSlot(player, 0, smoke);
                var state = ThrowableInventoryService.getState(player).orElseThrow();
                for (boolean cancel : new boolean[]{true, false}) {
                    helper.assertTrue(ThrowableInventoryService.startThrowableUse(player, 0)
                                    && state.getActiveSlot() == 0 && state.getContainer().getItem(0).isEmpty()
                                    && ItemStack.matches(smoke, player.getMainHandItem()),
                            "temporary hotbar ownership");
                    player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND);
                    helper.assertTrue(player.isUsingItem(), "item activation");
                    if (!cancel) {
                        int ticks = lr.getPrepareTicks(smoke) + 1;
                        helper.assertTrue(ticks > 0 && ticks < 200, "unexpected preparation time");
                        for (int tick = 0; tick < ticks; tick++) {
                            player.doTick();
                            ThrowableInventoryService.serverTick(player);
                        }
                    }
                    var reason = cancel ? ThrowableStopReason.SCROLL_CANCEL : ThrowableStopReason.KEY_UP;
                    ThrowableInventoryService.stopThrowableUse(player, reason);
                    ThrowableInventoryService.stopThrowableUse(player, reason);
                    helper.assertTrue(ItemStack.matches(player.getMainHandItem(), original)
                            && state.getActiveSlot() == ThrowableInventoryState.ACTIVE_SLOT_NONE
                            && (cancel ? ItemStack.matches(smoke, state.getContainer().getItem(0))
                                      : state.getContainer().getItem(0).isEmpty()), "throwable or original item duplicated");
                    int count = level.getEntitiesOfClass(Entity.class, box, projectile).size();
                    helper.assertTrue(count == (cancel ? 0 : 1), "unexpected smoke projectile count " + count);
                }
                System.out.println("PASS T15 " + map.getGameType() + " smoke item cancel, throw, repeated release and hotbar");
            } finally {
                // The new projectile never ticks or affects other test batches.
                level.getEntitiesOfClass(Entity.class, box, projectile).forEach(Entity::discard);
                ThrowableInventoryService.clearRuntime(player);
                map.resetGame();
                if (map.hasRegisteredMember(player)) map.leave(player);
                MapDeletionGameTests.online(player, false);
                FPSMCore.getInstance().unregisterMap(map);
                map.getMapTeams().retireCreatedScoreboardTeams();
            }
        }
        helper.succeed();
    }
}
