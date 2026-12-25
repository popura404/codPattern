package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.handler.ClientPacketBridge;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Only the first frame has the roster and bounds. No page is applied before the complete chain arrives. */
public record DeploymentPage(UUID session, long sequence, RoomId room, int offset, int total,
                             Header header, List<Point> points) {
    public record Header(String revision, String dimension, BlockPos first, BlockPos second,
                         List<String> teams, String blocked, boolean endConfigured) {
        public Header { teams = List.copyOf(teams); }
    }
    public static final int LIMIT = 24 * 1024;
    private static final int PAGE = 128;

    public DeploymentPage {
        points = List.copyOf(points);
        if (sequence < 1 || total < 0 || total > 8192 || offset < 0 || offset > total || points.size() > PAGE
                || (offset == 0) != (header != null) || offset + points.size() > total || (total > 0 && points.isEmpty()))
            throw new IllegalArgumentException("Invalid deployment page");
    }

    public static List<DeploymentPage> split(UUID session, long sequence, DeploymentSnapshot map) {
        var header = new Header(map.revision(), map.dimension(), map.first(), map.second(), map.teams(),
                map.blocked(), map.endConfigured());
        var pages = new ArrayList<DeploymentPage>();
        int total = map.points().size();
        int offset = 0;
        do {
            int end = offset, budget = offset == 0 ? 12_000 : 22_000;
            while (end < total && end - offset < PAGE) {
                var p = map.points().get(end);
                int bound = 32 + io.netty.buffer.ByteBufUtil.utf8Bytes(p.team())
                        + io.netty.buffer.ByteBufUtil.utf8Bytes(p.dimension());
                if (bound > budget) break;
                budget -= bound;
                end++;
            }
            pages.add(new DeploymentPage(session, sequence, map.room(), offset, total,
                    offset == 0 ? header : null, map.points().subList(offset, end)));
            offset = end;
        } while (offset < total);
        return List.copyOf(pages);
    }

    public void encode(FriendlyByteBuf buf) {
        int start = buf.writerIndex();
        buf.writeUUID(session);
        buf.writeVarLong(sequence);
        MapAdminData.writeRoom(buf, room);
        buf.writeVarInt(offset);
        buf.writeVarInt(total);
        if (header != null) {
            buf.writeUtf(header.revision(), 128);
            buf.writeUtf(header.dimension(), 128);
            buf.writeBlockPos(header.first());
            buf.writeBlockPos(header.second());
            buf.writeVarInt(header.teams().size());
            header.teams().forEach(team -> buf.writeUtf(team, 64));
            buf.writeUtf(header.blocked(), 128);
            buf.writeBoolean(header.endConfigured());
        }
        buf.writeVarInt(points.size());
        for (var point : points) {
            buf.writeVarInt(point.source());
            buf.writeUtf(point.team(), 64);
            buf.writeEnum(point.kind());
            buf.writeUtf(point.dimension(), 128);
            buf.writeBlockPos(point.pos());
            buf.writeFloat(point.yaw());
            buf.writeFloat(point.pitch());
        }
        if (buf.writerIndex() - start > LIMIT) throw new IllegalArgumentException("Oversize page");
    }

    public static DeploymentPage decode(FriendlyByteBuf buf) {
        if (buf.readableBytes() > LIMIT) throw new IllegalArgumentException("Oversize page");
        var session = buf.readUUID();
        long sequence = buf.readVarLong();
        var room = MapAdminData.readRoom(buf);
        int offset = buf.readVarInt(), total = buf.readVarInt();
        Header header = null;
        if (offset == 0) {
            String revision = buf.readUtf(128), dimension = buf.readUtf(128);
            var first = buf.readBlockPos();
            var second = buf.readBlockPos();
            int count = buf.readVarInt();
            if (count < 0 || count > 128) throw new IllegalArgumentException("Invalid roster");
            var teams = new ArrayList<String>(count);
            for (int i = 0; i < count; i++) teams.add(buf.readUtf(64));
            header = new Header(revision, dimension, first, second, teams, buf.readUtf(128), buf.readBoolean());
        }
        int count = buf.readVarInt();
        if (count < 0 || count > PAGE) throw new IllegalArgumentException("Invalid point count");
        var points = new ArrayList<Point>(count);
        for (int i = 0; i < count; ++i) {
            int source = buf.readVarInt();
            if (source < 0 || source >= 8192) throw new IllegalArgumentException("Invalid point source");
            points.add(new Point(source, buf.readUtf(64), buf.readEnum(SpawnPointKind.class), buf.readUtf(128),
                    buf.readBlockPos(), buf.readFloat(), buf.readFloat()));
        }
        if (buf.isReadable()) throw new IllegalArgumentException("Trailing data");
        return new DeploymentPage(session, sequence, room, offset, total, header, points);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ClientPacketBridge.deploymentPage(ctx.get().getNetworkManager(), this);
        ctx.get().setPacketHandled(true);
    }
}
