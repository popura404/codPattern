package com.cdp.codpattern.app.match.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public record ModeRuntimeStateSnapshot(
        String roomKey,
        String phaseKey,
        int remainingTimeTicks,
        List<RoomSummaryMetric> metrics,
        Map<String, ModePlayerValue> playerValues,
        List<ModePrompt> prompts,
        long revision
) {
    public ModeRuntimeStateSnapshot {
        roomKey = Objects.requireNonNullElse(roomKey, "").trim();
        phaseKey = Objects.requireNonNullElse(phaseKey, "").trim();
        metrics = metrics == null ? List.of() : List.copyOf(metrics);
        playerValues = playerValues == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(playerValues));
        prompts = prompts == null ? List.of() : List.copyOf(prompts);
        revision = Math.max(0L, revision);
        com.cdp.codpattern.app.match.service.ServerRoomViews.captureSnapshot(this, roomKey);
    }

    public static ModeRuntimeStateSnapshot empty(RoomId roomId) {
        return new ModeRuntimeStateSnapshot(
                roomId == null ? "" : roomId.encode(),
                "",
                0,
                List.of(),
                Map.of(),
                List.of(),
                0L);
    }

    /** Optional hints for this viewer's default controls. The mode rechecks permission when an action arrives. */
    public ModeRuntimeStateSnapshot withActionAvailability(Map<ModeCapability, Boolean> actions) {
        Map<String, ModePlayerValue> values = new LinkedHashMap<>(playerValues);
        actions.forEach((capability, enabled) -> values.put(actionKey(capability), ModePlayerValue.ofBoolean(enabled)));
        var result = new ModeRuntimeStateSnapshot(roomKey, phaseKey, remainingTimeTicks, metrics, values, prompts, revision);
        com.cdp.codpattern.app.match.service.ServerRoomViews.copySnapshotOrigin(this, result);
        return result;
    }

    public Optional<Boolean> actionAvailability(ModeCapability capability) {
        ModePlayerValue value = playerValues.get(actionKey(capability));
        if (value == null || value.type() != ModePlayerValue.Type.BOOLEAN) return Optional.empty();
        return Optional.of(Boolean.parseBoolean(value.value()));
    }

    private static String actionKey(ModeCapability capability) {
        return "codpattern:action." + capability.name().toLowerCase(java.util.Locale.ROOT);
    }
}
