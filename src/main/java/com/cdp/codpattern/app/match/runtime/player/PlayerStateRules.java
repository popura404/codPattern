package com.cdp.codpattern.app.match.runtime.player;

/**
 * Immutable room player rules. A numeric target locks that value, including zero. A null
 * target inherits unless its unlocked flag is set. A null healing policy also inherits.
 * Compose from lowest to highest priority with {@link #overlay(PlayerStateRules)}.
 */
public record PlayerStateRules(Integer food, Float saturation, Float exhaustion, Boolean blockHealing,
                               boolean foodUnlocked, boolean saturationUnlocked, boolean exhaustionUnlocked) {
    private static final PlayerStateRules DEFAULTS = new PlayerStateRules(20, 0f, 0f, true, false, false, false);
    private static final PlayerStateRules INHERIT = new PlayerStateRules(null, null, null, null, false, false, false);

    public PlayerStateRules {
        if (food != null && (foodUnlocked || food < 0 || food > 20)) {
            throw new IllegalArgumentException("Locked food must be in [0, 20] and cannot be unlocked");
        }
        validate("saturation", saturation, saturationUnlocked, 20f);
        validate("exhaustion", exhaustion, exhaustionUnlocked, 40f);
    }

    private static void validate(String name, Float value, boolean unlocked, float max) {
        if (value != null && (unlocked || !Float.isFinite(value) || value < 0f || value > max)) {
            throw new IllegalArgumentException("Locked " + name + " must be in [0, " + max + "] and cannot be unlocked");
        }
    }

    public static PlayerStateRules defaults() {
        return DEFAULTS;
    }

    public static PlayerStateRules inherit() {
        return INHERIT;
    }

    public PlayerStateRules lockFood(int value) {
        return new PlayerStateRules(value, saturation, exhaustion, blockHealing, false, saturationUnlocked, exhaustionUnlocked);
    }

    public PlayerStateRules unlockFood() {
        return new PlayerStateRules(null, saturation, exhaustion, blockHealing, true, saturationUnlocked, exhaustionUnlocked);
    }

    public PlayerStateRules lockSaturation(float value) {
        return new PlayerStateRules(food, value, exhaustion, blockHealing, foodUnlocked, false, exhaustionUnlocked);
    }

    public PlayerStateRules unlockSaturation() {
        return new PlayerStateRules(food, null, exhaustion, blockHealing, foodUnlocked, true, exhaustionUnlocked);
    }

    public PlayerStateRules lockExhaustion(float value) {
        return new PlayerStateRules(food, saturation, value, blockHealing, foodUnlocked, saturationUnlocked, false);
    }

    public PlayerStateRules unlockExhaustion() {
        return new PlayerStateRules(food, saturation, null, blockHealing, foodUnlocked, saturationUnlocked, true);
    }

    public PlayerStateRules blockHealing(boolean value) {
        return new PlayerStateRules(food, saturation, exhaustion, value, foodUnlocked, saturationUnlocked, exhaustionUnlocked);
    }

    /** Applies only the fields explicitly set by the higher-priority layer. */
    public PlayerStateRules overlay(PlayerStateRules patch) {
        if (patch == null || patch == INHERIT || patch == this) return this;
        if (this == INHERIT) return patch;
        boolean setFood = patch.food != null || patch.foodUnlocked;
        boolean setSaturation = patch.saturation != null || patch.saturationUnlocked;
        boolean setExhaustion = patch.exhaustion != null || patch.exhaustionUnlocked;
        if (setFood && setSaturation && setExhaustion && patch.blockHealing != null) return patch;
        return new PlayerStateRules(setFood ? patch.food : food,
                setSaturation ? patch.saturation : saturation,
                setExhaustion ? patch.exhaustion : exhaustion,
                patch.blockHealing != null ? patch.blockHealing : blockHealing,
                setFood ? patch.foodUnlocked : foodUnlocked,
                setSaturation ? patch.saturationUnlocked : saturationUnlocked,
                setExhaustion ? patch.exhaustionUnlocked : exhaustionUnlocked);
    }
}
