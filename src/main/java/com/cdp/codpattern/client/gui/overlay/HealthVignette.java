package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.client.PlayerHealthBar;

/** Screen feedback in game ticks. Sample once per frame, including the partial tick. */
final class HealthVignette {
    static final float LOW_HEALTH = .35f;
    private static final float IMPACT_TICKS = 11f;
    private static final float MAX_DIM_ALPHA = .10f;
    private int entityId;
    private double lastTime = Double.NaN;
    private double hitTime;
    private float lastHealth;
    private float maximum;
    private float peak;
    private float low;
    private double phase;
    private float wave;

    void reset() {
        lastTime = Double.NaN;
        low = peak = wave = 0;
        phase = 0;
    }

    void update(int id, double time, float health, float maxHealth) {
        double elapsed = time - lastTime;
        if (entityId != id || !(elapsed >= 0 && elapsed <= IMPACT_TICKS)) {
            reset();
            entityId = id;
            elapsed = 0;
        } else if (health < lastHealth && maximum == maxHealth) {
            // A burst renews the flash without stacking multiple full-screen layers.
            float loss = PlayerHealthBar.fraction(lastHealth - health, maxHealth);
            float strength = Math.min(1f, .32f + (float) Math.sqrt(loss));
            peak = Math.max(impactAt(time), strength);
            hitTime = time;
        }
        lastTime = time;
        lastHealth = health;
        maximum = maxHealth;

        float hp = PlayerHealthBar.fraction(health, maxHealth);
        float target = hp <= LOW_HEALTH ? 1f - .72f * hp / LOW_HEALTH : 0f;
        // Fade in and out across the threshold. Integrating the phase avoids a jump as the tempo changes.
        low += (target - low) * (float) -Math.expm1(-elapsed / (target > low ? 2.5 : 3.5));
        if (target == 0 && low < .005f) low = 0;
        phase = low == 0 ? 0 : (phase + elapsed / (27 - 12 * low)) % 1;
        wave = low == 0 ? 0 : .5f - .5f * (float) Math.cos(phase * 2 * Math.PI);
    }

    private float impactAt(double time) {
        if (peak == 0) return 0;
        float remaining = Math.max(0, 1f - (float) (time - hitTime) / IMPACT_TICKS);
        return peak * remaining * remaining;
    }

    float impact() {
        return impactAt(lastTime);
    }

    float breathing() {
        return low * (.55f + .45f * wave);
    }

    float dimming() {
        // Let the center brighten between breaths while the red rim remains visible.
        return MAX_DIM_ALPHA * low * (.2f + .8f * wave);
    }
}
