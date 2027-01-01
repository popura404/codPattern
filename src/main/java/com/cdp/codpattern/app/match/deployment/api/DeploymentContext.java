package com.cdp.codpattern.app.match.deployment.api;

import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.resources.ResourceLocation;
import java.util.Objects;
import java.util.UUID;

/** Immutable server selection. The global scope carries no implicit rights over any room. */
public record DeploymentContext(UUID id, String mode, ResourceLocation action, RoomId room,
                                String revision, DeploymentData.Element element) {
    public DeploymentContext {
        Objects.requireNonNull(id);
        Objects.requireNonNull(action);
        Objects.requireNonNull(revision);
        if (mode.isBlank() || mode.length() > 128
                || (room == null ? !revision.isEmpty() || element != null
                                 : !room.gameType().equals(mode) || revision.isBlank()))
            throw new IllegalArgumentException("Invalid deployment context");
    }
}
