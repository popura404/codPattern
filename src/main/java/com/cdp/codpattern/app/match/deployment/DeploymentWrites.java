package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.deployment.DeploymentSessionService.Session;
import com.cdp.codpattern.network.map.CreateDeployment;
import com.cdp.codpattern.network.map.DeploymentReceipt;
import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;

import com.cdp.codpattern.network.map.DeploymentUpload;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.Consumer;

/** Server-thread ledger. Entries live exactly as long as the authorizing session, including failed operations. */
public final class DeploymentWrites {
    final DeploymentFragments fragments = new DeploymentFragments();
    private int frameStart, frames;
    // Each authorized session owns at most one complete upload. Removing a session also cancels it.
    private record Pending(long order, int queuedAt, UUID operation, long sequence, Object payload,
                           Supplier<DeploymentResult> action, Consumer<DeploymentResult> reply) {}
    private static long nextOrder;
    private Pending pending;
    private record Outcome(Object payload, DeploymentResult result) {}
    private final HashMap<UUID, Outcome> receipts = new HashMap<>();

    public static void create(ServerPlayer player, CreateDeployment request) {
        Supplier<String> check = () -> {
            var active = authorized(player, request.session());
            String mode = request.data().mode();
            if (active == null || DeploymentSchema.find(mode).isEmpty()
                    || !DeploymentSources.allows(active, mode, Access.CREATE)) return "denied";
            return request.data().validate();
        };
        enqueue(player, request.session(), request.operation(), request.sequence(), request.data(), check, () -> {
            String problem = check.get();
            return problem.isEmpty() ? DeploymentCreationService.create(player, request.data()) : DeploymentResult.fail(problem);
        }, null);
    }

    public static void receive(ServerPlayer player, DeploymentUpload frame) {
        var session = authorized(player, frame.session());
        if (session == null) {
            if (frame.offset() == 0) reject(player, frame, "expired");
            return;
        }
        var state = session.writes;
        int now = player.server.getTickCount();
        if (now - state.frameStart >= 20) {
            state.frameStart = now;
            state.frames = 0;
        }
        if (++state.frames > 192) {
            state.fragments.reset();
            if (state.frames == 193) reject(player, frame, "rate_limited");
            return;
        }
        byte[] complete;
        try {
            complete = state.fragments.accept(frame, now);
        } catch (IllegalArgumentException conflict) {
            reject(player, frame, "replay");
            return;
        }
        if (complete == null) return;
        final DeploymentChangeSet changes;
        try {
            changes = DeploymentUpload.unpack(complete);
        } catch (RuntimeException malformed) {
            reject(player, frame, "invalid_target");
            return;
        }
        var base = session.baseline;
        Supplier<String> check = () -> {
            var mode = changes.room().gameType();
            if (DeploymentSchema.find(mode).isEmpty() || !DeploymentSources.allows(session, mode, Access.SAVE)
                    || changes.range() != null && !DeploymentSources.allows(session, mode, Access.RESIZE)) return "denied";
            if (base == null || base != session.baseline || !base.room().equals(changes.room())
                    || !base.revision().equals(changes.revision())) return "stale";
            return base.blocked().isEmpty() ? "" : "write_blocked";
        };
        enqueue(player, frame.session(), frame.operation(), frame.sequence(), fingerprint(complete), check, () -> {
            String problem = check.get();
            return problem.isEmpty() ? DeploymentCommitService.commit(player, base, changes) : DeploymentResult.fail(problem);
        }, null);
    }

    private static void reject(ServerPlayer player, DeploymentUpload frame, String code) {
        ModNetworkChannel.sendToPlayer(new DeploymentReceipt(frame.session(), frame.operation(),
                DeploymentResult.fail(code)), player);
    }

    private static String fingerprint(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static Session authorized(ServerPlayer player, UUID token) {
        if (!player.server.isSameThread()) throw new IllegalStateException("Deployment off server thread");
        var session = DeploymentSessionService.find(player);
        return session != null && session.extension.page == null && session.grant.kind() == ToolKind.DEPLOYMENT
                && session.grant.session().equals(token) ? session : null;
    }

    static DeploymentResult enqueue(ServerPlayer player, UUID token, UUID op, long seq, Object payload,
                                     Supplier<String> check, Supplier<DeploymentResult> action,
                                     Consumer<DeploymentResult> reply) {
        var session = authorized(player, token);
        String error;
        if (session == null) error = "expired";
        else if (reply == null && !DeploymentSessionService.limit(player)) error = "rate_limited";
        else {
            var state = session.writes;
            var previous = state.receipts.get(op);
            if (previous != null) {
                boolean same = previous.payload().equals(payload);
                if (!same) DeploymentDiagnostics.rejected(player.server);
                var result = same ? previous.result() : DeploymentResult.fail("replay");
                if (reply == null) ModNetworkChannel.sendToPlayer(new DeploymentReceipt(token, op, result), player);
                return result;
            }
            if (state.pending != null) {
                if (!state.pending.operation().equals(op)) error = "rate_limited";
                else if (!state.pending.payload().equals(payload)) error = "replay";
                else return DeploymentResult.fail("queued");
            } else if (seq <= session.sequence) error = "stale";
            else {
                error = check.get();
                if (error.isEmpty()) {
                    session.touched = player.server.getTickCount();
                    state.pending = new Pending(++nextOrder, session.touched, op, seq, payload, action, reply);
                    return DeploymentResult.fail("queued");
                }
            }
        }
        DeploymentDiagnostics.rejected(player.server);
        if (reply == null) ModNetworkChannel.sendToPlayer(new DeploymentReceipt(token, op, DeploymentResult.fail(error)), player);
        return DeploymentResult.fail(error);
    }

    long pendingOrder() {
        return pending == null ? Long.MAX_VALUE : pending.order();
    }

    void flush(Session session) {
        var request = pending;
        pending = null;
        var player = session.owner;
        var result = apply(request.operation(), request.payload(), request.sequence() > session.sequence, () -> {
            session.sequence = request.sequence();
            if (player.server.getTickCount() - request.queuedAt() > 100) return DeploymentResult.fail("rate_limited");
            var applied = request.action().get();
            if (applied.success()) {
                session.baseline = null;
                session.extension.base = null;
            }
            return applied;
        });
        if (!result.success()) DeploymentDiagnostics.failed(player.server, result.error());
        if (request.reply() == null)
            ModNetworkChannel.sendToPlayer(new DeploymentReceipt(session.grant.session(), request.operation(), result), player);
        else request.reply().accept(result);
    }

    DeploymentResult lookup(UUID operation, Object payload) {
        var old = receipts.get(operation);
        if (old != null) return old.payload().equals(payload) ? old.result() : DeploymentResult.fail("replay");
        if (pending != null && pending.operation().equals(operation))
            return DeploymentResult.fail(pending.payload().equals(payload) ? "queued" : "replay");
        return DeploymentResult.fail("unknown_result");
    }

    DeploymentResult apply(UUID op, Object payload, boolean fresh, Supplier<DeploymentResult> action) {
        var previous = receipts.get(op);
        if (previous != null) return previous.payload().equals(payload)
                ? previous.result() : DeploymentResult.fail("replay");
        if (!fresh) return DeploymentResult.fail("stale");
        // Never evict an ID and then accept the same request as new.
        if (receipts.size() >= 1024) return DeploymentResult.fail("rate_limited");
        DeploymentResult result;
        try {
            result = action.get();
        } catch (RuntimeException failure) {
            LogUtils.getLogger().error("Unconfirmed deployment {}", op, failure);
            result = DeploymentResult.fail("unknown_result");
        }
        receipts.put(op, new Outcome(payload, result));
        return result;
    }
}
