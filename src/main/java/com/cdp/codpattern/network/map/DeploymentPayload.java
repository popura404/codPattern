package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentView;
import com.cdp.codpattern.app.match.model.RoomId;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Detached V2 values. Every length is unsigned and bounded before allocating the corresponding collection. */
public final class DeploymentPayload {
    private static final int VERSION = 1;
    // Discriminator, two UUIDs, sequence, longest action with length, offset, total, digest.
    static final int MAX_ELEMENT = DeploymentFrame.LIMIT - (1 + 32 + 8 + 65 + 8 + 32);
    private static final int POSITION_BYTES = 3 * Integer.BYTES;
    private static final int MAX_TEXT = 512;
    private static final int MAX_KEY = 128;

    private DeploymentPayload() {}

    public static byte[] pack(int max, Consumer<FriendlyByteBuf> write) {
        if (max < 0) throw new IllegalArgumentException("Invalid payload budget");
        var buf = new FriendlyByteBuf(Unpooled.buffer(Math.min(max, 1024), max));
        try {
            write.accept(buf);
            return ByteBufUtil.getBytes(buf, 0, buf.writerIndex(), true);
        } finally {
            buf.release();
        }
    }

    /** Decoders must be side-effect free. Only act on the returned value after the trailing byte check. */
    public static <T> T unpack(byte[] bytes, int max, Function<FriendlyByteBuf, T> read) {
        if (bytes.length > max) throw new IllegalArgumentException("Oversize payload");
        var buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes).asReadOnly());
        try {
            T value = read.apply(buf);
            if (buf.isReadable()) throw new IllegalArgumentException("Trailing deployment data");
            return value;
        } catch (IndexOutOfBoundsException | DecoderException malformed) {
            throw new IllegalArgumentException("Malformed deployment payload", malformed);
        } finally {
            buf.release();
        }
    }

    public static byte[] encode(DeploymentView view) {
        var room = view.room();
        int size = 1 + 2 * POSITION_BYTES + 2 + keySize(room.gameType()) + keySize(room.mapName())
                + keySize(view.revision()) + keySize(view.fingerprint()) + keySize(view.dimension())
                + textSize(view.blocked(), MAX_TEXT);
        var sizes = new int[view.elements().size()];
        for (int i = 0; i < sizes.length; i++) {
            size += sizes[i] = elementSize(view.elements().get(i));
            if (size > DeploymentFrame.MAX_SNAPSHOT) throw new IndexOutOfBoundsException("Snapshot too large");
        }
        return pack(size, buf -> {
            buf.writeByte(VERSION);
            writeText(buf, room.gameType());
            writeText(buf, room.mapName());
            writeText(buf, view.revision());
            writeText(buf, view.fingerprint());
            writeText(buf, view.dimension());
            position(buf, view.first());
            position(buf, view.second());
            writeText(buf, view.blocked());
            buf.writeShort(sizes.length);
            for (int i = 0; i < sizes.length; i++) writeElement(buf, view.elements().get(i), sizes[i]);
        });
    }

    public static DeploymentView decode(byte[] bytes) {
        return unpack(bytes, DeploymentFrame.MAX_SNAPSHOT, buf -> {
            if (buf.readUnsignedByte() != VERSION) throw new IllegalArgumentException("Unsupported deployment view");
            String mode = key(buf), map = key(buf);
            var room = RoomId.of(mode, map);
            if (!room.gameType().equals(mode) || !room.mapName().equals(map))
                throw new IllegalArgumentException("Noncanonical deployment room");
            String revision = key(buf), fingerprint = key(buf), dimension = key(buf);
            BlockPos first = position(buf), second = position(buf);
            String blocked = text(buf, MAX_TEXT);
            int count = bounded(buf.readUnsignedShort(), 8192);
            var elements = new ArrayList<Element>(count);
            for (int i = 0; i < count; i++) elements.add(readElement(buf));
            return new DeploymentView(room, revision, fingerprint, dimension, first, second, blocked, elements);
        });
    }

    private static int elementSize(Element element) {
        int size = 2 + keySize(element.id()) + keySize(element.layer()) + keySize(element.scope())
                + 2 * Float.BYTES + 2;
        for (String name : element.anchors().keySet()) size += keySize(name) + POSITION_BYTES;
        for (var field : element.fields().entrySet()) {
            size += keySize(field.getKey()) + 2;
            for (String value : field.getValue()) size += textSize(value, MAX_TEXT);
            if (size > MAX_ELEMENT) throw new IndexOutOfBoundsException("Deployment element too large");
        }
        return size;
    }

    public static void writeElement(FriendlyByteBuf buf, Element element) {
        writeElement(buf, element, elementSize(element));
    }

    private static void writeElement(FriendlyByteBuf buf, Element element, int size) {
        buf.writeShort(size - 2);
        writeText(buf, element.id());
        writeText(buf, element.layer());
        writeText(buf, element.scope());
        buf.writeFloat(element.yaw());
        buf.writeFloat(element.pitch());
        buf.writeByte(element.anchors().size());
        element.anchors().forEach((name, pos) -> {
            writeText(buf, name);
            position(buf, pos);
        });
        buf.writeByte(element.fields().size());
        element.fields().forEach((name, values) -> {
            writeText(buf, name);
            buf.writeShort(values.size());
            for (var value : values) writeText(buf, value);
        });
    }

    public static Element readElement(FriendlyByteBuf source) {
        int length = bounded(source.readUnsignedShort(), MAX_ELEMENT - 2);
        if (length > source.readableBytes()) throw new IllegalArgumentException("Incomplete deployment element");
        var buf = new FriendlyByteBuf(source.readSlice(length));
        String id = key(buf), layer = key(buf), scope = key(buf);
        float yaw = buf.readFloat(), pitch = buf.readFloat();
        int count = bounded(buf.readUnsignedByte(), 32);
        var anchors = new LinkedHashMap<String, BlockPos>();
        for (int i = 0; i < count; i++)
            if (anchors.put(key(buf), position(buf)) != null) throw new IllegalArgumentException("Duplicate anchor");
        count = bounded(buf.readUnsignedByte(), 32);
        var fields = new LinkedHashMap<String, List<String>>();
        for (int i = 0; i < count; i++) {
            String name = key(buf);
            int lengthOfField = bounded(buf.readUnsignedShort(), 64 * 8);
            var values = new ArrayList<String>(lengthOfField);
            if (fields.put(name, values) != null) throw new IllegalArgumentException("Duplicate field");
            for (int j = 0; j < lengthOfField; j++) values.add(text(buf, MAX_TEXT));
        }
        if (buf.isReadable()) throw new IllegalArgumentException("Trailing element data");
        return new Element(id, layer, scope, anchors, yaw, pitch, fields);
    }

    private static int bounded(int value, int limit) {
        if (value > limit) throw new IllegalArgumentException("Deployment limit exceeded");
        return value;
    }

    private static int keySize(String key) {
        if (key.isBlank()) throw new IllegalArgumentException("Blank deployment key");
        return textSize(key, MAX_KEY);
    }

    private static int textSize(String value, int maxChars) {
        bounded(value.length(), maxChars);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isSurrogate(c) && (!Character.isHighSurrogate(c) || ++i == value.length()
                    || !Character.isLowSurrogate(value.charAt(i))))
                throw new IllegalArgumentException("Malformed deployment string");
        }
        return 2 + bounded(ByteBufUtil.utf8Bytes(value), MAX_TEXT);
    }

    private static void writeText(FriendlyByteBuf buf, String value) {
        byte[] bytes = value.getBytes(UTF_8);
        buf.writeShort(bytes.length);
        buf.writeBytes(bytes);
    }

    private static String key(FriendlyByteBuf buf) {
        String value = text(buf, MAX_KEY);
        if (value.isBlank()) throw new IllegalArgumentException("Blank deployment key");
        return value;
    }

    private static String text(FriendlyByteBuf buf, int maxChars) {
        int length = bounded(buf.readUnsignedShort(), MAX_TEXT);
        if (length > buf.readableBytes() || !ByteBufUtil.isText(buf, buf.readerIndex(), length, UTF_8))
            throw new IllegalArgumentException("Invalid deployment text");
        String value = buf.readCharSequence(length, UTF_8).toString();
        bounded(value.length(), maxChars);
        return value;
    }

    // Keep the full coordinate range. A packed BlockPos would silently wrap out-of-range input.
    private static void position(FriendlyByteBuf buf, BlockPos pos) {
        buf.writeInt(pos.getX());
        buf.writeInt(pos.getY());
        buf.writeInt(pos.getZ());
    }

    private static BlockPos position(FriendlyByteBuf buf) {
        return new BlockPos(buf.readInt(), buf.readInt(), buf.readInt());
    }
}
