package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.runtime.player.PlayerStateRuleService;
import com.cdp.codpattern.app.match.runtime.player.PlayerStateRules;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.app.tdm.service.CombatRegenService;
import com.cdp.codpattern.app.tdm.service.RoomFoodLockService;
import com.cdp.codpattern.compat.fpsmatch.map.CodTdmMap;
import com.cdp.codpattern.event.RoomFoodLockEventHandler;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.cdp.codpattern.app.match.gametest.MapDeletionGameTests.online;
import static com.cdp.codpattern.app.match.gametest.MapDeletionGameTests.player;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class PlayerStateRuleGameTests {
    private static CodTdmMap room(GameTestHelper helper, String name) {
        var map = new CodTdmMap(helper.getLevel(), name, new AreaData(BlockPos.ZERO, new BlockPos(8, 8, 8)));
        FPSMCore.getInstance().registerMap(map.getGameType(), map);
        return map;
    }

    private static void close(CodTdmMap map, ServerPlayer... players) {
        for (var player : players) if (map.hasRegisteredMember(player)) map.leave(player);
        map.resetGame();
        FPSMCore.getInstance().unregisterMap(map);
        map.getMapTeams().retireCreatedScoreboardTeams();
    }

    private static void tick(ServerPlayer player) {
        RoomFoodLockEventHandler.onPlayerTick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
    }

    private static void rejected(Runnable operation) {
        try { operation.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid state rule or stale room was accepted");
    }

    @GameTest(template = "empty", batch = "player_state_rules")
    public static void explicitUnlockAndZeroDifferFromInheritance(GameTestHelper helper) throws Exception {
        var member = player(helper);
        var viewer = player(helper);
        var rules = PlayerStateRuleService.get(member.server);
        var first = room(helper, "food-" + UUID.randomUUID());
        var second = room(helper, "food-" + UUID.randomUUID());
        online(member, true);
        online(viewer, true);
        try {
            var food = member.getFoodData();
            food.setFoodLevel(7);
            food.setSaturation(2);
            food.setExhaustion(3);
            tick(member);
            helper.assertTrue(rules.effective(member).isEmpty() && food.getFoodLevel() == 7
                    && food.getSaturationLevel() == 2 && food.getExhaustionLevel() == 3
                    && !RoomFoodLockService.shouldBlockHeal(member), "outside players retain vanilla state");
            first.join(member);
            second.joinSpec(viewer);
            tick(member);
            helper.assertTrue(food.getFoodLevel() == 20 && food.getSaturationLevel() == 0
                    && food.getExhaustionLevel() == 0 && RoomFoodLockService.shouldBlockHeal(viewer),
                    "default values and independent spectator healing");
            rules.setMode(first.getGameType(), PlayerStateRules.inherit().lockFood(16).lockSaturation(3));
            rules.setRoom(first, PlayerStateRules.inherit().unlockFood().blockHealing(false));
            food.setFoodLevel(8);
            tick(member);
            tick(viewer);
            helper.assertTrue(food.getFoodLevel() == 8 && food.getSaturationLevel() == 3
                    && !RoomFoodLockService.shouldBlockHeal(member) && viewer.getFoodData().getFoodLevel() == 16
                    && RoomFoodLockService.shouldBlockHeal(viewer), "room override isolated from another room");
            rules.setPlayer(first, member, PlayerStateRules.inherit().lockFood(0).unlockSaturation()
                    .lockExhaustion(1.5f).blockHealing(true));
            food.setSaturation(2);
            tick(member);
            helper.assertTrue(food.getFoodLevel() == 0 && food.getSaturationLevel() == 2
                    && food.getExhaustionLevel() == 1.5f && RoomFoodLockService.shouldBlockHeal(member),
                    "player overrides apply explicit zero and unlock independently");
            rejected(() -> PlayerStateRules.inherit().lockFood(-1));
            rejected(() -> PlayerStateRules.inherit().lockFood(21));
            rejected(() -> PlayerStateRules.inherit().lockSaturation(Float.NaN));
            rejected(() -> PlayerStateRules.inherit().lockExhaustion(Float.POSITIVE_INFINITY));
            rejected(() -> rules.setPlayer(second, member, PlayerStateRules.defaults()));
            rules.clearPlayer(first, member);
            food.setFoodLevel(9);
            tick(member);
            helper.assertTrue(food.getFoodLevel() == 9 && food.getSaturationLevel() == 3
                    && food.getExhaustionLevel() == 0 && !RoomFoodLockService.shouldBlockHeal(member), "restore room");
            rules.clearRoom(first);
            tick(member);
            helper.assertTrue(food.getFoodLevel() == 16 && RoomFoodLockService.shouldBlockHeal(member), "restore mode");
            rules.clearMode(first.getGameType());
            for (int i = 0; i < 2; i++) {
                food.setFoodLevel(3);
                food.setExhaustion(2);
                tick(member);
                helper.assertTrue(food.getFoodLevel() == 20 && food.getSaturationLevel() == 0
                        && food.getExhaustionLevel() == 0, "continued correction after real consumption");
            }
            helper.succeed();
        } finally {
            rules.clearMode(first.getGameType());
            close(first, member);
            close(second, viewer);
            online(member, false);
            online(viewer, false);
        }
    }

    @GameTest(template = "empty", batch = "player_state_rules")
    public static void nestedCustomHealingRestoresScopeEvenOnThrow(GameTestHelper helper) throws Exception {
        var member = player(helper);
        var other = player(helper);
        var map = room(helper, "heal-" + UUID.randomUUID());
        online(member, true);
        online(other, true);
        try {
            map.join(member);
            map.joinSpec(other);
            var ordinary = new LivingHealEvent(member, 2);
            RoomFoodLockEventHandler.onLivingHeal(ordinary);
            helper.assertTrue(ordinary.isCanceled(), "ordinary healing is intercepted");
            var marker = new RuntimeException("injected nested heal failure");
            try {
                RoomFoodLockService.allowCustomHeal(member, () -> {
                    try {
                        RoomFoodLockService.allowCustomHeal(member, () -> {
                            helper.assertTrue(!RoomFoodLockService.shouldBlockHeal(member)
                                    && RoomFoodLockService.shouldBlockHeal(other), "permission is player-specific");
                            throw marker;
                        });
                        throw new AssertionError("inner exception swallowed");
                    } catch (RuntimeException expected) {
                        if (expected != marker) throw expected;
                    }
                    helper.assertFalse(RoomFoodLockService.shouldBlockHeal(member), "outer permission survived");
                    throw marker;
                });
                throw new AssertionError("outer exception swallowed");
            } catch (RuntimeException expected) {
                if (expected != marker) throw expected;
            }
            helper.assertTrue(RoomFoodLockService.shouldBlockHeal(member), "exception closes custom permission");
            var cooldowns = new HashMap<UUID, Integer>();
            member.setHealth(10);
            CombatRegenService.onPlayerDamaged(cooldowns, member, 2, 5);
            CombatRegenService.tick(cooldowns, List.of(member), Set.of(), true, 5);
            helper.assertTrue(member.getHealth() == 10, "damage cooldown");
            CombatRegenService.tick(cooldowns, List.of(member), Set.of(), true, 5);
            helper.assertTrue(member.getHealth() == 10.25f && RoomFoodLockService.shouldBlockHeal(member),
                    "one combat heal at 5 HP per second, then ordinary healing is blocked again");
            helper.succeed();
        } finally {
            close(map, member, other);
            online(member, false);
            online(other, false);
        }
    }

    @GameTest(template = "empty", batch = "player_state_rules")
    public static void rulesFollowMembershipAndAttempt(GameTestHelper helper) throws Exception {
        var member = player(helper);
        var service = PlayerStateRuleService.get(member.server);
        var recovery = RoomTerminationService.get(member.server);
        var first = room(helper, "lifetime-" + UUID.randomUUID());
        var second = room(helper, "lifetime-" + UUID.randomUUID());
        var override = PlayerStateRules.inherit().lockFood(5);
        online(member, true);
        try {
            var teams = first.getMapTeams().getTeams();
            first.join(teams.get(0).name, member);
            service.setRoom(first, PlayerStateRules.inherit().lockFood(15));
            service.setPlayer(first, member, override);
            var clone = new ServerPlayer(member.server, helper.getLevel(), member.getGameProfile());
            online(clone, true);
            ServerRoomViews.cloned(new PlayerEvent.Clone(clone, member, true));
            helper.assertTrue(service.effective(clone).orElseThrow().food() == 5, "respawn retains membership");
            online(member, true);
            ServerRoomViews.cloned(new PlayerEvent.Clone(member, clone, false));
            first.join(teams.get(1).name, member);
            helper.assertTrue(service.effective(member).orElseThrow().food() == 15, "switch drops player override");
            first.startGame();
            var old = recovery.generation(RoomTerminationService.id(first));
            service.setPlayer(first, member, override);
            MinecraftForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(member));
            online(member, false);
            helper.assertTrue(first.hasRegisteredMember(member) && service.effective(member).isEmpty(),
                    "offline seat has no active rules");
            online(member, true);
            FPSMCore.handlePlayerLogin(member);
            helper.assertTrue(service.effective(member).orElseThrow().food() == 15, "logout dropped player override");
            first.resetGame();
            first.join(member);
            helper.assertTrue(!old.equals(recovery.generation(RoomTerminationService.id(first)))
                    && service.effective(member).orElseThrow().food() == 20, "new generation drops room override");
            service.setPlayer(first, member, override);
            first.leave(member);
            second.join(member);
            helper.assertTrue(service.effective(member).orElseThrow().food() == 20, "transfer cannot inherit override");
            service.setRoom(first, override);
            FPSMCore.getInstance().unregisterMap(first);
            var replacement = room(helper, first.mapName);
            try {
                rejected(() -> service.setRoom(first, override));
                second.leave(member);
                replacement.join(member);
                helper.assertTrue(service.effective(member).orElseThrow().food() == 20, "replacement ignores retired instance");
            } finally {
                close(replacement, member);
            }
            helper.succeed();
        } finally {
            close(first, member);
            close(second, member);
            online(member, false);
        }
    }
}
