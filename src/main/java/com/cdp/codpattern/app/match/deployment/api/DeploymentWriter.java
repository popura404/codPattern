package com.cdp.codpattern.app.match.deployment.api;

import java.util.List;
import java.util.Set;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;

/** Pure transformation. Both definitions are detached, including opaque server-only state. */
@FunctionalInterface
public interface DeploymentWriter {
    record Base(RoomId room, String revision, String dimension, JsonObject persisted, JsonObject runtime,
                List<Element> elements) {
        public Base { elements = List.copyOf(elements); }
    }
    record ScopeKey(String layer, String scope) {}
    record Candidate(BlockPos first, BlockPos second, List<Element> elements,
                     Set<String> touchedLayers, Set<String> repairs, Set<ScopeKey> touchedScopes,
                     java.util.Map<String, String> donors) {
        public Candidate(BlockPos first, BlockPos second, List<Element> elements,
                         Set<String> touchedLayers, Set<String> repairs) {
            this(first, second, elements, touchedLayers, repairs, Set.of(), java.util.Map.of());
        }
        public Candidate {
            first = first.immutable();
            second = second.immutable();
            elements = List.copyOf(elements);
            touchedLayers = Set.copyOf(touchedLayers);
            repairs = Set.copyOf(repairs);
            touchedScopes = Set.copyOf(touchedScopes);
            donors = java.util.Map.copyOf(donors);
        }
    }
    record Prepared(JsonObject persisted, JsonObject runtime) {}
    Prepared prepare(Base base, Candidate result);
}
