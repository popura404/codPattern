package com.cdp.codpattern.app.match.deployment.api;

import com.cdp.codpattern.app.match.model.RoomId;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import java.util.List;

/** On the server thread only. Treat map as borrowed read-only state, never retain it. */
public interface DeploymentReader {
    record Context(RoomId room, String revision, String dimension, BaseMap map) {}
    List<DeploymentData.Element> read(Context context);
    DeploymentSummary summary(Context context);
}
