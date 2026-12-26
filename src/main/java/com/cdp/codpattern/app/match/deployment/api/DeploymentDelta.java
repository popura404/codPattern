package com.cdp.codpattern.app.match.deployment.api;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentRange;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.app.match.model.RoomId;
import java.util.*;

/** Atomic change against one complete view. IDs are unique across all scopes in the view. */
public record DeploymentDelta(RoomId room, String revision, String fingerprint, DeploymentRange range, List<Edit> edits) {
    public DeploymentDelta {
        Objects.requireNonNull(room);
        edits = List.copyOf(edits);
        if (revision.isBlank() || fingerprint.isBlank() || edits.size() > 32768
                || range != null && !range.validate().isEmpty()) throw new IllegalArgumentException("Invalid delta");
    }
    public record Key(String section, String layer, String scope, String id) {
        public Key {
            if (section.isBlank() || layer.isBlank() || scope.isBlank() || id.length() > 128)
                throw new IllegalArgumentException("Invalid key");
        }
        public static Key of(Layer layer, Element e) { return new Key(layer.section(), layer.id(), e.scope(), e.id()); }
    }
    /** relative is the next sibling for ADD/REORDER (empty = end), or donor ID for MERGE.
     * CLEAR and MERGE prove the affected scope size at this step. All other edits use -1. */
    public record Edit(Action action, Key key, Element value, String relative, int expected,
                       Map<String,Hit> hits, Map<String,UUID> feet) {
        public Edit {
            hits = Collections.unmodifiableMap(new LinkedHashMap<>(hits));
            feet = Collections.unmodifiableMap(new LinkedHashMap<>(feet));
            boolean writes = switch (action) {
                case ADD, MOVE, ROTATE, EDIT, MERGE -> true;
                default -> false;
            };
            if (writes != (value != null) || key.id().isEmpty() != (action == Action.CLEAR)
                    || value != null && (!value.id().equals(key.id()) || !value.layer().equals(key.layer())
                    || !value.scope().equals(key.scope()))
                    || (action == Action.CLEAR || action == Action.MERGE ? expected < 0 || expected > 8192 : expected != -1)
                    || !relative.isEmpty() && action != Action.REORDER && action != Action.MERGE && action != Action.ADD
                    || action == Action.MERGE && relative.isEmpty()
                    || hits.size() + feet.size() > 32 || !Collections.disjoint(hits.keySet(), feet.keySet())
                    || action != Action.ADD && action != Action.MOVE && (!hits.isEmpty() || !feet.isEmpty()))
                throw new IllegalArgumentException("Invalid edit");
        }
        public static Edit put(Action action, Layer layer, Element value, Map<String,Hit> hits) {
            return new Edit(action, Key.of(layer,value), value, "", -1, hits, Map.of());
        }
    }
}
