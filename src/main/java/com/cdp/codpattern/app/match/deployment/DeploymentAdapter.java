package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeRoomHandle;

import java.util.List;

/** Server-thread access to an already resolved room. A snapshot never holds the room's mutable ports. */
@FunctionalInterface
public interface DeploymentAdapter {
    record Content(List<String> teams, List<DeploymentSnapshot.Point> points) {
        public Content {
            teams = List.copyOf(teams);
            points = List.copyOf(points);
        }
    }

    Content read(ModeRoomHandle handle, DeploymentSchema schema);
}
