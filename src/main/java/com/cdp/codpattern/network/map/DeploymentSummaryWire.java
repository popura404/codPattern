package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary;
import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary.Count;
import io.netty.buffer.ByteBufUtil;
import net.minecraft.network.FriendlyByteBuf;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Coordinate-free V2 detail response. V1 DetailRow retains its original team-only layout. */
public final class DeploymentSummaryWire {
    private static final int VERSION = 1;
    private static final int MAX_ROWS = 8192;
    private static final int MAX_LAYERS = 64;
    private static final int MAX_SCOPE = 128;

    private DeploymentSummaryWire() {}

    public static byte[] encode(DeploymentSummary value) {
        Map<String, Integer> layers = new LinkedHashMap<>();
        var seen = new HashSet<List<String>>();
        for (var row : value.counts()) {
            check(row, seen);
            layers.computeIfAbsent(row.layer(), ignored -> layers.size());
        }
        if (layers.size() > MAX_LAYERS) throw new IllegalArgumentException("Too many summary layers");
        return DeploymentPayload.pack(DeploymentFrame.MAX_SNAPSHOT, buf -> {
            buf.writeByte(VERSION);
            write(buf, value.status());
            buf.writeByte(layers.size());
            layers.keySet().forEach(key -> write(buf, key));
            buf.writeShort(value.counts().size());
            for (var row : value.counts()) {
                buf.writeByte(layers.get(row.layer()));
                write(buf, row.scope());
                buf.writeShort(row.count());
            }
        });
    }

    public static DeploymentSummary decode(byte[] bytes) {
        return DeploymentPayload.unpack(bytes, DeploymentFrame.MAX_SNAPSHOT, buf -> {
            if (buf.readUnsignedByte() != VERSION) throw new IllegalArgumentException("Unsupported summary version");
            String status = read(buf);
            int size = buf.readUnsignedByte();
            if (size > MAX_LAYERS) throw new IllegalArgumentException("Too many summary layers");
            var layers = new ArrayList<String>(size);
            for (int i = 0; i < size; i++) {
                String key = read(buf);
                if (key.isBlank() || layers.contains(key)) throw new IllegalArgumentException("Invalid summary layer");
                layers.add(key);
            }
            int count = buf.readUnsignedShort();
            if (count > MAX_ROWS || count * 6 > buf.readableBytes()) throw new IllegalArgumentException("Invalid row count");
            var rows = new ArrayList<Count>(count);
            var seen = new HashSet<List<String>>();
            int used = 0;
            for (int i = 0; i < count; i++) {
                int index = buf.readUnsignedByte();
                if (index >= size || index > used) throw new IllegalArgumentException("Unknown summary layer");
                if (index == used) used++;
                var row = new Count(layers.get(index), read(buf), buf.readUnsignedShort());
                check(row, seen);
                rows.add(row);
            }
            if (used != size) throw new IllegalArgumentException("Unused summary layer");
            return new DeploymentSummary(rows, status);
        });
    }

    private static void check(Count row, Set<List<String>> seen) {
        if (row.count() > MAX_ROWS || !seen.add(List.of(row.layer(), row.scope())))
            throw new IllegalArgumentException("Invalid summary entry");
    }

    private static void write(FriendlyByteBuf buf, String value) {
        if (value.length() > MAX_SCOPE || !StandardCharsets.UTF_8.newEncoder().canEncode(value))
            throw new IllegalArgumentException("Invalid summary string");
        byte[] data = value.getBytes(StandardCharsets.UTF_8);
        buf.writeShort(data.length);
        buf.writeBytes(data);
    }

    private static String read(FriendlyByteBuf buf) {
        int n = buf.readUnsignedShort();
        if (n > 3 * MAX_SCOPE || n > buf.readableBytes()
                || !ByteBufUtil.isText(buf, buf.readerIndex(), n, StandardCharsets.UTF_8))
            throw new IllegalArgumentException("Invalid summary length or UTF-8");
        String text = buf.readCharSequence(n, StandardCharsets.UTF_8).toString();
        if (text.length() > MAX_SCOPE) throw new IllegalArgumentException("Invalid summary string");
        return text;
    }
}
