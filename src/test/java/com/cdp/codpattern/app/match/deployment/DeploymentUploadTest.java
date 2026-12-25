package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.*;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.DeploymentPage;
import com.cdp.codpattern.network.map.DeploymentUpload;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;

import java.util.*;

import static com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind.*;

public final class DeploymentUploadTest {
    private static final UUID SESSION = UUID.randomUUID(), ID = UUID.randomUUID();

    public static void main(String[] args) {
        for (int count : new int[]{0, 100, 500, 2000, 8192}) verify(count);
        reject(() -> new DeploymentUpload(SESSION, ID, 1, 0, DeploymentUpload.MAX_BYTES + 1, new byte[0]));
        reject(() -> new DeploymentUpload(SESSION, ID, 0, 0, 1, new byte[1]));
        System.out.println("PASS deployment transfer, duplicate fragments, conflict, size and timeout");
    }

    private static void verify(int count) {
        var entries = new ArrayList<Entry>();
        for (int i = 0; i < count; i++) {
            var pos = new BlockPos(i % 100, 64, i / 100);
            var hit = new Hit(pos.getCenter().add(0, 5, 0), new Vec3(0, -1, 0), pos.below(), Direction.UP, "");
            var point = new Point(-1 - i, "kortac", INITIAL, "minecraft:overworld", pos, i % 360, 0);
            entries.add(new Entry(point, hit));
        }
        var changes = new DeploymentChangeSet(RoomId.of("teamdeathmatch", "A"), "1".repeat(64),
                List.of(new Layer("specgru", DYNAMIC_CANDIDATE, List.of()), new Layer("kortac", INITIAL, entries)));
        if (count == 100) changes = new DeploymentChangeSet(changes.room(), changes.revision(), changes.layers(),
                new DeploymentRange(entries.get(0).hit().block(), new BlockPos(48, 90, 25), entries.get(0).hit(), null));
        var parts = DeploymentUpload.split(SESSION, ID, 1, changes);
        var receiver = new DeploymentFragments();
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        int sum = 0;
        try {
            byte[] bytes = null;
            for (int i = 0; i < parts.size(); i++) {
                buf.clear();
                parts.get(i).encode(buf);
                check(buf.readableBytes() <= DeploymentPage.LIMIT);
                sum += buf.readableBytes();
                var part = DeploymentUpload.decode(buf);
                bytes = receiver.accept(part, i);
                check((bytes != null) == (i == parts.size() - 1));
                if (bytes == null) check(receiver.accept(part, i) == null);
            }
            check(changes.equals(DeploymentUpload.unpack(bytes)));
            var trailing = Arrays.copyOf(bytes, bytes.length + 1);
            reject(() -> DeploymentUpload.unpack(trailing));
            System.out.printf("Upload %d points %d frames %d bytes%n", count, parts.size(), sum);
            if (parts.size() > 2) {
                var first = parts.get(0);
                var tampered = first.bytes().clone();
                tampered[0] ^= 1;
                reject(() -> receiver.accept(parts.get(1), 0));
                receiver.accept(first, 0);
                reject(() -> receiver.accept(parts.get(2), 1));
                receiver.accept(first, 2);
                reject(() -> receiver.accept(new DeploymentUpload(SESSION, ID, 1, 0, first.total(), tampered), 3));
                receiver.accept(first, 5);
                reject(() -> receiver.accept(parts.get(1), 165));
            }
        } finally {
            buf.release();
        }
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    private static void reject(Runnable work) {
        try {
            work.run();
            throw new AssertionError("Accepted invalid transfer");
        } catch (IllegalArgumentException expected) {
            // A malformed transfer must be rejected before commit.
        }
    }
}
