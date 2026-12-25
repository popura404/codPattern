package com.cdp.codpattern.verification;

import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.DeploymentPage;
import com.cdp.codpattern.network.map.LegacyToolBinding;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Wire sizes exclude the Forge transport frame. No level, connection or renderer is required. */
final class DeploymentTransportChecks {
    private static final RoomId ROOM = RoomId.of("teamdeathmatch", "北港-テスト");
    private static final UUID SESSION = UUID.randomUUID();
    private static final String WORLD = "minecraft:overworld";

    private DeploymentTransportChecks() { }

    static void verify() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (var action : MapToolRequest.Action.values()) {
                for (var source : ToolSource.values()) {
                    var request = new MapToolRequest(action, SESSION, 128, ToolKind.DEPLOYMENT,
                            source, action == MapToolRequest.Action.READ ? ROOM : null);
                    buffer.clear();
                    request.encode(buffer);
                    if (!request.equals(MapToolRequest.decode(buffer))) throw new AssertionError("tool request mismatch");
                    buffer.clear();
                    request.encode(buffer);
                    buffer.writeByte(1);
                    reject(() -> MapToolRequest.decode(buffer));
                }
            }
            reject(() -> new MapToolRequest(MapToolRequest.Action.OPEN, SESSION, 0, ToolKind.DEPLOYMENT, ToolSource.KEY, null));
            reject(() -> new MapToolRequest(MapToolRequest.Action.READ, SESSION, 1, ToolKind.DEPLOYMENT, ToolSource.KEY, null));
            reject(() -> new MapToolRequest(MapToolRequest.Action.CLOSE, SESSION, 1, ToolKind.DEPLOYMENT, ToolSource.KEY, ROOM));
            var binding = new LegacyToolBinding(SESSION, 8, ROOM, "revision", "kortac", SpawnPointKind.INITIAL);
            buffer.clear();
            binding.encode(buffer);
            if (!binding.equals(LegacyToolBinding.decode(buffer))) throw new AssertionError("binding mismatch");
            buffer.clear();
            binding.encode(buffer);
            buffer.writeByte(5);
            reject(() -> LegacyToolBinding.decode(buffer));
            reject(() -> new LegacyToolBinding(SESSION, 9, ROOM, "version", "spectator", SpawnPointKind.INITIAL));
            for (int count : new int[]{0, 50, 128, 129, 500, 2000, DeploymentSnapshot.MAX_POINTS}) {
                roundTrip(buffer, count);
            }
            buffer.clear();
            buffer.writeZero(DeploymentPage.LIMIT + 1);
            reject(() -> DeploymentPage.decode(buffer));
            reject(() -> MapToolRequest.decode(buffer));
            reject(() -> new DeploymentSnapshot.Point(0, "kortac", SpawnPointKind.INITIAL, WORLD, BlockPos.ZERO, Float.NaN, 0));
        } finally {
            buffer.release();
        }
    }

    private static void roundTrip(FriendlyByteBuf buffer, int count) {
        var data = new ArrayList<DeploymentSnapshot.Point>();
        for (int i = 0; i < count; i++) {
            data.add(new DeploymentSnapshot.Point(i, "kortac", SpawnPointKind.DYNAMIC_CANDIDATE,
                    WORLD, new BlockPos(-22, 65, i), 17.5F, -16.25F));
        }
        var snapshot = new DeploymentSnapshot(ROOM, "revision", WORLD, new BlockPos(-40, 0, 0),
                new BlockPos(10, 100, count + 1), List.of("kortac", "specgru"), data, "occupied", true);
        var pages = DeploymentPage.split(SESSION, 456, snapshot);
        var assembled = new ArrayList<DeploymentSnapshot.Point>();
        int bytes = 0;
        for (var page : pages) {
            buffer.clear();
            page.encode(buffer);
            bytes += buffer.readableBytes();
            if (buffer.readableBytes() > DeploymentPage.LIMIT || page.points().size() > 128
                    || page.offset() != assembled.size() || page.total() != count
                    || (page.header() != null) != (page.offset() == 0)) throw new AssertionError("page boundary");
            var decoded = DeploymentPage.decode(buffer);
            if (!page.equals(decoded)) throw new AssertionError("page mismatch");
            assembled.addAll(decoded.points());
            buffer.clear();
            page.encode(buffer);
            buffer.writeByte(1);
            reject(() -> DeploymentPage.decode(buffer));
        }
        if (pages.isEmpty() || !assembled.equals(data) || !pages.get(0).header().endConfigured()
                || !pages.get(0).header().teams().equals(snapshot.teams())) throw new AssertionError("broken page chain");
        System.out.printf("deployment %d points, %d pages, %d B%n", count, pages.size(), bytes);
    }

    private static void reject(Runnable malformed) {
        try {
            malformed.run();
            throw new AssertionError("malformed packet accepted");
        } catch (IllegalArgumentException expected) {
            // Rejection must precede dispatch or partial application.
        }
    }
}
