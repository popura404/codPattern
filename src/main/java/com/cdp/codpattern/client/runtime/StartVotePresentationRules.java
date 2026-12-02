package com.cdp.codpattern.client.runtime;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.extension.StartVotePresentationRule;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public final class StartVotePresentationRules {
    private static final Map<String, StartVotePresentationRule> RULES = new ConcurrentHashMap<>();

    private StartVotePresentationRules() {}

    /** Register after the mode catalog is frozen, from work enqueued by FMLClientSetupEvent. */
    public static void register(String gameType, StartVotePresentationRule rule) {
        String canonical = GameModeRegistry.canonicalize(gameType);
        if (canonical.isBlank()) {
            throw new IllegalArgumentException("Start-vote rule requires a game type");
        }
        if (RULES.putIfAbsent(canonical, Objects.requireNonNull(rule, "rule")) != null) {
            throw new IllegalStateException("Duplicate start-vote presentation rule: " + canonical);
        }
    }

    public static StartVotePresentationRule.Result evaluate(String roomKey, boolean coreActive) {
        if (RULES.isEmpty() || roomKey == null || roomKey.isBlank()) {
            return StartVotePresentationRule.Result.UNCHANGED;
        }
        RoomId room;
        try {
            room = RoomId.decode(roomKey);
        } catch (IllegalArgumentException invalidRoom) {
            return StartVotePresentationRule.Result.UNCHANGED;
        }
        String gameType = GameModeRegistry.canonicalize(room.gameType());
        StartVotePresentationRule rule = RULES.get(gameType);
        return rule == null ? StartVotePresentationRule.Result.UNCHANGED
                : rule.evaluate(new StartVotePresentationRule.Context(gameType, roomKey, coreActive));
    }
}
