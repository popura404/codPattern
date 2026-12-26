package com.cdp.codpattern.network.map;

import net.minecraft.network.FriendlyByteBuf;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** V2 transport. Two fixed, single-byte Forge discriminators share this wire format.
 * The final payload occupies all remaining bytes, with its length derived from the header. */
public record DeploymentFrame(UUID session, UUID operation, long sequence, String action,
                              int offset, int total, String digest, byte[] bytes) {
    public static final int LIMIT = 24 * 1024;
    public static final int MAX_UPLOAD = 2 * 1024 * 1024;
    public static final int MAX_SNAPSHOT = 4 * 1024 * 1024;
    private static final int HEADER = 1 + 16 + 16 + 8 + 1 + 4 + 4 + 32;
    private static final Pattern ACTION = Pattern.compile("[a-zA-Z0-9_.:-]{1,64}");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    public DeploymentFrame {
        Objects.requireNonNull(session);
        Objects.requireNonNull(operation);
        if (sequence <= 0 || !ACTION.matcher(action).matches() || !DIGEST.matcher(digest).matches()
                || bytes.length != length(action, offset, total, MAX_SNAPSHOT))
            throw new IllegalArgumentException("Invalid deployment frame");
        bytes = bytes.clone();
    }

    @Override public byte[] bytes() { return bytes.clone(); }
    public int size() { return bytes.length; }
    public int wireSize() { return HEADER + action.length() + bytes.length; }
    void copyTo(byte[] destination) { System.arraycopy(bytes, 0, destination, offset, bytes.length); }

    public static List<DeploymentFrame> split(UUID session, UUID operation, long sequence, String action, byte[] payload) {
        if (payload.length > MAX_SNAPSHOT || !ACTION.matcher(action).matches() || sequence <= 0)
            throw new IllegalArgumentException("Invalid deployment payload");
        var frames = new ArrayList<DeploymentFrame>();
        String hash = digest(payload);
        int offset = 0;
        do {
            int end = offset + length(action, offset, payload.length, MAX_SNAPSHOT);
            frames.add(new DeploymentFrame(session, operation, sequence, action, offset, payload.length, hash,
                    Arrays.copyOfRange(payload, offset, end)));
            offset = end;
        } while (offset < payload.length);
        return List.copyOf(frames);
    }

    private static int length(String action, int offset, int total, int limit) {
        int capacity = LIMIT - HEADER - action.length();
        if (total < 0 || total > limit || offset < 0 || offset % capacity != 0
                || (total == 0 ? offset != 0 : offset >= total))
            throw new IllegalArgumentException("Invalid deployment offset or total");
        return Math.min(capacity, total - offset);
    }

    public static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(session);
        buf.writeUUID(operation);
        buf.writeLong(sequence);
        buf.writeByte(action.length());
        buf.writeBytes(action.getBytes(StandardCharsets.US_ASCII));
        buf.writeInt(offset);
        buf.writeInt(total);
        buf.writeBytes(HexFormat.of().parseHex(digest));
        buf.writeBytes(bytes);
    }

    public static DeploymentFrame decode(FriendlyByteBuf buf, int limit) {
        int n = buf.readableBytes();
        if (n < HEADER || n >= LIMIT || limit < 0 || limit > MAX_SNAPSHOT)
            throw new IllegalArgumentException("Invalid deployment frame length");
        UUID session = buf.readUUID(), operation = buf.readUUID();
        long sequence = buf.readLong();
        int size = buf.readUnsignedByte();
        if (size == 0 || size > 64 || n < HEADER - 1 + size || sequence <= 0)
            throw new IllegalArgumentException("Invalid deployment header");
        String action = buf.readCharSequence(size, StandardCharsets.US_ASCII).toString();
        int offset = buf.readInt(), total = buf.readInt();
        int remaining = length(action, offset, total, limit);
        if (!ACTION.matcher(action).matches() || buf.readableBytes() != 32 + remaining)
            throw new IllegalArgumentException("Incomplete or trailing deployment data");
        byte[] hash = new byte[32], payload = new byte[remaining];
        buf.readBytes(hash);
        buf.readBytes(payload);
        return new DeploymentFrame(session, operation, sequence, action, offset, total,
                HexFormat.of().formatHex(hash), payload);
    }
}
