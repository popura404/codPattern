package com.cdp.codpattern.app.match.deployment.api;

import com.google.gson.JsonObject;
import java.util.*;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

/** Server declarations are frozen at discovery. Only the host resolves paths and mutates the world. */
public interface DeploymentResources {
    Map<String,String> files();
    Map<String,ResourceLocation> blocks();
    /** Horizontal, entity-free facilities. Each registered kind fixes one of north/east/south/west. */
    default Map<String,String> horizontalFacings() { return Map.of(); }
    /** Opt in to management of entity-free facilities. Decode the complete native placement list
     * from a validated definition, including during recovery before any runtime map is registered.
     * The function must be pure and must not read the level, current room or mutable configuration. */
    default Optional<Function<JsonObject, List<Placement>>> managementLayout() { return Optional.empty(); }

    Plan prepare(DeploymentWriter.Base base, DeploymentWriter.Candidate candidate,
                 Map<String,Optional<String>> previous);
    record Placement(String owner, String kind, BlockPos position) {
        public Placement {
            if (owner.isBlank() || owner.length() > 128 || kind.isBlank()) throw new IllegalArgumentException();
            position = position.immutable();
        }
    }
    /** Omitted file IDs are untouched. Empty Optional means remove. Block lists are complete layouts. */
    record Plan(Map<String,Optional<String>> files, List<Placement> before, List<Placement> after) {
        public Plan {
            files = Map.copyOf(files);
            before = List.copyOf(before);
            after = List.copyOf(after);
        }
    }
}
