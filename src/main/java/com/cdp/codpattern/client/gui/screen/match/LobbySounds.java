package com.cdp.codpattern.client.gui.screen.match;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

/** Local UI feedback. Both pages share the debounce across screen changes. */
public final class LobbySounds {
    private static final int MIN_INTERVAL_MS = 75;
    private static long nextClickMs;

    private LobbySounds() {}

    public static void select() {
        click(1.08f, .17f);
    }

    public static void accept() {
        click(1f, .28f);
    }

    public static void back() {
        click(.9f, .17f);
    }

    private static void click(float pitch, float volume) {
        long now = Util.getMillis();
        if (now < nextClickMs) return;
        nextClickMs = now + MIN_INTERVAL_MS;
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, volume));
    }
}
