package com.cdp.codpattern.app.match.deployment;

import net.minecraft.server.MinecraftServer;

import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;

/** Server thread only. Never retain a player, token, NBT, exception or a provider-supplied message. */
public final class DeploymentDiagnostics {
    public enum Reason {
        REPLACED, DISCONNECTED, ITEM, TAG, TIMEOUT, DIMENSION, WORLD, PERMISSION, DEATH, SOURCE;
        public String key() { return "expired_" + name().toLowerCase(Locale.ROOT); }
    }
    public record Snapshot(Map<Reason, Long> expired, long rejected, long oldHandleSessions,
                           long failedWrites, String lastFailure, int failureTick) {}

    private static final Map<MinecraftServer, DeploymentDiagnostics> STATS = new IdentityHashMap<>();
    private final EnumMap<Reason, Long> expired = new EnumMap<>(Reason.class);
    private long rejected, oldHandleSessions, failedWrites;
    private String lastFailure = "-";
    private int failureTick;

    private DeploymentDiagnostics() {}

    static void record(MinecraftServer server, Reason reason) {
        STATS.computeIfAbsent(server, ignored -> new DeploymentDiagnostics()).expired.merge(reason, 1L, Long::sum);
    }

    static void rejected(MinecraftServer server) {
        STATS.computeIfAbsent(server, ignored -> new DeploymentDiagnostics()).rejected++;
    }

    static void oldHandle(DeploymentSessionService.Session current) {
        if (current.oldHandleSeen) return;
        current.oldHandleSeen = true;
        STATS.computeIfAbsent(current.owner.server, ignored -> new DeploymentDiagnostics()).oldHandleSessions++;
    }

    static void failed(MinecraftServer server, String code) {
        var stats = STATS.computeIfAbsent(server, ignored -> new DeploymentDiagnostics());
        stats.failedWrites++;
        stats.failureTick = server.getTickCount();
        stats.lastFailure = switch (code == null ? "" : code) {
            case "stale", "denied", "expired", "rate_limited", "recovery_required", "unknown_result",
                    "invalid_target", "replay", "occupied", "error", "storage_unavailable" -> code;
            default -> "other";
        };
    }

    public static Snapshot inspect(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Deployment diagnostics off server thread");
        var stats = STATS.get(server);
        return stats == null ? new Snapshot(Map.of(), 0, 0, 0, "-", 0)
                : new Snapshot(Map.copyOf(stats.expired), stats.rejected, stats.oldHandleSessions,
                        stats.failedWrites, stats.lastFailure, stats.failureTick);
    }

    static void clear(MinecraftServer server) { STATS.remove(server); }
}
