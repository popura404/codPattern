package com.cdp.codpattern.app.match.service;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.app.match.GameModeRuntimeRegistry;
import com.cdp.codpattern.app.match.ModeRoomBackedMap;
import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.model.RoomViewFrame;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchCoreGateway;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.network.match.ModeRuntimeStatePacket;
import com.cdp.codpattern.network.match.RoomViewChangePacket;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.*;
import java.util.function.Supplier;

/** Server-thread membership and presentation ordering, scoped to the actual player connection. */
@Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ServerRoomViews {
    public record Source(long sequence, RoomId room, UUID generation, Map<UUID, RoomViewContext> audience) { }
    private record Entry(RoomViewContext view, long admittedAt) { }
    private record PublishedVote(RoomViewFrame frame, String voteId) { }
    private record Dialog(long created, RoomViewFrame frame) { }

    private static final Map<ServerPlayer, Entry> members = new IdentityHashMap<>();
    private static final Map<ServerPlayer, PublishedVote> publishedVotes = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Dialog> dialogs = new IdentityHashMap<>();
    // The public snapshot record keeps its original Java shape and value equality. Identity-weak keys
    // let old addons build snapshots now and wrap them in a packet later without reassigning their origin.
    private static final Map<ModeRuntimeStateSnapshot, Source> snapshotOrigins =
            new com.google.common.collect.MapMaker().weakKeys().makeMap();
    private static final Map<ServerPlayer, List<Runnable>> pending = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Long> joinSequences = new IdentityHashMap<>();
    private static final Set<ServerPlayer> firstSync = Collections.newSetFromMap(new IdentityHashMap<>());
    private static RoomId producingRoom;
    private static long sequence;

    private ServerRoomViews() { }

    public static void captureSnapshot(ModeRuntimeStateSnapshot snapshot, String roomKey) {
        Source origin = source(roomKey);
        if (origin != null) snapshotOrigins.put(snapshot, origin);
    }

    public static Source snapshotOrigin(ModeRuntimeStateSnapshot snapshot) { return snapshotOrigins.get(snapshot); }

    public static void copySnapshotOrigin(ModeRuntimeStateSnapshot previous, ModeRuntimeStateSnapshot next) {
        Source origin = snapshotOrigins.get(previous);
        if (origin == null) snapshotOrigins.remove(next);
        else snapshotOrigins.put(next, origin);
    }

    public static void withRoom(RoomId room, Runnable work) {
        RoomId previous = producingRoom;
        producingRoom = room;
        try { work.run(); } finally { producingRoom = previous; }
    }

    /** Retain the producing generations before the packet can be queued, reused or delayed by an addon. */
    public static Source source(String key) {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread()) return null;
        var recovery = RoomTerminationService.get(server);
        if (key == null) {
            if (producingRoom != null) return source(producingRoom.encode());
            // Older HUD constructors have no room argument. Freeze the connection identities now so that
            // a delayed send cannot acquire a membership that did not exist when the producer ran.
            Map<UUID, RoomViewContext> audience = new HashMap<>();
            members.forEach((player, entry) -> {
                var view = entry.view();
                audience.put(view.viewer(), new RoomViewContext(view.viewer(), view.room(), recovery.generation(view.room()), view.membership()));
            });
            return new Source(++sequence, null, null, Map.copyOf(audience));
        }
        if (key.isBlank()) return null;
        if (key.contains("|")) {
            RoomId room = RoomId.decode(key);
            return new Source(++sequence, room, recovery.generation(room), Map.of());
        }
        // Legacy vote constructors carry only a map name. The room action supplies the type when available.
        RoomId room = producingRoom;
        if (room == null || !room.mapName().equals(key)) {
            if (!FPSMCore.initialized()) return null;
            var candidates = FPSMCore.getInstance().registeredMaps().stream().filter(map -> key.equals(map.getMapName()))
                    .map(RoomTerminationService::id).limit(2).toList();
            if (candidates.size() != 1) return null;
            room = candidates.get(0);
        }
        return new Source(++sequence, room, recovery.generation(room), Map.of());
    }

    public static RoomViewFrame frame(ServerPlayer player, Source source) {
        if (source == null || !player.server.isSameThread()) return null;
        Entry entry = members.get(player);
        if (entry == null || source.sequence() < entry.admittedAt()) return null;
        RoomId room = source.room();
        UUID expected = source.generation();
        if (room == null) {
            var captured = source.audience().get(player.getUUID());
            if (captured == null || !captured.membership().equals(entry.view().membership())) return null;
            room = captured.room();
            expected = captured.generation();
        }
        if (!room.equals(entry.view().room())) return null;
        UUID generation = RoomTerminationService.get(player.server).generation(entry.view().room());
        if (!generation.equals(expected)) return null;
        if (!generation.equals(entry.view().generation())) {
            admitted(player, entry.view().room());
            entry = members.get(player);
        }
        return new RoomViewFrame(entry.view(), source.sequence());
    }

    public static RoomViewContext current(ServerPlayer player) {
        Entry entry = members.get(player);
        return entry == null ? null : entry.view();
    }

    public static RoomViewFrame runtimeFrame(ServerPlayer player, Source source, ModeRuntimeStateSnapshot snapshot) {
        var frame = frame(player, source);
        if (frame == null) return null;
        var previous = publishedVotes.get(player);
        if (previous == null || !previous.frame().context().equals(frame.context()) || previous.frame().sequence() < frame.sequence()) {
            var vote = snapshot.playerValues().get("startVoteId");
            publishedVotes.put(player, new PublishedVote(frame, vote == null ? "" : vote.value()));
        }
        return frame;
    }

    public static RoomViewFrame voteFrame(ServerPlayer player, Source source, long voteId) {
        var frame = frame(player, source);
        if (frame == null) return null;
        var state = publishedVotes.get(player);
        boolean followsSnapshot = state != null && state.frame().context().equals(frame.context())
                && state.frame().sequence() >= frame.sequence();
        // Some legacy modes construct the dialog first, then publish START_VOTE, then send the dialog.
        // Only the matching, already-published vote can follow the newer snapshot in that sequence.
        if (followsSnapshot && !state.voteId().equals(Long.toString(voteId))) return null;
        Dialog previous = dialogs.get(player);
        if (previous != null && previous.frame().context().equals(frame.context())) {
            if (source.sequence() < previous.created()) return null;
            if (source.sequence() == previous.created()) return previous.frame();
        }
        var ordered = followsSnapshot ? new RoomViewFrame(frame.context(), ++sequence) : frame;
        dialogs.put(player, new Dialog(source.sequence(), ordered));
        return ordered;
    }

    public static boolean accepts(ServerPlayer player, RoomViewContext requested) {
        RoomViewContext actual = refresh(player);
        if (requested != null && requested.equals(actual)) return true;
        player.sendSystemMessage(Component.translatable("message.codpattern.room.stale_action"));
        return false;
    }

    public static boolean acceptsJoin(ServerPlayer player, RoomViewContext previous, long sequence) {
        if (sequence <= joinSequences.getOrDefault(player, 0L)) return false;
        joinSequences.put(player, sequence);
        return Objects.equals(previous, refresh(player));
    }

    public static RoomViewContext refresh(ServerPlayer player) {
        var room = registeredRoom(player);
        if (room.isPresent()) admitted(player, room.get().id());
        else if (members.containsKey(player)) departed(player, current(player).room());
        return current(player);
    }

    /** A reconnecting mode can restore its own team and immediately request a fresh roster. */
    public static boolean prepareRosterPublication(ServerPlayer player, String roomKey) {
        if (!player.server.isSameThread() || player.server.getPlayerList().getPlayer(player.getUUID()) != player) return false;
        var room = registeredRoom(player);
        if (room.isEmpty() || !room.get().id().encode().equals(roomKey)) return false;
        admitted(player, room.get().id());
        return true;
    }

    private static Optional<FPSMCore.RegisteredRoom> registeredRoom(ServerPlayer player) {
        if (!FPSMCore.initialized()) return Optional.empty();
        return FPSMCore.getInstance().registeredRoomOf(player)
                .filter(room -> ServerMapStorage.canUse(room.id().gameType()))
                .filter(room -> room.map() instanceof ModeRoomBackedMap || GameModeRuntimeRegistry.find(room.id().gameType()).isPresent());
    }

    public static void admitted(ServerPlayer player, RoomId room) {
        var previous = members.get(player);
        UUID generation = RoomTerminationService.get(player.server).generation(room);
        boolean sameRoom = previous != null && previous.view().room().equals(room);
        if (sameRoom && previous.view().generation().equals(generation)) return;
        long serial = ++sequence;
        var view = new RoomViewContext(player.getUUID(), room, generation,
                sameRoom ? previous.view().membership() : UUID.randomUUID());
        members.put(player, new Entry(view, sameRoom ? previous.admittedAt() : serial));
        firstSync.add(player);
        if (!pending.containsKey(player)) sendChange(player, previous == null ? null : previous.view(), view);
    }

    public static void departed(ServerPlayer player, RoomId room) {
        var previous = current(player);
        if (previous == null || !previous.room().equals(room)) return;
        members.remove(player);
        publishedVotes.remove(player);
        dialogs.remove(player);
        firstSync.remove(player);
        if (!pending.containsKey(player)) sendChange(player, previous, null);
    }

    private static void sendChange(ServerPlayer player, RoomViewContext before, RoomViewContext after) {
        ModNetworkChannel.sendToPlayer(new RoomViewChangePacket(before, after, ++sequence), player);
    }

    /** Admission callbacks can publish roster/state before the request handler sends its acknowledgement. */
    public static void request(ServerPlayer player, Supplier<Boolean> applyAndAcknowledge) {
        var before = current(player);
        List<Runnable> deferred = new ArrayList<>();
        pending.put(player, deferred);
        boolean acknowledged = false;
        try {
            acknowledged = applyAndAcknowledge.get();
        } finally {
            pending.remove(player);
            var after = current(player);
            if (!acknowledged && !Objects.equals(before, after)) sendChange(player, before, after);
            deferred.forEach(Runnable::run);
            if (after != null && acknowledged) publishInitial(player);
        }
    }

    public static void deliver(ServerPlayer player, RoomViewFrame frame, Runnable send) {
        List<Runnable> deferred = pending.get(player);
        if (deferred == null) send.run();
        else deferred.add(() -> { if (frame.context().equals(current(player))) send.run(); });
    }

    private static void publishInitial(ServerPlayer player) {
        firstSync.remove(player);
        var view = current(player);
        if (view == null) return;
        registeredRoom(player).filter(room -> room.id().equals(view.room())).ifPresent(room -> {
            com.cdp.codpattern.compat.fpsmatch.RoomTickDispatch.run(room.map(), "initial_view", generation ->
                    FpsMatchCoreGateway.roomHandle(room.map()).ifPresent(handle -> {
                        handle.rosterPort().ifPresent(port -> port.requestRosterResync(player));
                        handle.runtimeStatePort().ifPresent(port -> {
                            var snapshot = port.runtimeStateSnapshot(player);
                            if (snapshot != null) ModNetworkChannel.sendToPlayer(new ModeRuntimeStatePacket(snapshot), player);
                        });
                    }));
        });
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        // A custom login, eviction or admin command may bypass the default GUI handler.
        if (player.tickCount % 10 == 0) refresh(player);
        if (firstSync.contains(player)) publishInitial(player);
    }

    @SubscribeEvent
    public static void cloned(PlayerEvent.Clone event) {
        if (!(event.getOriginal() instanceof ServerPlayer previous) || !(event.getEntity() instanceof ServerPlayer next)) return;
        // Respawning replaces the entity on the same connection. Keep its confirmed view and request ordering.
        transfer(members, previous, next);
        transfer(publishedVotes, previous, next);
        transfer(dialogs, previous, next);
        transfer(joinSequences, previous, next);
        firstSync.remove(previous);
        if (members.containsKey(next)) firstSync.add(next);
    }

    private static <T> void transfer(Map<ServerPlayer, T> states, ServerPlayer previous, ServerPlayer next) {
        T data = states.remove(previous);
        if (data != null) states.put(next, data);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            members.remove(player);
            publishedVotes.remove(player);
            dialogs.remove(player);
            firstSync.remove(player);
            pending.remove(player);
            joinSequences.remove(player);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        members.clear();
        publishedVotes.clear();
        dialogs.clear();
        snapshotOrigins.clear();
        pending.clear();
        joinSequences.clear();
        firstSync.clear();
    }
}
