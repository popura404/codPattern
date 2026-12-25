package com.cdp.codpattern.app.match.deployment;

import net.minecraft.world.InteractionHand;

public enum ToolSource {
    KEY, MAIN_HAND, OFF_HAND;

    public InteractionHand hand() {
        return switch (this) {
            case KEY -> null;
            case MAIN_HAND -> InteractionHand.MAIN_HAND;
            case OFF_HAND -> InteractionHand.OFF_HAND;
        };
    }

    public static ToolSource of(InteractionHand hand) {
        return hand == null ? KEY : hand == InteractionHand.MAIN_HAND ? MAIN_HAND : OFF_HAND;
    }
}
