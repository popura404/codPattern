package com.cdp.codpattern.client;

import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.model.RoomViewFrame;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Client-thread ordering of room confirmations and per-viewer streams for this connection. */
public final class ClientRoomViews {
    private enum JoinStage { REQUESTED, CONFIRMING, SUBMITTED }
    private record Join(UUID id, String roomKey, JoinStage stage) { }

    private static final Map<String, Long> lastFrame = new HashMap<>();
    private static final Set<RoomViewContext> retired = new HashSet<>();
    private static final Set<UUID> seenServerTransfers = new HashSet<>();
    private static UUID viewer;
    private static RoomViewContext current;
    private static Join pending;
    private static long lastChange = -1;

    private ClientRoomViews() { }

    public static void bindViewer(UUID player) {
        if (!Objects.equals(viewer, player)) {
            clear();
            viewer = player;
        }
    }

    public static RoomViewContext current() { return current; }

    public static String currentRoomKey() { return current == null ? null : current.room().encode(); }

    public static RoomViewContext forRoom(String roomKey) {
        return current != null && current.room().encode().equals(roomKey) ? current : null;
    }

    public static UUID beginJoin(String roomKey) {
        UUID id = UUID.randomUUID();
        if (!transferSubmitted()) pending = new Join(id, roomKey, JoinStage.REQUESTED);
        return id;
    }

    public static boolean acceptTransferReady(UUID id, RoomViewContext source, String target, boolean serverInitiated) {
        if (id == null || source == null || !source.equals(current) || target == null
                || target.isBlank() || target.equals(currentRoomKey())) return false;
        if (serverInitiated) {
            if (!seenServerTransfers.add(id) || pending != null) return false;
        } else if (!isPendingJoin(id, target) || pending.stage() != JoinStage.REQUESTED) {
            return false;
        }
        pending = new Join(id, target, JoinStage.CONFIRMING);
        return true;
    }

    public static boolean isPendingJoin(UUID id, String target) {
        return pending != null && pending.id().equals(id) && Objects.equals(pending.roomKey(), target);
    }

    public static boolean cancelJoin(UUID id) {
        if (pending == null || !pending.id().equals(id) || transferSubmitted()) return false;
        pending = null;
        return true;
    }

    public static boolean submitTransfer(UUID id, String target) {
        if (!isPendingJoin(id, target) || pending.stage() != JoinStage.CONFIRMING) return false;
        pending = new Join(id, target, JoinStage.SUBMITTED);
        return true;
    }

    public static boolean transferSubmitted() {
        return pending != null && pending.stage() == JoinStage.SUBMITTED;
    }

    public static boolean joinResult(UUID requestId, String roomKey, boolean success, RoomViewContext context) {
        if (pending == null || !pending.id().equals(requestId) || !Objects.equals(pending.roomKey(), roomKey)) return false;
        if (success && (!belongsToViewer(context) || !context.room().encode().equals(roomKey) || retired.contains(context))) return false;
        pending = null;
        if (success) replace(context);
        return true;
    }

    public static boolean leaveResult(RoomViewContext context, boolean success) {
        if (current == null || !current.equals(context)) return false;
        if (success) {
            pending = null;
            replace(null);
        }
        return true;
    }

    public static boolean change(RoomViewContext previous, RoomViewContext next, long sequence) {
        if (sequence <= lastChange || !Objects.equals(previous, current) || Objects.equals(previous, next)) return false;
        if (next != null && (!belongsToViewer(next) || retired.contains(next))) return false;
        lastChange = sequence;
        // A committed transfer can spend multiple ticks outside either room while recovery finishes.
        if (!(transferSubmitted() && previous != null && next == null)) pending = null;
        replace(next);
        return true;
    }

    public static boolean accept(RoomViewFrame frame, String stream) {
        if (frame == null || current == null || !current.equals(frame.context())) return false;
        if (frame.sequence() <= lastFrame.getOrDefault(stream, -1L)) return false;
        lastFrame.put(stream, frame.sequence());
        return true;
    }

    public static void clear() {
        viewer = null;
        current = null;
        pending = null;
        lastChange = -1;
        lastFrame.clear();
        retired.clear();
        seenServerTransfers.clear();
    }

    private static boolean belongsToViewer(RoomViewContext context) {
        return viewer != null && context != null && viewer.equals(context.viewer());
    }

    private static void replace(RoomViewContext next) {
        if (Objects.equals(current, next)) return;
        if (current != null) retired.add(current);
        current = next;
        lastFrame.clear();
        seenServerTransfers.clear();
    }
}
