package com.cdp.codpattern.app.match.model;

public record TeamDescriptor(
        String teamName,
        String displayNameKey,
        String shortNameKey,
        int accentColor
) {
    public TeamDescriptor {
        if (teamName == null || teamName.isBlank()) throw new IllegalArgumentException("Team name must not be blank");
        if (displayNameKey == null || displayNameKey.isBlank()) displayNameKey = teamName;
        if (shortNameKey == null || shortNameKey.isBlank()) shortNameKey = displayNameKey;
    }
}
