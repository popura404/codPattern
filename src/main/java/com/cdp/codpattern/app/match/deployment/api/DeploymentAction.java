package com.cdp.codpattern.app.match.deployment.api;

import net.minecraft.resources.ResourceLocation;
import java.util.Objects;

/** A declarative, scoped link from a negotiated workbench. This is not an authorization token. */
public record DeploymentAction(ResourceLocation id, String translation, Scope scope,
                               DeploymentDescriptor.Access access, String layer, boolean picking) {
    public enum Scope { GLOBAL, MAP, ELEMENT }

    public DeploymentAction {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(layer);
        if (id.getNamespace().isEmpty() || id.getPath().isEmpty() || id.toString().length() > 128
                || !translation.matches("[A-Za-z0-9_./:-]{1,256}")
                || access != DeploymentDescriptor.Access.READ && access != DeploymentDescriptor.Access.SAVE
                || (scope == Scope.ELEMENT ? layer.isBlank() || layer.length() > 128 : !layer.isEmpty()))
            throw new IllegalArgumentException("Invalid deployment action " + id);
    }
}
