package com.cdp.codpattern.app.match.deployment.api;

import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.core.BlockPos;
import java.util.*;

public record DeploymentView(RoomId room, String revision, String fingerprint, String dimension,
                             BlockPos first, BlockPos second, String blocked, List<DeploymentData.Element> elements) {
    public DeploymentView {
        Objects.requireNonNull(room);
        Objects.requireNonNull(blocked);
        if (revision.isBlank() || fingerprint.isBlank() || dimension.isBlank() || elements.size() > 8192)
            throw new IllegalArgumentException("Invalid deployment view");
        first = first.immutable();
        second = second.immutable();
        elements = List.copyOf(elements);
        Set<String> ids = new HashSet<>();
        for (var element : elements)
            if (!ids.add(element.id())) throw new IllegalArgumentException("Duplicate element " + element.id());
    }
}
