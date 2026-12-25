package com.cdp.codpattern.app.tdm.service;

import com.cdp.codpattern.app.match.runtime.player.PlayerStateRuleService;
import com.cdp.codpattern.app.match.runtime.player.PlayerStateRules;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.food.FoodData;

public final class RoomFoodLockService {
    // A synchronous heal may trigger another heal. Bind permission to the live entity and call stack.
    private record HealScope(ServerPlayer player, HealScope previous) { }
    private static final ThreadLocal<HealScope> HEAL_SCOPE = new ThreadLocal<>();

    private RoomFoodLockService() {
    }

    public static boolean isRoomPlayer(ServerPlayer player) {
        return player != null && PlayerStateRuleService.resolve(player).isPresent();
    }

    public static void enforce(ServerPlayer player) {
        tick(player);
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        var rules = PlayerStateRuleService.resolve(player).orElse(null);
        if (rules != null) apply(player.getFoodData(), rules);
    }

    static void apply(FoodData data, PlayerStateRules rules) {
        var food = rules.food();
        var saturation = rules.saturation();
        var exhaustion = rules.exhaustion();
        if (food != null && data.getFoodLevel() != food) data.setFoodLevel(food);
        if (saturation != null && data.getSaturationLevel() != saturation) data.setSaturation(saturation);
        if (exhaustion != null && data.getExhaustionLevel() != exhaustion) data.setExhaustion(exhaustion);
    }

    public static void allowCustomHeal(ServerPlayer player, Runnable healAction) {
        if (player == null || healAction == null) {
            return;
        }
        var previous = HEAL_SCOPE.get();
        HEAL_SCOPE.set(new HealScope(player, previous));
        try {
            healAction.run();
        } finally {
            if (previous == null) HEAL_SCOPE.remove();
            else HEAL_SCOPE.set(previous);
        }
    }

    public static boolean shouldBlockHeal(ServerPlayer player) {
        if (player == null) return false;
        for (var scope = HEAL_SCOPE.get(); scope != null; scope = scope.previous()) {
            if (scope.player() == player) return false;
        }
        var rules = PlayerStateRuleService.resolve(player).orElse(null);
        return rules != null && rules.blockHealing();
    }
}
