package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.model.RoomId;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;

import java.util.List;
import java.util.Objects;

/** Omitted layers are untouched. A present layer with no entries is an explicit clear. */
public record DeploymentChangeSet(RoomId room, String revision, List<Layer> layers, DeploymentRange range) {
    public DeploymentChangeSet(RoomId room, String revision, List<Layer> layers) {
        this(room, revision, layers, null);
    }

    public record Layer(String team, SpawnPointKind kind, List<Entry> points) {
        public Layer {
            Objects.requireNonNull(team);
            Objects.requireNonNull(kind);
            points = List.copyOf(points);
        }
    }

    /** Negative sources belong only to the draft. Non-negative sources index the original team/layer. */
    public record Entry(Point point, Hit hit) {
        public Entry { Objects.requireNonNull(point); }
    }

    public DeploymentChangeSet {
        Objects.requireNonNull(room);
        Objects.requireNonNull(revision);
        layers = List.copyOf(layers);
    }
}
