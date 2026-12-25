package com.cdp.codpattern.client.gui.map;

import com.cdp.codpattern.app.match.management.MapDeletionCoordinator;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.MapAdminData;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Repeatable in-process wire workload. Does not measure Forge framing, FPS or tick time. */
public final class MapCatalogWireTest {
    public static void main(String[] args) {
        for (int count : new int[]{1, 32, 33, 256}) measure(count);
    }

    private static void measure(int count) {
        var session = UUID.randomUUID();
        var modes = List.of(new MapAdminData.ModeRow("frontline", "ftl"),
                new MapAdminData.ModeRow("teamdeathmatch", "tdm"));
        var rows = new ArrayList<MapAdminData.MapRow>();
        for (int i = 0; i < count; i++) {
            var mode = modes.get(i % 2);
            var room = new RoomId(mode.id(), "北港-" + i / 2);
            rows.add(new MapAdminData.MapRow(room, mode.displayNameKey(), "idle", true, true, ""));
        }
        var pages = new ArrayList<MapAdminResponsePacket>();
        for (int start = 0; start < count; start += 32) {
            var req = MapAdminRequestPacket.list(session, start + 1, start, 37);
            pages.add(MapAdminResponsePacket.list(req, modes, rows.subList(start, Math.min(start + 32, count)),
                    count, 37, 1));
        }
        var target = rows.get(0).roomId();
        var task = new MapDeletionCoordinator.View(UUID.randomUUID(), target,
                MapDeletionCoordinator.Stage.RECONFIRM_REQUIRED, "restart", 2, 1, 0, 1, 0);
        pages.set(0, pages.get(0).withDeletion(task));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            long[] nanos = new long[500];
            int bytes = 0;
            for (int run = -150; run < nanos.length; ++run) {
                long begin = System.nanoTime();
                buffer.clear();
                for (var page : pages) page.encode(buffer);
                bytes = buffer.readableBytes();
                for (var page : pages)
                    if (!page.equals(MapAdminResponsePacket.decode(buffer))) throw new AssertionError("catalog mismatch");
                if (buffer.isReadable()) throw new AssertionError("unexpected bytes");
                if (run >= 0) nanos[run] = System.nanoTime() - begin;
            }
            Arrays.sort(nanos);
            System.out.printf("catalog %d maps %d pages %d B, codec P50/P95/P99 %d/%d/%d us%n",
                    count, pages.size(), bytes, nanos[249]/1000, nanos[474]/1000, nanos[494]/1000);
        } finally {
            buffer.release();
        }
    }
}
