package com.cdp.codpattern.app.match.team;

import com.cdp.codpattern.app.match.model.TeamDescriptor;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;
import java.util.Optional;

/** A reusable template. The descriptor's local name is also the stable map and packet key. */
public record TeamDefinition(TeamDescriptor descriptor, int maxPlayers, Optional<ResourceLocation> icon) {
    public static final int DEFAULT_LIMIT = 6;
    public static final int MAX_NAME_LENGTH = 64;
    private static final java.util.regex.Pattern PLAYABLE_NAME =
            java.util.regex.Pattern.compile("[a-z0-9_.-]{1," + MAX_NAME_LENGTH + "}");

    public static boolean isPlayableName(String name) {
        return name != null && PLAYABLE_NAME.matcher(name).matches()
                && !"spectator".equals(name) && !"tie".equals(name);
    }

    public TeamDefinition(TeamDescriptor descriptor, int maxPlayers) {
        this(descriptor, maxPlayers, Optional.empty());
    }

    public TeamDefinition {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(icon, "icon");
        if (maxPlayers < 1) throw new IllegalArgumentException("Team capacity must be positive");
    }

    public String name() {
        return descriptor.teamName();
    }
}
