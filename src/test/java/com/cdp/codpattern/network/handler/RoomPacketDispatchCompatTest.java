package com.cdp.codpattern.network.handler;

import net.minecraft.util.thread.ReentrantBlockableEventLoop;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public final class RoomPacketDispatchCompatTest {
    private static final class ClientLoop extends ReentrantBlockableEventLoop<Runnable> {
        private final Thread owner = Thread.currentThread();

        ClientLoop() { super("room-packet-test"); }
        @Override protected Runnable wrapRunnable(Runnable task) { return task; }
        @Override protected boolean shouldRun(Runnable task) { return true; }
        @Override protected Thread getRunningThread() { return owner; }
        void drain() { runAllTasks(); }
    }

    public static void main(String[] args) throws InterruptedException {
        var loop = new ClientLoop();
        List<String> events = new ArrayList<>();
        // Forge can deliver all three packets in one client task drain after the second player readies.
        loop.tell(() -> ClientPacketHandler.applyRoomPacket(loop, () -> events.add("WAITING")));
        loop.tell(() -> ClientPacketHandler.applyRoomPacket(loop, () -> events.add("START_VOTE")));
        loop.tell(() -> events.add("open confirmation"));
        loop.drain();
        if (!events.equals(List.of("WAITING", "START_VOTE", "open confirmation"))) {
            throw new AssertionError("An earlier snapshot overtook the live vote dialog: " + events);
        }

        // A later resolution closes that vote before another room establishes its own presentation.
        events.clear();
        loop.tell(() -> ClientPacketHandler.applyRoomPacket(loop, () -> events.add("close resolved vote")));
        loop.tell(() -> events.add("enter next room"));
        loop.drain();
        if (!events.equals(List.of("close resolved vote", "enter next room"))) {
            throw new AssertionError("The old room mutated the new room's presentation: " + events);
        }

        var appliedOn = new AtomicReference<Thread>();
        var worker = new Thread(() -> ClientPacketHandler.applyRoomPacket(loop,
                () -> appliedOn.set(Thread.currentThread())), "room-packet-worker");
        worker.start();
        worker.join();
        if (appliedOn.get() != null) throw new AssertionError("Room data was applied on the worker");
        loop.drain();
        if (appliedOn.get() != Thread.currentThread()) throw new AssertionError("Client dispatch was lost");
        System.out.println("PASS room packet dispatch order and client-thread ownership");
    }
}
