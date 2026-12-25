package com.cdp.codpattern.app.match.service;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService.JoinResult;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchGatewayProvider;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.cdp.codpattern.network.match.JoinRoomResultPacket;
import com.cdp.codpattern.network.match.RoomTransferReadyPacket;
import com.mojang.logging.LogUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/** Owns the cancel window, the final admission decision and any unfinished membership handoff. */
public final class RoomTransferService {
    private static final Map<MinecraftServer, RoomTransferService> SERVICES = new IdentityHashMap<>();
    private static final int COUNTDOWN_TICKS = 60;
    private static final String OFFERED = "TRANSFER_PENDING";
    private static final String CHECK_PASSED = "TRANSFER_CHECK_PASSED";
    private final MinecraftServer server;
    private final RoomTerminationService recovery;
    private final Map<UUID, Offer> offers = new HashMap<>();
    private final Map<UUID, Integer> retryAt = new HashMap<>();
    private final Map<UUID, LinkedHashSet<UUID>> retired = new HashMap<>();
    private Invocation invocation;

    private enum Operation { REQUEST, PROBE, ADMIT }
    private record Invocation(UUID player, RoomId target, UUID request, Operation operation) {}
    private static final class Offer {
        final RoomTransferRecord transfer;
        final int readyAt;
        boolean committed;

        Offer(RoomTransferRecord transfer, int readyAt) {
            this.transfer = transfer;
            this.readyAt = readyAt;
        }
    }

    private RoomTransferService(MinecraftServer server) {
        this.server = server;
        this.recovery = RoomTerminationService.get(server);
    }

    public static RoomTransferService get(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Room transfers require the server thread");
        return SERVICES.computeIfAbsent(server, RoomTransferService::new);
    }

    public static void close(MinecraftServer server) {
        SERVICES.remove(server);
    }

    /** Late logout during shutdown must not reopen the world and resume its recovery ledger. */
    public static void logoutIfPresent(ServerPlayer player) {
        var service = SERVICES.get(player.server);
        if (service != null) service.logout(player);
    }

    /** A duplicate BEGIN must neither reset the cancel timer nor reject the original request. */
    public boolean knownRequest(ServerPlayer player, UUID id) {
        UUID member = player.getUUID();
        var current = offers.get(member);
        var completed = retired.get(member);
        return current != null && current.transfer.requestId().equals(id) || completed != null && completed.contains(id);
    }

    public void requestJoin(ServerPlayer player, String roomKey, String team, UUID id) {
        if (knownRequest(player, id)) return;
        RoomId target;
        try { target = RoomId.decode(roomKey); }
        catch (IllegalArgumentException invalid) {
            respond(player, id, roomKey, new JoinResult(false, roomKey, "MAP_NOT_FOUND", ""), false);
            return;
        }
        ServerRoomViews.request(player, () -> {
            JoinResult result = invoke(player, target, team, id, Operation.REQUEST);
            if (OFFERED.equals(result.code())) return false;
            return respond(player, id, roomKey, result, true);
        });
    }

    private JoinResult invoke(ServerPlayer player, RoomId room, String team, UUID request, Operation operation) {
        Invocation previous = invocation;
        invocation = new Invocation(player.getUUID(), room, request, operation);
        try {
            // Preserve the public entry point used by addon HEAD vetoes and successful RETURN hooks.
            return ModeRoomInteractionService.joinRoom(player, room.encode(), team);
        } finally {
            invocation = previous;
        }
    }

    /** Null delegates ordinary admission to the mode. A pending offer never reports a successful join. */
    JoinResult routeJoin(ServerPlayer player, RoomId target, String team) {
        UUID member = player.getUUID();
        var call = invocation;
        if (call != null && (!call.player().equals(member) || !call.target().equals(target))) call = null;
        if (call != null && call.operation() == Operation.ADMIT) return null;
        if (call != null && call.operation() == Operation.PROBE) {
            var check = checkAdmission(player, target, team);
            // Read-only probes must not run a legacy addon's successful admission callback.
            return check.success() ? failure(target, CHECK_PASSED) : check;
        }
        var existing = offers.get(member);
        if (recovery.roomTransfers().containsKey(member) || existing != null && (existing.committed || call == null))
            return failure(target, "TRANSFER_BUSY");
        if (existing != null) retireOffer(member);
        var source = ServerRoomViews.refresh(player);
        if (source == null || source.room().equals(target)) return null;
        if (!FpsMatchGatewayProvider.gateway().findPlayerRoomLifecyclePort(player)
                .map(port -> source.room().equals(port.roomId())).orElse(false)) return failure(target, "TRANSFER_UNSUPPORTED");

        var check = checkAdmission(player, target, team);
        if (!check.success()) return check;
        UUID id = call == null ? UUID.randomUUID() : call.request();
        var record = new RoomTransferRecord(id, source, target, recovery.generation(target), team, null,
                RoomTransferRecord.Stage.LEAVING);
        offers.put(member, new Offer(record, server.getTickCount() + COUNTDOWN_TICKS));
        ModNetworkChannel.sendToPlayer(new RoomTransferReadyPacket(id, source, target.encode(), call == null), player);
        return failure(target, OFFERED);
    }

    private JoinResult checkAdmission(ServerPlayer player, RoomId target, String team) {
        var lifecycle = FpsMatchGatewayProvider.gateway().findRoomLifecyclePort(target);
        if (lifecycle.isEmpty()) return failure(target, "MAP_NOT_FOUND");
        if (!recovery.canJoin(target, player.getUUID())) return failure(target, "RECOVERY_PENDING");
        try {
            return ModeRoomInteractionService.fromResult(lifecycle.get().checkTransferAdmission(player,
                    ModeRoomInteractionService.joinRequest(team)));
        } catch (RuntimeException | LinkageError failure) {
            LogUtils.getLogger().warn("Cannot check transfer admission for {}", target, failure);
            return failure(target, "TRANSFER_UNSUPPORTED");
        }
    }

    public void decide(ServerPlayer player, UUID id, boolean commit) {
        var offer = offers.get(player.getUUID());
        if (offer == null || !offer.transfer.requestId().equals(id) || offer.committed) return;
        if (!commit) {
            retireOffer(player.getUUID());
            return;
        }
        offer.committed = true;
        if (server.getTickCount() - offer.readyAt >= 0) commit(player, offer.transfer);
    }

    private void commit(ServerPlayer player, RoomTransferRecord offer) {
        // Keep the intent through vanilla's death screen. Admission and capacity are checked after natural respawn.
        if (!player.isAlive()) return;
        try {
            if (!offer.source().equals(ServerRoomViews.refresh(player))
                    || !offer.targetGeneration().equals(recovery.generation(offer.target()))) {
                finish(player, offer, failure(offer.target(), "STALE"), true);
                return;
            }
            var check = invoke(player, offer.target(), offer.team(), offer.requestId(), Operation.PROBE);
            if (!CHECK_PASSED.equals(check.code())) {
                finish(player, offer, check, true);
                return;
            }
            var committed = new RoomTransferRecord(offer.requestId(), offer.source(), offer.target(), offer.targetGeneration(),
                    offer.team(), recovery.transferReturnTarget(offer.source().room(), player.getUUID()), offer.stage());
            recovery.saveRoomTransfer(player.getUUID(), committed);
            advance(player, committed);
        } catch (RuntimeException | LinkageError failure) {
            if (recovery.roomTransfers().containsKey(player.getUUID())) retry(player, offer, failure);
            else {
                LogUtils.getLogger().warn("Cannot start room transfer {}", offer.requestId(), failure);
                finish(player, offer, failure(offer.target(), "RECOVERY_PENDING"), true);
            }
        }
    }

    private void advance(ServerPlayer player, RoomTransferRecord record) {
        if (!player.isAlive()) return;
        try {
            boolean stillAtSource = record.source().equals(ServerRoomViews.current(player));
            ServerRoomViews.request(player, () -> recovery.withTransferReturnTarget(player, record.returnTarget(),
                    () -> handoff(player, record)) && stillAtSource);
        } catch (RuntimeException | LinkageError failure) {
            retry(player, record, failure);
        }
    }

    private boolean handoff(ServerPlayer player, RoomTransferRecord record) {
        UUID member = player.getUUID();
        var current = ServerRoomViews.refresh(player);
        var source = record.source();
        var target = record.target();
        // A crash in a destination callback may leave a roster entry without completing its mode-specific setup.
        // Recover the partial entry, even when the roster claims admission succeeded.
        if (record.stage() == RoomTransferRecord.Stage.ENTERING
                || record.stage() == RoomTransferRecord.Stage.ROLLING_BACK) return rollback(player, record);
        if (current != null && (!current.room().equals(source.room()) || !current.generation().equals(source.generation())))
            return finish(player, record, failure(target, "STALE"), true);

        if (record.stage() == RoomTransferRecord.Stage.LEAVING) {
            if (current != null) {
                var left = ModeRoomInteractionService.leaveRoom(player);
                if (ServerRoomViews.refresh(player) != null)
                    throw new IllegalStateException("Source membership remains after leave: " + left.code());
            }
            if (!recovery.finishTransferDeparture(source.room(), source.generation(), player))
                throw new IllegalStateException("Source player recovery is incomplete");
            // Once LEAVING has been checkpointed as complete, retries never call the old room's leave callback again.
            record = record.at(RoomTransferRecord.Stage.JOINING);
            recovery.saveRoomTransfer(member, record);
        }

        if (!record.targetGeneration().equals(recovery.generation(target)))
            return finish(player, record, failure(target, "STALE"), true);
        var check = checkAdmission(player, target, record.team());
        if (!check.success()) return finish(player, record, check, true);
        recovery.saveRoomTransfer(member, record.at(RoomTransferRecord.Stage.ENTERING));
        JoinResult joined;
        try {
            joined = invoke(player, target, record.team(), record.requestId(), Operation.ADMIT);
        } catch (RuntimeException | LinkageError failure) {
            LogUtils.getLogger().warn("Target admission failed for transfer {}", record.requestId(), failure);
            joined = failure(target, "TRANSFER_FAILED");
        }
        var after = ServerRoomViews.refresh(player);
        if (joined.success() && after != null && target.equals(after.room())) return finish(player, record, joined, true);
        var rollback = record.at(RoomTransferRecord.Stage.ROLLING_BACK);
        recovery.saveRoomTransfer(member, rollback);
        return rollback(player, rollback);
    }

    private boolean rollback(ServerPlayer player, RoomTransferRecord record) {
        var current = ServerRoomViews.refresh(player);
        if (current != null && !record.target().equals(current.room()))
            return finish(player, record, failure(record.target(), "STALE"), true);
        if (current != null) {
            ModeRoomInteractionService.leaveRoom(player);
            if (ServerRoomViews.refresh(player) != null) throw new IllegalStateException("Target membership remains");
        }
        if (!recovery.finishTransferDeparture(record.target(), recovery.generation(record.target()), player))
            throw new IllegalStateException("Target player recovery is incomplete");
        return finish(player, record, failure(record.target(), "TRANSFER_FAILED"), true);
    }

    private boolean finish(ServerPlayer player, RoomTransferRecord record, JoinResult result, boolean notify) {
        UUID member = player.getUUID();
        if (recovery.roomTransfers().containsKey(member)) recovery.saveRoomTransfer(member, null);
        var offer = offers.get(member);
        boolean connectedRequest = offer != null && offer.transfer.requestId().equals(record.requestId());
        if (connectedRequest) retireOffer(member);
        retryAt.remove(member);
        if (connectedRequest && notify) return respond(player, record.requestId(), record.target().encode(), result, true);
        // A new connection has no matching request id. ServerRoomViews.request sends it the authoritative view.
        if (!result.success()) player.sendSystemMessage(Component.translatable("message.codpattern.room.stale_action"));
        return false;
    }

    private boolean respond(ServerPlayer player, UUID id, String roomKey, JoinResult result, boolean refresh) {
        var view = refresh ? ServerRoomViews.refresh(player) : null;
        boolean admitted = result.success() && view != null && roomKey.equals(view.room().encode())
                && roomKey.equals(result.roomKey());
        CodTdmRoomManager.getInstance().markRoomListDirty();
        ModNetworkChannel.sendToPlayer(new JoinRoomResultPacket(admitted, roomKey, result.code(), result.message(),
                id, admitted ? view : null), player);
        return admitted;
    }

    private static JoinResult failure(RoomId target, String code) {
        return new JoinResult(false, target.encode(), code, "");
    }

    private void retireOffer(UUID member) {
        var offer = offers.remove(member);
        if (offer == null) return;
        var ids = retired.computeIfAbsent(member, ignored -> new LinkedHashSet<>());
        ids.add(offer.transfer.requestId());
        if (ids.size() > 32) ids.remove(ids.iterator().next());
    }

    private void retry(ServerPlayer player, RoomTransferRecord record, Throwable failure) {
        if (retryAt.put(player.getUUID(), server.getTickCount() + 100) == null)
            LogUtils.getLogger().warn("Room transfer {} will resume for player {}", record.requestId(), player.getUUID(), failure);
    }

    public void tick() {
        int now = server.getTickCount();
        var journal = recovery.roomTransfers();
        for (var offer : List.copyOf(offers.values())) {
            var record = offer.transfer;
            var member = record.source().viewer();
            if (!offer.committed || now - offer.readyAt < 0 || journal.containsKey(member)) continue;
            var player = server.getPlayerList().getPlayer(member);
            if (player != null) commit(player, record);
        }
        for (var entry : journal.entrySet()) {
            var player = server.getPlayerList().getPlayer(entry.getKey());
            if (player != null && now - retryAt.getOrDefault(entry.getKey(), now) >= 0)
                advance(player, entry.getValue());
        }
    }

    public void logout(ServerPlayer player) {
        offers.remove(player.getUUID());
        retired.remove(player.getUUID());
        retryAt.remove(player.getUUID());
    }
}
