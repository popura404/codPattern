package com.cdp.codpattern.app.match.runtime.roster;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.match.RoomRosterDelta;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class RoomRosterSyncCoordinatorCompatTest {
    private static final UUID PLAYER = new UUID(0L, 1L);
    private static final UUID SECOND = new UUID(0L, 2L);

    private RoomRosterSyncCoordinatorCompatTest() {
    }

    public static void main(String[] args) {
        deltaModePreservesVersionBootstrapAndCadence();
        sameMillisecondUpdatesRecoverAfterDroppedDelta();
        revertingWithinFlushWindowDropsOnlyTheRevertedChange();
        resyncReadsLiveStateAndEstablishesBaseline();
        newRecipientNeverStartsWithDelta();
        fullPublicationsIncludeNewViewersOnce();
        sharedAudiencePreservesReconnectAndTeamSwitch();
        lastDepartureDiscardsPendingState();
        fullOnlyModePreservesRecipientPolicySeparation();
        System.out.println("PASS room roster sync coordinator compat");
    }

    private static void sameMillisecondUpdatesRecoverAfterDroppedDelta() {
        var source = new MutableSource();
        source.recipients.add("one");
        source.ids.put("one", PLAYER);
        source.authorized.add("one");
        var publisher = new RecordingPublisher();
        var sync = new RoomRosterSyncCoordinator<>(source, publisher,
                RoomRosterSyncCoordinator.Settings.deltaEnabled(150L, 7000L), () -> 1000L);
        source.snapshot.put("blue", List.of(player(PLAYER, false, 50)));
        sync.synchronize(true);
        int receivedVersion = publisher.last().version;

        source.snapshot.put("blue", List.of(player(PLAYER, true, 50)));
        sync.synchronize(true);
        require(publisher.last().kind.equals("delta") && publisher.last().version == 2,
                "tick publishes readiness immediately even if the millisecond has not changed");
        // Lose v2 in transit. Applying only the ping change in v3 would leave readiness stale.
        source.snapshot.put("blue", List.of(player(PLAYER, true, 350)));
        sync.synchronize(true);
        Event gap = publisher.last();
        require(gap.kind.equals("delta") && gap.version == receivedVersion + 2
                        && gap.updates.get(0).changedMask() == RoomRosterDelta.CHANGE_PING_BUCKET,
                "a second same-millisecond change must carry its own version and mask");

        sync.requestResync("one");
        require(publisher.last().kind.equals("full") && publisher.last().version == 4
                        && publisher.lastFull.equals(source.snapshot), "resync includes both live changes");
        receivedVersion = publisher.last().version;
        source.snapshot.put("blue", List.of(player(PLAYER, false, 350)));
        sync.synchronize(true);
        Event resumed = publisher.last();
        require(resumed.kind.equals("delta") && resumed.version == receivedVersion + 1
                        && resumed.updates.get(0).changedMask() == RoomRosterDelta.CHANGE_READY
                        && resumed.updates.get(0).snapshot().equals(source.snapshot.get("blue").get(0)),
                "the first delta following recovery must match the new baseline");
    }

    private static void lastDepartureDiscardsPendingState() {
        var source = new MutableSource();
        var publisher = new RecordingPublisher();
        var sync = new RoomRosterSyncCoordinator<>(source, publisher,
                RoomRosterSyncCoordinator.Settings.deltaEnabled(150L, 7000L), () -> 1000L);
        var audience = Map.of(PLAYER, "one");
        source.snapshot.put("a", List.of(player(PLAYER, false, 50)));
        sync.synchronize(true, audience);
        source.snapshot.put("a", List.of(player(PLAYER, true, 50)));
        sync.synchronize(false, audience);
        sync.clearAudience();
        require(sync.version() == 1 && source.snapshotReads == 2 && publisher.events.size() == 1,
                "empty reset must not read, send or advance");
        sync.requestPreview("outside");
        require(publisher.last().kind.equals("preview") && sync.version() == 1,
                "previews stay available without a live audience");
        sync.synchronize(true, audience);
        require(publisher.last().kind.equals("full") && sync.version() == 2 && publisher.lastFull.equals(source.snapshot),
                "same UUID returning after the room emptied must receive a fresh full snapshot");
    }

    private static void revertingWithinFlushWindowDropsOnlyTheRevertedChange() {
        var source = new MutableSource();
        var publisher = new RecordingPublisher();
        var clock = new AtomicLong(1000L);
        var sync = new RoomRosterSyncCoordinator<>(source, publisher,
                RoomRosterSyncCoordinator.Settings.deltaEnabled(150L, 7000L), clock::get);
        var audience = Map.of(PLAYER, "one");
        var initial = List.of(player(PLAYER, false, 50), player(SECOND, false, 50));
        source.snapshot.put("a", initial);
        sync.synchronize(true, audience);
        clock.set(1020L);
        source.snapshot.put("a", List.of(player(PLAYER, true, 50), initial.get(1)));
        sync.synchronize(false, audience);
        clock.set(1030L);
        source.snapshot.put("a", initial);
        sync.synchronize(false, audience);
        sync.synchronize(true, audience);
        require(publisher.events.size() == 1 && sync.version() == 1,
                "a reverted ready change must not be sent or consume a version");

        source.snapshot.put("a", List.of(player(PLAYER, true, 50), player(SECOND, true, 50)));
        sync.synchronize(false, audience);
        source.snapshot.put("a", List.of(initial.get(0), player(SECOND, true, 50)));
        sync.synchronize(true, audience);
        Event event = publisher.last();
        require(event.version == 2 && event.updates.size() == 1
                        && event.updates.get(0).playerId().equals(SECOND) && event.updates.get(0).snapshot().isReady(),
                "reverting one player preserves the other player's current delta");
    }

    private static void resyncReadsLiveStateAndEstablishesBaseline() {
        var source = new MutableSource();
        source.recipients.add("one");
        source.ids.put("one", PLAYER);
        source.authorized.add("one");
        source.snapshot.put("a", List.of(player(PLAYER, false, 50)));
        var publisher = new RecordingPublisher();
        var sync = new RoomRosterSyncCoordinator<>(source, publisher,
                RoomRosterSyncCoordinator.Settings.deltaEnabled(150L, 7000L), () -> 1000L);
        sync.requestResync("outsider");
        require(publisher.events.isEmpty() && source.snapshotReads == 0, "deny resync before reading the roster");
        sync.requestResync("one");
        require(publisher.lastFull.equals(source.snapshot) && sync.version() == 1,
                "resync before the first tick must send a populated baseline");
        sync.synchronize(true);
        require(publisher.events.size() == 1, "a resynced viewer does not need another bootstrap");
        source.snapshot.put("a", List.of(player(PLAYER, true, 50)));
        sync.requestResync("one");
        sync.synchronize(true);
        require(publisher.lastFull.equals(source.snapshot) && publisher.events.size() == 2 && sync.version() == 2,
                "resync must read the latest values and use them for subsequent comparisons");
    }

    private static void newRecipientNeverStartsWithDelta() {
        for (boolean tick : List.of(false, true)) {
            var source = new MutableSource();
            var publisher = new RecordingPublisher();
            var sync = new RoomRosterSyncCoordinator<>(source, publisher,
                    RoomRosterSyncCoordinator.Settings.deltaEnabled(150L, 7000L), () -> 1000L);
            source.snapshot.put("a", List.of(player(PLAYER, false, 50)));
            sync.synchronize(true, Map.of(PLAYER, "one"));
            source.snapshot.put("a", List.of(player(PLAYER, true, 50)));
            var audience = Map.of(PLAYER, "one", SECOND, "spectator");
            sync.synchronize(tick, audience);
            sync.synchronize(true, audience);
            Event first = publisher.events.get(1);
            require(publisher.events.size() == 2 && first.kind.equals("full") && first.version == 2
                            && Set.copyOf(first.recipients).equals(Set.of("one", "spectator"))
                            && publisher.lastFull.equals(source.snapshot),
                    "a new viewer and a simultaneous change require one current full snapshot");
        }
    }

    private static void fullPublicationsIncludeNewViewersOnce() {
        var source = new MutableSource();
        var publisher = new RecordingPublisher();
        var clock = new AtomicLong(1000L);
        var sync = new RoomRosterSyncCoordinator<>(source, publisher,
                RoomRosterSyncCoordinator.Settings.deltaEnabled(150L, 7000L), clock::get);
        source.snapshot.put("a", List.of(player(PLAYER, false, 50)));
        sync.broadcastFullSnapshot(Map.of(PLAYER, "one"));
        sync.synchronize(true, Map.of(PLAYER, "one"));
        require(publisher.events.size() == 1, "a broadcast establishes the viewer baseline");
        clock.set(8000L);
        sync.synchronize(true, Map.of(PLAYER, "one", SECOND, "two"));
        require(publisher.events.size() == 2 && publisher.last().version == 1
                        && Set.copyOf(publisher.last().recipients).equals(Set.of("one", "two")),
                "calibration includes the new viewer without a duplicate bootstrap");
    }

    private static void sharedAudiencePreservesReconnectAndTeamSwitch() {
        MutableSource source = new MutableSource();
        source.snapshot.put("kortac", List.of(player(PLAYER, false, 50), player(SECOND, false, 50)));
        RecordingPublisher publisher = new RecordingPublisher();
        var coordinator = new RoomRosterSyncCoordinator<>(source, publisher,
                RoomRosterSyncCoordinator.Settings.deltaEnabled(150L, 7000L), () -> 1000L);

        var audience = new LinkedHashMap<UUID, String>();
        audience.put(PLAYER, "one");
        audience.put(SECOND, "two");
        coordinator.synchronize(true, audience);
        require(publisher.last().recipients.equals(List.of("one", "two")),
                "the supplied audience must preserve the packet order");
        audience.remove(SECOND);
        coordinator.synchronize(false, audience);
        audience.put(SECOND, "reconnected");
        coordinator.synchronize(false, audience);
        require(publisher.events.size() == 2 && publisher.last().version == 1
                        && publisher.last().recipients.equals(List.of("reconnected")),
                "only the returning recipient should bootstrap, even when the caller reuses its map");

        source.snapshot.put("kortac", List.of(player(PLAYER, true, 50), player(SECOND, false, 50)));
        coordinator.synchronize(false, audience);
        source.snapshot.put("kortac", List.of(player(PLAYER, true, 50)));
        source.snapshot.put("specgru", List.of(player(SECOND, false, 50)));
        coordinator.synchronize(true, audience);
        coordinator.synchronize(true, audience);
        require(publisher.events.size() == 3 && publisher.last().kind.equals("full") && publisher.last().version == 2,
                "a team switch must discard any pending player deltas and send a single full update");
        coordinator.broadcastFullSnapshot(audience);
        require(publisher.last().version == 2 && publisher.last().recipients.equals(List.of("one", "reconnected"))
                        && source.audienceReads == 0,
                "a settlement broadcast must reuse the supplied audience and current version");
    }

    private static void deltaModePreservesVersionBootstrapAndCadence() {
        MutableSource source = new MutableSource();
        source.recipients.add("one");
        source.authorized.add("one");
        source.ids.put("one", PLAYER);
        source.snapshot.put("kortac", List.of(player(PLAYER, false, 149)));
        RecordingPublisher publisher = new RecordingPublisher();
        AtomicLong clock = new AtomicLong(1000L);
        RoomRosterSyncCoordinator<String> coordinator = new RoomRosterSyncCoordinator<>(
                source,
                publisher,
                RoomRosterSyncCoordinator.Settings.deltaEnabled(150L, 7000L),
                clock::get);

        coordinator.synchronize(false);
        require(publisher.last().kind.equals("full") && publisher.last().version == 1,
                "first synchronization should publish full version one");

        source.snapshot.put("kortac", List.of(player(PLAYER, true, 150)));
        clock.set(1100L);
        int eventCount = publisher.events.size();
        coordinator.synchronize(false);
        require(publisher.events.size() == eventCount,
                "non-tick synchronization should retain a delta until the 150 ms threshold");
        coordinator.synchronize(true);
        Event delta = publisher.last();
        require(delta.kind.equals("delta") && delta.version == 2,
                "map-tick synchronization should flush a pending delta immediately");
        int expectedMask = RoomRosterDelta.CHANGE_READY | RoomRosterDelta.CHANGE_PING_BUCKET;
        require(delta.updates.get(0).changedMask() == expectedMask,
                "delta should retain ready and ping-bucket mask bits");

        source.recipients.add("two");
        source.authorized.add("two");
        source.ids.put("two", SECOND);
        coordinator.synchronize(true);
        Event bootstrap = publisher.last();
        require(bootstrap.kind.equals("full") && bootstrap.version == 2
                        && bootstrap.recipients.equals(List.of("two")),
                "new recipient should receive a requester-only bootstrap at the current version");

        clock.set(8000L);
        coordinator.synchronize(true);
        Event calibration = publisher.last();
        require(calibration.kind.equals("full") && calibration.version == 2
                        && Set.copyOf(calibration.recipients).equals(Set.of("one", "two")),
                "7000 ms calibration should publish a full snapshot without advancing version");

        source.snapshot.clear();
        source.snapshot.put("specgru", List.of(player(PLAYER, true, 150)));
        clock.set(8100L);
        coordinator.synchronize(true);
        require(publisher.last().kind.equals("full") && publisher.last().version == 3,
                "structural team change should publish a full snapshot and advance version");

        coordinator.requestResync("one");
        require(publisher.last().kind.equals("full") && publisher.last().version == 4
                        && Set.copyOf(publisher.last().recipients).equals(Set.of("one", "two")),
                "authorized TDM-style resync should force a full snapshot to all live recipients");
    }

    private static void fullOnlyModePreservesRecipientPolicySeparation() {
        MutableSource source = new MutableSource();
        source.recipients.add("survivor");
        source.authorized.add("survivor");
        source.ids.put("survivor", PLAYER);
        source.ids.put("outsider", SECOND);
        source.snapshot.put("survivors", List.of(player(PLAYER, false, 50)));
        RecordingPublisher publisher = new RecordingPublisher();
        AtomicInteger externalVersion = new AtomicInteger(7);
        RoomRosterSyncCoordinator<String> coordinator = new RoomRosterSyncCoordinator<>(
                source,
                publisher,
                RoomRosterSyncCoordinator.Settings.fullSnapshotOnly(
                        RoomRosterSyncCoordinator.ResyncDelivery.REQUESTER_ONLY,
                        externalVersion::get),
                () -> 1L);

        coordinator.broadcastFullSnapshot();
        require(publisher.last().kind.equals("full") && publisher.last().version == 7
                        && publisher.last().recipients.equals(List.of("survivor")),
                "full-only broadcast should target online recipients with the existing external version");

        int eventCount = publisher.events.size();
        coordinator.requestResync("outsider");
        require(publisher.events.size() == eventCount,
                "non-member requester should remain unauthorized for live roster resync");
        coordinator.requestPreview("outsider");
        require(publisher.last().kind.equals("preview")
                        && publisher.last().recipients.equals(List.of("outsider")),
                "room preview should remain requester-only without the live-membership gate");
        coordinator.requestResync("survivor");
        require(publisher.last().kind.equals("full")
                        && publisher.last().recipients.equals(List.of("survivor")),
                "authorized full-only resync should reply only to its requester");
        require(publisher.events.stream().noneMatch(event -> event.kind.equals("delta")),
                "full-only mode must never publish a roster delta");
    }

    private static PlayerInfo player(UUID id, boolean ready, int ping) {
        return new PlayerInfo(id, "alpha", ready, 0, 0, 0, true, false, ping);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class MutableSource implements RoomRosterSyncCoordinator.Source<String> {
        private int snapshotReads;
        private int audienceReads;
        private final Map<String, List<PlayerInfo>> snapshot = new LinkedHashMap<>();
        private final List<String> recipients = new ArrayList<>();
        private final Set<String> authorized = new LinkedHashSet<>();
        private final Map<String, UUID> ids = new LinkedHashMap<>();

        @Override
        public String roomKey() {
            return "mode|map";
        }

        @Override
        public Map<String, List<PlayerInfo>> rosterSnapshot() {
            snapshotReads++;
            return snapshot;
        }

        @Override
        public Collection<String> liveRecipients() {
            audienceReads++;
            return recipients;
        }

        @Override
        public UUID recipientId(String recipient) {
            return ids.get(recipient);
        }

        @Override
        public boolean canRequestResync(String requester) {
            return authorized.contains(requester);
        }
    }

    private static final class RecordingPublisher implements RoomRosterSyncCoordinator.Publisher<String> {
        private final List<Event> events = new ArrayList<>();
        private Map<String, List<PlayerInfo>> lastFull = Map.of();

        @Override
        public void publishFull(
                String roomKey,
                int version,
                Map<String, List<PlayerInfo>> snapshot,
                Collection<String> recipients
        ) {
            lastFull = Map.copyOf(snapshot);
            events.add(new Event("full", version, List.copyOf(recipients), List.of()));
        }

        @Override
        public void publishDelta(
                String roomKey,
                int version,
                List<RoomRosterDelta> updates,
                Collection<String> recipients
        ) {
            events.add(new Event("delta", version, List.copyOf(recipients), List.copyOf(updates)));
        }

        @Override
        public void publishPreview(
                String roomKey,
                int version,
                Map<String, List<PlayerInfo>> snapshot,
                String requester
        ) {
            events.add(new Event("preview", version, List.of(requester), List.of()));
        }

        private Event last() {
            return events.get(events.size() - 1);
        }
    }

    private record Event(String kind, int version, List<String> recipients, List<RoomRosterDelta> updates) {
    }
}
