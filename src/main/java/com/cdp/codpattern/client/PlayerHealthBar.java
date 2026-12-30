package com.cdp.codpattern.client;

/** Tick-based health and damage trail for one visible player, including the local HUD. */
public final class PlayerHealthBar {
    enum Target { LOCAL, TEAMMATE, ENEMY }

    private static final int TEAMMATE_TICKS = 3;
    private static final int HOLD_TICKS = 3;
    private static final int SHRINK_TICKS = 8;

    private final int entityId;
    private final Target target;
    private int observations;
    private float maxHealth;
    private float ratio;
    private float lossStart;
    private int lossAge;

    PlayerHealthBar(int entityId, Target target) {
        this.entityId = entityId;
        this.target = target;
    }

    boolean matches(int id, Target kind) {
        return entityId == id && target == kind;
    }

    boolean visible() {
        return observations >= (target == Target.TEAMMATE ? TEAMMATE_TICKS : 1);
    }

    public static float fraction(float health, float maximum) {
        return Math.max(0f, Math.min(1f, health / Math.max(1f, maximum)));
    }

    void tick(float health, float maximum) {
        float next = fraction(health, maximum);
        if (!visible() || maximum != maxHealth || next > ratio) {
            // Never reveal damage from before acquisition, or turn healing into a loss.
            lossStart = next;
            lossAge = HOLD_TICKS + SHRINK_TICKS;
        } else if (next < ratio) {
            // Continue a burst from the current end of the trail without jumping backwards.
            lossStart = trailRatio(1f);
            lossAge = 0;
        } else if (lossAge < HOLD_TICKS + SHRINK_TICKS) {
            lossAge++;
        }
        ratio = next;
        maxHealth = maximum;
        if (!visible()) observations++;
    }

    public float ratio() {
        return ratio;
    }

    public float trailRatio(float partialTick) {
        float t = (lossAge + partialTick - HOLD_TICKS) / SHRINK_TICKS;
        if (t <= 0) return lossStart;
        if (t >= 1) return ratio;
        float eased = t * t * (3f - 2f * t);
        return lossStart + (ratio - lossStart) * eased;
    }
}
