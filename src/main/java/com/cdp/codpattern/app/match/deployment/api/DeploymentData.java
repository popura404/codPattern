package com.cdp.codpattern.app.match.deployment.api;

import java.util.*;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.BlockPos;

public final class DeploymentData {
    private DeploymentData() {}

    /** Single values have one entry. Tables use the declared columns in row-major order. */
    public record Element(String id, String layer, String scope, Map<String, BlockPos> anchors,
                          float yaw, float pitch, Map<String, List<String>> fields) {
        public Element {
            if (id.isBlank() || id.length() > 128 || layer.isBlank() || layer.length() > 128
                    || scope.isBlank() || scope.length() > 128 || !Float.isFinite(yaw)
                    || !Float.isFinite(pitch) || anchors.size() > 32 || fields.size() > 32)
                throw new IllegalArgumentException("Invalid element");
            Map<String, BlockPos> points = new LinkedHashMap<>();
            anchors.forEach((k,v) -> points.put(Objects.requireNonNull(k), v.immutable()));
            anchors = Collections.unmodifiableMap(points);
            Map<String, List<String>> values = new LinkedHashMap<>();
            fields.forEach((k,v) -> {
                if (v.size() > 512 || v.stream().anyMatch(s -> s.getBytes(StandardCharsets.UTF_8).length > 512))
                    throw new IllegalArgumentException("Field too large " + k);
                values.put(Objects.requireNonNull(k), List.copyOf(v));
            });
            fields = Collections.unmodifiableMap(values);
        }
    }
}
