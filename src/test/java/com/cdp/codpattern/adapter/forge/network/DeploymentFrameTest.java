package com.cdp.codpattern.adapter.forge.network;

import com.cdp.codpattern.network.map.DeploymentAssembly;
import com.cdp.codpattern.network.map.DeploymentFrame;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static com.cdp.codpattern.network.map.DeploymentFrame.*;

/** T04. DeploymentBaselineProbe separately exercises the real channel registry. */
public final class DeploymentFrameTest {
    private static final UUID SESSION = new UUID(1, 2), OP = new UUID(3, 4);
    private static int checks;

    private DeploymentFrameTest() {}

    public static void main(String[] args) {
        for (int length : new int[] {0, 1, LIMIT - 1, LIMIT, MAX_UPLOAD, MAX_SNAPSHOT}) roundTrip(length);
        malformed();
        transfers();
        scheduling();
        System.out.println("PASS T04 frame and queue checks: " + checks);
    }

    private static List<DeploymentFrame> pages(byte[] bytes) {
        return split(SESSION, OP, Long.MAX_VALUE, "snapshot", bytes);
    }

    private static void roundTrip(int length) {
        byte[] source = new byte[length];
        new Random(17).nextBytes(source);
        var parts = pages(source);
        var assembly = new DeploymentAssembly();
        int wire = 0;
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (int index = 0; index < parts.size(); index++) {
                var page = parts.get(index);
                buffer.clear();
                page.encode(buffer);
                int frameLength = buffer.readableBytes() + 1;
                check(frameLength == page.wireSize() && frameLength <= LIMIT, "frame exceeds budget");
                wire += frameLength;
                var decoded = decode(buffer, length <= MAX_UPLOAD ? MAX_UPLOAD : MAX_SNAPSHOT);
                check(!buffer.isReadable() && decoded.sequence() == Long.MAX_VALUE
                        && decoded.session().equals(SESSION) && decoded.operation().equals(OP), "header");
                byte[] copy = decoded.bytes();
                if (copy.length > 0) copy[0]++;
                var complete = assembly.accept(decoded, index / 4, MAX_SNAPSHOT);
                check(index == parts.size() - 1 ? Arrays.equals(source, complete) : complete == null,
                        "corrupt or premature publication");
            }
        } finally {
            buffer.release();
        }
        System.out.printf("T04 payload=%d pages=%d channelBytes=%d%n", length, parts.size(), wire);
    }

    private static void malformed() {
        reject(() -> pages(new byte[MAX_SNAPSHOT + 1]));
        reject(() -> split(SESSION, OP, 1, "A".repeat(65), new byte[0]));
        reject(() -> split(SESSION, OP, 0, "snapshot", new byte[1]));
        reject(() -> new DeploymentFrame(SESSION, OP, 1, "read", Integer.MAX_VALUE, 4, digest(new byte[0]), new byte[4]));
        reject(() -> new DeploymentFrame(SESSION, OP, 1, "read", -1, 4, digest(new byte[0]), new byte[4]));
        reject(() -> new DeploymentFrame(SESSION, OP, 1, "read", 0, -1, digest(new byte[0]), new byte[4]));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var sample = pages(new byte[18]).get(0);
            sample.encode(buffer);
            int n = buffer.readableBytes();
            for (int i = 0; i < n; i++) {
                buffer.setIndex(0, i);
                reject(() -> decode(buffer, MAX_UPLOAD));
            }
            buffer.setIndex(0, n);
            buffer.writeByte(0);
            reject(() -> decode(buffer, MAX_UPLOAD));
            buffer.clear();
            buffer.writeZero(LIMIT);
            reject(() -> decode(buffer, MAX_SNAPSHOT));
            buffer.clear();
            pages(new byte[MAX_UPLOAD + 1]).get(0).encode(buffer);
            reject(() -> decode(buffer, MAX_UPLOAD));
            buffer.clear();
            sample.encode(buffer);
            buffer.setByte(40, 255);
            reject(() -> decode(buffer, MAX_UPLOAD));
        } finally {
            buffer.release();
        }
    }

    private static void transfers() {
        var pages = pages(new byte[LIMIT]);
        var first = pages.get(0);
        var second = pages.get(1);
        var assembly = new DeploymentAssembly();
        reject(() -> assembly.accept(second, 0, MAX_UPLOAD));
        reject(() -> assembly.accept(first, 0, LIMIT - 1));
        for (var conflict : List.of(
                first,
                new DeploymentFrame(OP, OP, second.sequence(), "snapshot", second.offset(), LIMIT, second.digest(), second.bytes()),
                new DeploymentFrame(SESSION, SESSION, second.sequence(), "snapshot", second.offset(), LIMIT, second.digest(), second.bytes()),
                new DeploymentFrame(SESSION, OP, 1, "snapshot", second.offset(), LIMIT, second.digest(), second.bytes()),
                new DeploymentFrame(SESSION, OP, second.sequence(), "snapshot", second.offset(), LIMIT, "0".repeat(64), second.bytes()),
                new DeploymentFrame(SESSION, OP, second.sequence(), "catalog2", second.offset(), LIMIT, second.digest(), second.bytes()))) {
            assembly.accept(first, 0, MAX_UPLOAD);
            reject(() -> assembly.accept(conflict, 1, MAX_UPLOAD));
            reject(() -> assembly.accept(second, 2, MAX_UPLOAD));
        }
        byte[] modified = second.bytes();
        modified[0]++;
        var tampered = new DeploymentFrame(SESSION, OP, second.sequence(), "snapshot", second.offset(),
                LIMIT, second.digest(), modified);
        assembly.accept(first, 0, MAX_UPLOAD);
        reject(() -> assembly.accept(tampered, 1, MAX_UPLOAD));
        assembly.accept(first, 0, MAX_UPLOAD);
        assembly.expire(160);
        reject(() -> assembly.accept(second, 160, MAX_UPLOAD));
        assembly.accept(first, 0, MAX_UPLOAD);
        assembly.reset();
        reject(() -> assembly.accept(second, 1, MAX_UPLOAD));
        assembly.accept(first, 0, MAX_UPLOAD);
        check(assembly.accept(second, 159, MAX_UPLOAD).length == LIMIT, "transfer expired early");
    }

    private static void scheduling() {
        var queue = new DeploymentChannel.Outbox<Integer>();
        var parts = pages(new byte[8 * LIMIT]);
        for (int owner = 0; owner < 5; owner++)
            for (var page : parts) check(queue.offer(owner, page, 0), "queue rejected normal load");
        var seen = new HashMap<Integer, Integer>();
        int tick = 0;
        while (!queue.empty()) {
            var sent = new ArrayList<Integer>();
            queue.drain(tick, (owner, page) -> {
                sent.add(owner);
                check(page == parts.get(seen.merge(owner, 1, Integer::sum) - 1), "stream order");
                return true;
            });
            check(sent.size() <= 16 && !sent.isEmpty(), "global rate");
            for (int i = 0; i < 5; i++) check(java.util.Collections.frequency(sent, i) <= 4, "owner rate");
            if (tick == 1) check(sent.get(0) == 4, "round robin starved fifth owner");
            tick++;
        }
        check(seen.size() == 5 && seen.values().stream().allMatch(n -> n == parts.size()), "missing frames");
        var large = pages(new byte[MAX_SNAPSHOT]);
        for (int owner = 0; owner < 8; owner++)
            for (var page : large) check(queue.offer(owner, page, 0), "whole stream should fit");
        check(!queue.offer(9, large.get(0), 0), "global memory cap");
        check(!queue.offer(0, large.get(0), 0), "per-owner cap");
        queue.cancel(1);
        for (var page : large) check(queue.offer(9, page, 0), "cancel did not reclaim memory");
        queue.drain(160, (owner, frame) -> { throw new AssertionError("expired frame sent"); });
        check(queue.empty(), "queue expiry");
        for (var page : parts) queue.offer(0, page, 0);
        queue.drain(1, (owner, frame) -> false);
        check(queue.empty(), "revoked client still queued");
    }

    private static void reject(Runnable request) {
        try {
            request.run();
            throw new AssertionError("invalid frame accepted");
        } catch (IllegalArgumentException expected) {
            checks++;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
