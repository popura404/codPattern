package com.cdp.codpattern.app.match.deployment;

import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;

public enum ToolSource {
    KEY, MAIN_HAND, OFF_HAND, LEGACY_CREATOR, LEGACY_SPAWN;

    public InteractionHand hand() {
        return switch (this) {
            case KEY -> null;
            case MAIN_HAND, LEGACY_CREATOR, LEGACY_SPAWN -> InteractionHand.MAIN_HAND;
            case OFF_HAND -> InteractionHand.OFF_HAND;
        };
    }

    public boolean matches(Player player, ToolKind kind) {
        if (this == KEY) return true;
        var stack = player.getItemInHand(hand());
        if (this == LEGACY_CREATOR)
            return kind == ToolKind.DEPLOYMENT && stack.is(FPSMItemRegister.MAP_CREATOR_TOOL.get());
        if (this == LEGACY_SPAWN)
            return kind == ToolKind.DEPLOYMENT && stack.is(FPSMItemRegister.SPAWN_POINT_TOOL.get());
        return stack.is(kind == ToolKind.MANAGEMENT
                ? FPSMItemRegister.MAP_MANAGEMENT_TOOL.get() : FPSMItemRegister.MAP_DEPLOYMENT_TOOL.get());
    }

    public static ToolSource of(InteractionHand hand) {
        return hand == null ? KEY : hand == InteractionHand.MAIN_HAND ? MAIN_HAND : OFF_HAND;
    }
}
