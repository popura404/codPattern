package com.cdp.codpattern.app.match.deployment.api;

import java.util.*;

public record DeploymentSummary(List<Count> counts, String status) {
    public record Count(String layer, String scope, int count) {
        public Count {
            if (count < 0 || layer.isBlank() || scope.isBlank()) throw new IllegalArgumentException("Invalid count");
        }
    }
    public DeploymentSummary {
        counts = List.copyOf(counts);
        Objects.requireNonNull(status);
        if (counts.size() > 8192) throw new IllegalArgumentException("Too many counts");
    }
}
