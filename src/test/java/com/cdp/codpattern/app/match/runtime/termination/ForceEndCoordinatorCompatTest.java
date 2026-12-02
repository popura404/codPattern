package com.cdp.codpattern.app.match.runtime.termination;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.result.ModeOperationResult;
import com.cdp.codpattern.app.match.runtime.lease.ModeMapLeaseRegistry;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Fault injection against the actual coordinator and durable ledger, without a Minecraft client. */
public final class ForceEndCoordinatorCompatTest {
    static final RoomId ROOM = RoomId.of("fixture", "termination");
    public static void main(String[] args) throws Exception {
        orderAndDuplicate(); modeFailuresCannotSkipSharedRecovery(); sharedFailuresAreIndependent();
        staleAndReentrant(); persistenceFailureStillRecovers(); restartNeverReplaysSettlement();
        oldLeaseCannotReleaseNewMatch(); restartDuringPresentation(); restartProtectedRooms(); upgradeLegacyLedger();
        System.out.println("PASS force-end coordinator: 10 fault/identity/persistence scenarios");
    }
    static ForceEndContext context(ForceEndCoordinator.State s) {
        return new ForceEndContext(ROOM, s.generation, UUID.randomUUID(), "console", "ADMIN_FORCE_END");
    }
    static final class Handler implements ModeForceEndHandler {
        final List<String> calls; String fail;
        Handler(List<String> calls, String fail) { this.calls=calls; this.fail=fail; }
        ModeOperationResult<Void> run(String stage) {
            calls.add(stage);
            if (stage.equals(fail)) throw new IllegalStateException("injected " + stage);
            return ModeOperationResult.success(null);
        }
        public ModeOperationResult<Void> stop(ForceEndContext c) { return run("stop"); }
        public ModeOperationResult<Void> settle(ForceEndContext c) { return run("settlement"); }
        public ModeOperationResult<Void> cleanup(ForceEndContext c) { return run("cleanup"); }
    }
    static void orderAndDuplicate() {
        var coordinator = new ForceEndCoordinator(); var s = new ForceEndCoordinator.State();
        var calls = new ArrayList<String>(); var h = new Handler(calls, ""); var c=context(s);
        var report=coordinator.execute(s,c,h,()->calls.add("entities"),()->calls.add("players"),()->{});
        require(s.terminated && s.complete && report.outcome()==ForceEndCoordinator.Outcome.COMPLETED,"completion");
        require(calls.equals(List.of("stop","settlement","cleanup","entities","players")),"stage order");
        coordinator.execute(s,c,h,()->calls.add("bad"),()->calls.add("bad"),()->{});
        require(calls.size()==5,"duplicate has no effects");
    }
    static void modeFailuresCannotSkipSharedRecovery() {
        for (String stage:List.of("stop","settlement","cleanup")) {
            var s=new ForceEndCoordinator.State(); var calls=new ArrayList<String>(); var h=new Handler(calls,stage);
            var coordinator=new ForceEndCoordinator(); var c=context(s);
            coordinator.execute(s,c,h,()->calls.add("entities"),()->calls.add("players"),()->{});
            require(s.terminated && calls.containsAll(List.of("cleanup","entities","players")),"independent recovery after "+stage);
            require(s.complete==stage.equals("settlement"),"required failures keep room closed");
            long settlements=calls.stream().filter("settlement"::equals).count(); h.fail="";
            coordinator.execute(s,c,h,()->{},()->{},()->{});
            require(s.complete,"retry completes required stages");
            require(settlements==calls.stream().filter("settlement"::equals).count(),"retry never repeats uncertain settlement");
        }
    }
    static void sharedFailuresAreIndependent() {
        var s=new ForceEndCoordinator.State(); var players=new AtomicInteger(); var c=context(s);
        var coordinator=new ForceEndCoordinator(); var h=new Handler(new ArrayList<>(),"");
        coordinator.execute(s,c,h,()->{throw new IllegalStateException("unloaded entity");},players::incrementAndGet,()->{});
        require(players.get()==1 && !s.complete && s.failures.containsKey("entities"),"entity failure must not trap players");
        coordinator.execute(s,c,h,()->{},()->{throw new IllegalStateException("teleport failed");},()->{});
        require(!s.complete && s.failures.containsKey("players") && !s.failures.containsKey("entities"),"accurate retry state");
        coordinator.execute(s,c,h,()->{},()->{},()->{}); require(s.complete,"eventual recovery");
    }
    static void staleAndReentrant() {
        var s=new ForceEndCoordinator.State(); var coordinator=new ForceEndCoordinator(); var calls=new ArrayList<String>();
        var h=new Handler(calls,""); var stale=context(new ForceEndCoordinator.State());
        require(coordinator.execute(s,stale,h,()->{},()->{},()->{}).outcome()==ForceEndCoordinator.Outcome.STALE,"stale rejected");
        require(!s.terminated && calls.isEmpty(),"stale request cannot mutate state");
        var c=context(s);
        coordinator.execute(s,c,h,()->{
            require(s.terminated,"termination authority precedes callbacks");
            require(coordinator.execute(s,c,h,()->{},()->{},()->{}).outcome()==ForceEndCoordinator.Outcome.IN_PROGRESS,"reentrant request isolated");
        },()->{},()->{});
    }
    static void persistenceFailureStillRecovers() {
        var s=new ForceEndCoordinator.State(); var calls=new ArrayList<String>();
        new ForceEndCoordinator().execute(s,context(s),new Handler(calls,""),()->calls.add("entities"),()->calls.add("players"),
                ()->{throw new java.io.IOException("disk full");});
        require(s.terminated && !s.complete && !calls.contains("settlement"),"persistence failure stays pending without settlement");
        require(calls.containsAll(List.of("cleanup","entities","players")),"disk error cannot skip emergency recovery");
        require(s.failures.containsKey("persistence"),"durability failure visible");
    }
    static void restartNeverReplaysSettlement() throws Exception {
        var directory=Files.createTempDirectory("room-recovery-test-"); var path=directory.resolve("recovery.json");
        try {
            var store=new RoomRecoveryStore(path); var data=new RoomRecoveryStore.Data();
            var state=new ForceEndCoordinator.State(); state.active=true; data.rooms.put(ROOM.encode(),state);
            var c=context(state); var calls=new ArrayList<String>(); var h=new Handler(calls, "cleanup");
            new ForceEndCoordinator().execute(state,c,h,()->{},()->{},()->store.write(data));
            var restored=store.read(); var previous=restored.rooms.get(ROOM.encode());
            require(previous.terminated && previous.settlementAttempted && !previous.complete,"restart retains termination and pending work");
            previous.resumeAfterRestart();
            var resumed = previous.context(ROOM);
            require(c.operationId().equals(resumed.operationId()) && c.generation().equals(resumed.generation()), "same operation");
            require("ADMIN_FORCE_END".equals(resumed.reason()) && "console".equals(resumed.actor()), "original admin retained");
            require("SERVER_RECOVERY".equals(resumed.triggerReason()) && "server".equals(resumed.triggerActor()), "restart trigger");
            h.fail=""; calls.clear();
            new ForceEndCoordinator().execute(previous,resumed,h,()->{},()->{},()->store.write(restored));
            require(previous.complete && !calls.contains("settlement"),"restart resumes cleanup without another result");
            Files.writeString(path,"{bad json");
            try {store.read();throw new AssertionError("corrupt ledger accepted");} catch(java.io.IOException expected) { }
        } finally { Files.deleteIfExists(path); Files.deleteIfExists(directory); }
    }
    static void restartDuringPresentation() {
        var state = new ForceEndCoordinator.State();
        state.active = true;
        var coordinator = new ForceEndCoordinator();
        var exports = new AtomicInteger();
        coordinator.settleNormally(state, exports::incrementAndGet, () -> {});
        var originalId = state.operationId;
        require(!state.terminated && state.settled && originalId != null, "result accepted before display closes");
        state.startCleanup("Alice", "ADMIN_FORCE_END");
        state.resumeAfterRestart();
        var resumed = state.context(ROOM);
        require("NORMAL_END".equals(resumed.reason()) && "server".equals(resumed.actor()), "original natural result");
        require("ADMIN_FORCE_END".equals(resumed.cleanupReason()) && "Alice".equals(resumed.cleanupActor()), "admin closed the display");
        require("SERVER_RECOVERY".equals(resumed.triggerReason()) && originalId.equals(resumed.operationId()), "restarted same operation");
        var calls = new ArrayList<String>();
        coordinator.execute(state, resumed, new Handler(calls, ""), () -> {}, () -> {}, () -> {});
        require(exports.get() == 1 && !calls.contains("settlement") && state.complete, "export not repeated");

        var emergency = new ForceEndCoordinator.State();
        Runnable delegated = () -> coordinator.settleNormally(emergency, exports::incrementAndGet, () -> {});
        coordinator.execute(emergency, context(emergency), new ModeForceEndHandler() {
            public ModeOperationResult<Void> stop(ForceEndContext context) { delegated.run(); return ModeOperationResult.success(null); }
            public ModeOperationResult<Void> settle(ForceEndContext context) {
                delegated.run();
                delegated.run();
                return ModeOperationResult.success(null);
            }
            public ModeOperationResult<Void> cleanup(ForceEndContext context) { delegated.run(); return ModeOperationResult.success(null); }
        }, () -> {}, () -> {}, () -> {});
        require(exports.get() == 2, "only the first delegated callback inside settlement exports");
    }

    static void restartProtectedRooms() throws Exception {
        var directory = Files.createTempDirectory("protected-rooms-");
        var path = directory.resolve("recovery.json");
        try {
            var store = new RoomRecoveryStore(path);
            var data = new RoomRecoveryStore.Data();
            for (String name : List.of("lobby", "playing", "closed", "idle")) {
                var state = new ForceEndCoordinator.State();
                state.active = !name.equals("idle");
                if (name.equals("closed")) {
                    state.startCleanup("server", "NORMAL_END");
                    state.complete = true;
                }
                data.rooms.put(RoomId.of("fixture", name).encode(), state);
            }
            store.write(data);
            var loaded = store.read();
            loaded.rooms.values().forEach(ForceEndCoordinator.State::resumeAfterRestart);
            store.write(loaded);
            var recovered = store.read();
            var operations = new HashSet<UUID>();
            for (String name : List.of("lobby", "playing", "closed", "idle")) {
                var room = RoomId.of("fixture", name);
                var state = recovered.rooms.get(room.encode());
                require(data.rooms.get(room.encode()).generation.equals(state.generation), "restart retains " + name + " generation");
                if (name.equals("closed") || name.equals("idle")) {
                    require(!state.resumedAfterRestart && state.complete == name.equals("closed"), "completed or idle unaffected");
                } else {
                    var context = state.context(room);
                    require(state.terminated && "SERVER_RECOVERY".equals(context.reason()) && "server".equals(context.actor()), "unended " + name);
                    require(operations.add(context.operationId()) && context.operationId() != null, "room-specific operation");
                }
            }
        } finally { Files.deleteIfExists(path); Files.deleteIfExists(directory); }
    }

    static void upgradeLegacyLedger() throws Exception {
        var directory = Files.createTempDirectory("v1-room-recovery-");
        var path = directory.resolve("recovery.json");
        try {
            var store = new RoomRecoveryStore(path);
            var operation = UUID.randomUUID();
            var generation = UUID.randomUUID();
            for (String oldReason : List.of("ADMIN_FORCE_END", "SERVER_RECOVERY", "NORMAL_END", "named-admin", "lobby", "result")) {
                boolean closing = !oldReason.equals("lobby") && !oldReason.equals("result");
                var room = RoomId.of("fixture", "legacy");
                var actualReason = List.of("named-admin", "lobby", "result").contains(oldReason) ? "ADMIN_FORCE_END" : oldReason;
                var actor = oldReason.equals("named-admin") ? "Alice" : "server";
                String fixture = """
                        {"version":1,"rooms":{"%s":{"generation":"%s","active":true,"terminated":%s,
                        "settlementAttempted":%s,"reason":"%s","actor":"%s","operationId":%s}},
                        "players":{},"entities":{}}
                        """.formatted(room.encode(), generation, closing, !oldReason.equals("lobby"), actualReason, actor,
                        closing ? "\"" + operation + "\"" : "null");
                Files.writeString(path, fixture);
                var upgraded = store.read();
                var state = upgraded.rooms.get(room.encode());
                require(upgraded.version == 2 && generation.equals(state.generation), "v1 upgraded");
                if (closing) require(operation.equals(state.operationId), "v1 operation retained");
                String expected = switch (oldReason) {
                    case "lobby" -> "SERVER_RECOVERY";
                    case "result", "NORMAL_END" -> "NORMAL_END";
                    case "named-admin" -> "ADMIN_FORCE_END";
                    default -> "UNKNOWN";
                };
                state.resumeAfterRestart();
                require(expected.equals(state.reason), "v1 origin " + oldReason);
                if (expected.equals("UNKNOWN")) require("UNKNOWN".equals(state.actor), "unproven actor not reported");
                store.write(upgraded);
                require(state.operationId.equals(store.read().rooms.get(room.encode()).operationId), "v2 can read migrated operation");
            }
        } finally { Files.deleteIfExists(path); Files.deleteIfExists(directory); }
    }
    static void oldLeaseCannotReleaseNewMatch() {
        var leases=new ModeMapLeaseRegistry(); var key=new ModeMapLeaseRegistry.LeaseKey("fixture","arena");
        var old=leases.acquire(key,"match-A").lease();
        require(!leases.acquire(key,"match-B").acquired(),"overlapping occupancy rejected");
        require(leases.release(old),"release A"); var newer=leases.acquire(key,"match-B").lease();
        require(!leases.release(old) && leases.current(key).orElseThrow().equals(newer),"old release cannot affect new match");
    }
    static void require(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
}
