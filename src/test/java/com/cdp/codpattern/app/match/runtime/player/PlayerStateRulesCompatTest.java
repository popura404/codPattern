package com.cdp.codpattern.app.match.runtime.player;

public final class PlayerStateRulesCompatTest {
    private PlayerStateRulesCompatTest() {}

    public static void main(String[] args) {
        var defaults = PlayerStateRules.defaults();
        var inherit = PlayerStateRules.inherit();
        require(defaults.food() == 20 && defaults.saturation() == 0f && defaults.exhaustion() == 0f
                && defaults.blockHealing(), "unconfigured default rules");
        require(inherit.food() == null && !inherit.foodUnlocked() && inherit.saturation() == null
                && !inherit.saturationUnlocked() && inherit.exhaustion() == null && !inherit.exhaustionUnlocked()
                && inherit.blockHealing() == null, "empty patch inherits every field");
        require(defaults.overlay(inherit) == defaults && defaults.overlay(null) == defaults,
                "default lookup must reuse the same immutable rules");
        var mode = inherit.lockFood(14).unlockSaturation().blockHealing(false);
        var room = inherit.unlockFood().lockExhaustion(40f);
        var player = inherit.lockFood(0).lockSaturation(20f).unlockExhaustion().blockHealing(true);
        var roomRules = defaults.overlay(mode).overlay(room);
        require(roomRules.food() == null && roomRules.foodUnlocked() && roomRules.saturation() == null
                && roomRules.saturationUnlocked() && roomRules.exhaustion() == 40f && !roomRules.blockHealing(),
                "room preserves inherited unlock and explicit healing permit");
        var effective = roomRules.overlay(player);
        require(effective.food() == 0 && !effective.foodUnlocked() && effective.saturation() == 20f
                && !effective.saturationUnlocked() && effective.exhaustion() == null && effective.exhaustionUnlocked()
                && effective.blockHealing(), "zero is a lock, and overrides replace prior unlocks");
        require(defaults.overlay(mode.overlay(room).overlay(player)).equals(effective),
                "pre-composed overrides preserve priorities");
        require(defaults.overlay(mode).food() == 14 && roomRules.foodUnlocked() && defaults.food() == 20,
                "lower layers stay intact when overrides are removed");
        require(effective.unlockFood().lockFood(20).lockSaturation(0).lockExhaustion(0).equals(defaults),
                "relocking clears each unlock flag");
        reject(() -> inherit.lockFood(-1));
        reject(() -> inherit.lockFood(21));
        reject(() -> inherit.lockSaturation(20.01f));
        reject(() -> inherit.lockExhaustion(40.01f));
        for (float bad : new float[]{-1f, Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY}) {
            reject(() -> inherit.lockSaturation(bad));
            reject(() -> inherit.lockExhaustion(bad));
        }
        reject(() -> new PlayerStateRules(0, null, null, null, true, false, false));
        reject(() -> new PlayerStateRules(null, 0f, null, null, false, true, false));
        reject(() -> new PlayerStateRules(null, null, 0f, null, false, false, true));
        System.out.println("PASS player state defaults, layered overrides, unlocks, zero locks and invalid targets");
    }

    private static void reject(Runnable invalid) {
        try {
            invalid.run();
            throw new AssertionError("invalid player state rule accepted");
        } catch (IllegalArgumentException expected) {
            // Invalid input rejected at construction.
        }
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
