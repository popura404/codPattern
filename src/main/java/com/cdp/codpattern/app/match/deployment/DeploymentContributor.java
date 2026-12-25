package com.cdp.codpattern.app.match.deployment;

import java.util.Objects;

/** One immutable binding per canonical game mode. Contribute via ModeModule before catalog freeze. */
public record DeploymentContributor(String id, DeploymentSchema schema, DeploymentAdapter adapter) {
    public DeploymentContributor {
        Objects.requireNonNull(id);
        Objects.requireNonNull(schema);
        Objects.requireNonNull(adapter);
    }
}
