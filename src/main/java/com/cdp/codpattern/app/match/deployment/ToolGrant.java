package com.cdp.codpattern.app.match.deployment;

import java.util.UUID;

/** Local selection and draft scope includes the save identity. Only the server owns authorization. */
public record ToolGrant(UUID session, ToolKind kind, ToolSource source, String dimension, UUID world) {}
