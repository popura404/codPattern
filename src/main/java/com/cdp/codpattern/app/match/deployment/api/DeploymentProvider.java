package com.cdp.codpattern.app.match.deployment.api;

import java.util.List;
import java.util.Optional;

/** All capabilities are frozen at catalog creation. Absence never implies permission. */
public interface DeploymentProvider {
    DeploymentDescriptor descriptor();
    DeploymentReader reader();
    default List<DeploymentAction> contentActions() { return List.of(); }
    default DeploymentContentPolicy contentPolicy() { return (player, action, target, write) -> false; }
    default Optional<DeploymentResources> resources() { return Optional.empty(); }
    default DeploymentPickPolicy picking() { return (level, layer, anchor, target, hit) -> ""; }
    default Optional<DeploymentWriter> writer() { return Optional.empty(); }
    default Optional<DeploymentValidator> validator() { return Optional.empty(); }
}
