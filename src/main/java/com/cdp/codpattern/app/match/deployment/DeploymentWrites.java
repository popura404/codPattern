package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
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

/** Server-thread ledger. Entries live exactly as long as the authorizing session, including failed operations. */
public final class DeploymentWrites {
    final DeploymentFragments fragments = new DeploymentFragments();
    private int frameStart, frames;
    private record Outcome(Object payload, DeploymentResult result) {}
    private final HashMap<UUID, Outcome> receipts = new HashMap<>();

    public static void create(ServerPlayer player, CreateDeployment request) {
        submit(player, request.session(), request.operation(), request.sequence(), request.data(),
                () -> DeploymentCreationService.create(player, request.data()));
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
        submit(player, frame.session(), frame.operation(), frame.sequence(), fingerprint(complete), () -> {
            DeploymentChangeSet changes;
            try {
                changes = DeploymentUpload.unpack(complete);
            } catch (RuntimeException malformed) {
                return DeploymentResult.fail("invalid_target");
            }
            var base = session.baseline;
            if (base == null || !base.room().equals(changes.room()) || !base.revision().equals(changes.revision()))
                return DeploymentResult.fail("stale");
            return DeploymentCommitService.commit(player, base, changes);
        });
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
        return session != null && session.grant.kind() == ToolKind.DEPLOYMENT
                && session.grant.session().equals(token) ? session : null;
    }

    static void submit(ServerPlayer player, UUID token, UUID op, long seq, Object payload,
                       Supplier<DeploymentResult> action) {
        var session = authorized(player, token);
        DeploymentResult result;
        if (session == null) result = DeploymentResult.fail("expired");
        else if (!DeploymentSessionService.limit(player)) result = DeploymentResult.fail("rate_limited");
        else {
            session.touched = player.server.getTickCount();
            result = session.writes.apply(op, payload, seq > session.sequence, () -> {
                session.sequence = seq;
                var applied = action.get();
                if (applied.success()) session.baseline = null;
                return applied;
            });
        }
        ModNetworkChannel.sendToPlayer(new DeploymentReceipt(token, op, result), player);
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
