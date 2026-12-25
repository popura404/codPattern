package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.network.map.DeploymentUpload;

import java.util.Arrays;
import java.util.UUID;

/** One bounded, ordered transfer per session. No map write or allocation of a full map on the first fragment. */
final class DeploymentFragments {
    private UUID op;
    private long seq;
    private int total, size, started;
    private byte[] bytes;

    void expire(int now) {
        if (bytes != null && now - started >= 160) reset();
    }

    void reset() {
        bytes = null;
        op = null;
        size = 0;
    }

    byte[] accept(DeploymentUpload f, int now) {
        expire(now);
        if (bytes == null || f.sequence() > seq && f.offset() == 0) {
            reset();
            if (f.offset() != 0) throw new IllegalArgumentException("Missing deployment start");
            op = f.operation();
            seq = f.sequence();
            started = now;
            total = f.total();
            bytes = new byte[f.bytes().length];
        }
        int end = f.offset() + f.bytes().length;
        if (!op.equals(f.operation()) || seq != f.sequence() || total != f.total() || f.offset() > size
                || f.offset() < size && !Arrays.equals(bytes, f.offset(), end, f.bytes(), 0, f.bytes().length)) {
            reset();
            throw new IllegalArgumentException("Conflicting deployment fragment");
        }
        if (end > bytes.length) bytes = Arrays.copyOf(bytes, Math.min(total, bytes.length * 2));
        System.arraycopy(f.bytes(), 0, bytes, f.offset(), f.bytes().length);
        size = Math.max(size, end);
        if (size != total) return null;
        byte[] complete = bytes;
        reset();
        return complete;
    }
}
