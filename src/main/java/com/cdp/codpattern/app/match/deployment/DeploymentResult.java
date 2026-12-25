package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.model.RoomId;

public record DeploymentResult(RoomId room, String revision, String error) {
    public static DeploymentResult fail(String code) { return new DeploymentResult(null, "", code); }
    public boolean success() { return room != null && error.isEmpty(); }
}
