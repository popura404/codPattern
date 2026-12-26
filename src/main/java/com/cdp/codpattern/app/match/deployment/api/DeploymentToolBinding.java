package com.cdp.codpattern.app.match.deployment.api;

import java.util.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;

public record DeploymentToolBinding(ResourceLocation id, ResourceLocation item,
                                    Set<InteractionHand> hands, Set<Access> access) {
    public DeploymentToolBinding {
        Objects.requireNonNull(id);
        Objects.requireNonNull(item);
        hands = Set.copyOf(hands);
        access = Set.copyOf(access);
        if (hands.isEmpty() || !access.contains(Access.READ)) throw new IllegalArgumentException("Invalid tool " + id);
    }
}
