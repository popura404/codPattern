package com.cdp.codpattern.app.tdm.service;

import com.cdp.codpattern.app.match.runtime.player.PlayerStateRules;
import net.minecraft.world.food.FoodData;

/** Count the actual vanilla setter calls. Simulated consumption bypasses the instrumentation. */
public final class RoomFoodLockCompatTest {
    private static final class CountingFood extends FoodData {
        int foodWrites, saturationWrites, exhaustionWrites;

        void simulate(int food, float saturation, float exhaustion) {
            super.setFoodLevel(food);
            super.setSaturation(saturation);
            super.setExhaustion(exhaustion);
            foodWrites = saturationWrites = exhaustionWrites = 0;
        }

        @Override public void setFoodLevel(int value) { foodWrites++; super.setFoodLevel(value); }
        @Override public void setSaturation(float value) { saturationWrites++; super.setSaturation(value); }
        @Override public void setExhaustion(float value) { exhaustionWrites++; super.setExhaustion(value); }

        void check(int food, float saturation, float exhaustion, int f, int s, int e) {
            if (getFoodLevel() != food || getSaturationLevel() != saturation || getExhaustionLevel() != exhaustion
                    || foodWrites != f || saturationWrites != s || exhaustionWrites != e) {
                throw new AssertionError("Food lock value or write count mismatch: "
                        + foodWrites + "/" + saturationWrites + "/" + exhaustionWrites);
            }
        }
    }

    public static void main(String[] args) {
        CountingFood data = new CountingFood();
        var defaults = PlayerStateRules.defaults();
        var unlocked = defaults.unlockFood().unlockSaturation().unlockExhaustion();
        data.simulate(20, 0, 0);
        for (int i = 0; i < 20_000; i++) RoomFoodLockService.apply(data, defaults);
        data.check(20, 0, 0, 0, 0, 0);
        data.simulate(12, 4, 3);
        RoomFoodLockService.apply(data, defaults);
        RoomFoodLockService.apply(data, defaults);
        data.check(20, 0, 0, 1, 1, 1);
        data.simulate(20, 0, 0);
        data.addExhaustion(0.25F);
        RoomFoodLockService.apply(data, defaults);
        data.check(20, 0, 0, 0, 0, 1);
        data.simulate(12, 3, 4);
        RoomFoodLockService.apply(data, unlocked);
        data.check(12, 3, 4, 0, 0, 0);
        RoomFoodLockService.apply(data, unlocked.lockSaturation(1.25F));
        data.check(12, 1.25F, 4, 0, 1, 0);
        RoomFoodLockService.apply(data, unlocked.lockFood(0).lockExhaustion(0F));
        data.check(0, 1.25F, 0, 1, 1, 1);
        System.out.println("PASS food correction (6 cases, 20000 stable ticks = 0 writes, exhaustion drift = 1 write)");
    }
}
