package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Entry;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet.Layer;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.DeploymentRange;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot.Point;
import com.cdp.codpattern.app.match.deployment.DeploymentWrites;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Each request has exactly one representation split at fixed byte boundaries. */
public record DeploymentUpload(UUID session, UUID operation, long sequence, int offset, int total, byte[] bytes) {
    public static final int MAX_BYTES = 2 * 1024 * 1024;
    public static final int CHUNK = DeploymentPage.LIMIT - 64;

    public DeploymentUpload {
        if (total <= 0 || total > MAX_BYTES || offset < 0 || offset >= total || offset % CHUNK != 0
                || sequence <= 0 || bytes.length != Math.min(CHUNK, total - offset))
            throw new IllegalArgumentException("Invalid deployment fragment");
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(session);
        buf.writeUUID(operation);
        buf.writeVarLong(sequence);
        buf.writeVarInt(offset);
        buf.writeVarInt(total);
        buf.writeByteArray(bytes);
    }

    public static DeploymentUpload decode(FriendlyByteBuf buf) {
        if (buf.readableBytes() > DeploymentPage.LIMIT) throw new IllegalArgumentException("Oversize deployment fragment");
        var value = new DeploymentUpload(buf.readUUID(), buf.readUUID(), buf.readVarLong(),
                buf.readVarInt(), buf.readVarInt(), buf.readByteArray(CHUNK));
        if (buf.isReadable()) throw new IllegalArgumentException("Trailing fragment data");
        return value;
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        var player = ctx.get().getSender();
        if (player != null) DeploymentWrites.receive(player, this);
        ctx.get().setPacketHandled(true);
    }

    public static List<DeploymentUpload> split(UUID session, UUID op, long sequence, DeploymentChangeSet change) {
        var buf = new FriendlyByteBuf(Unpooled.buffer(512, MAX_BYTES));
        try {
            MapAdminData.writeRoom(buf, change.room());
            buf.writeUtf(change.revision(), 128);
            var range = change.range();
            buf.writeBoolean(range != null);
            if (range != null) {
                if (!range.validate().isEmpty()) throw new IllegalArgumentException("Invalid bounds");
                buf.writeBlockPos(range.first());
                buf.writeBlockPos(range.second());
                buf.writeBoolean(range.firstHit() != null);
                if (range.firstHit() != null) DeploymentWire.writeHit(buf, range.firstHit());
                buf.writeBoolean(range.secondHit() != null);
                if (range.secondHit() != null) DeploymentWire.writeHit(buf, range.secondHit());
            }
            buf.writeVarInt(change.layers().size());
            for (var layer : change.layers()) {
                buf.writeUtf(layer.team(), 64);
                buf.writeEnum(layer.kind());
                buf.writeVarInt(layer.points().size());
                for (var entry : layer.points()) {
                    var p = entry.point();
                    if (!layer.team().equals(p.team()) || layer.kind() != p.kind())
                        throw new IllegalArgumentException("Mismatched layer");
                    buf.writeInt(p.source());
                    buf.writeUtf(p.dimension(), 128);
                    buf.writeBlockPos(p.pos());
                    buf.writeFloat(p.yaw());
                    buf.writeFloat(p.pitch());
                    buf.writeBoolean(entry.hit() != null);
                    if (entry.hit() != null) DeploymentWire.writeHit(buf, entry.hit());
                }
            }
            int length = buf.readableBytes();
            var fragments = new ArrayList<DeploymentUpload>();
            while (buf.isReadable()) {
                int start = buf.readerIndex();
                var bytes = new byte[Math.min(CHUNK, buf.readableBytes())];
                buf.readBytes(bytes);
                fragments.add(new DeploymentUpload(session, op, sequence, start, length, bytes));
            }
            return fragments;
        } finally {
            buf.release();
        }
    }

    public static DeploymentChangeSet unpack(byte[] bytes) {
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("Oversize deployment");
        var buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            var room = MapAdminData.readRoom(buf);
            var revision = buf.readUtf(128);
            var range = buf.readBoolean() ? new DeploymentRange(buf.readBlockPos(), buf.readBlockPos(),
                    buf.readBoolean() ? DeploymentWire.readHit(buf) : null,
                    buf.readBoolean() ? DeploymentWire.readHit(buf) : null) : null;
            int count = buf.readVarInt();
            if (count < 0 || count > DeploymentSnapshot.MAX_TEAMS * 2)
                throw new IllegalArgumentException("Too many layers");
            var layers = new ArrayList<Layer>(count);
            int remaining = DeploymentSnapshot.MAX_POINTS;
            for (int i = 0; i < count; i++) {
                var team = buf.readUtf(64);
                var kind = buf.readEnum(SpawnPointKind.class);
                int size = buf.readVarInt();
                if (size < 0 || size > remaining || size > buf.readableBytes() / 22)
                    throw new IllegalArgumentException("Invalid layer size");
                remaining -= size;
                var points = new ArrayList<Entry>(size);
                for (int n = 0; n < size; n++) {
                    var point = new Point(buf.readInt(), team, kind, buf.readUtf(128), buf.readBlockPos(),
                            buf.readFloat(), buf.readFloat());
                    points.add(new Entry(point, buf.readBoolean() ? DeploymentWire.readHit(buf) : null));
                }
                layers.add(new Layer(team, kind, points));
            }
            if (buf.isReadable()) throw new IllegalArgumentException("Trailing deployment bytes");
            return new DeploymentChangeSet(room, revision, layers, range);
        } finally {
            buf.release();
        }
    }
}
