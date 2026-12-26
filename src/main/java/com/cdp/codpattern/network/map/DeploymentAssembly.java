package com.cdp.codpattern.network.map;

import java.util.Arrays;

/** One strictly contiguous transfer. The owner resets on a new selection or session. */
public final class DeploymentAssembly {
    public static final int TIMEOUT = 160;
    private DeploymentFrame first;
    private byte[] buffer;
    private int received, started;

    public byte[] accept(DeploymentFrame frame, int tick, int maxBytes) {
        expire(tick);
        if (frame.total() > maxBytes || frame.offset() != received || first != null && !sameTransfer(frame)) {
            reset();
            throw new IllegalArgumentException("Unexpected deployment fragment");
        }
        if (first == null) {
            first = frame;
            started = tick;
            buffer = frame.bytes();
        } else {
            int end = received + frame.size();
            if (end > buffer.length) buffer = Arrays.copyOf(buffer, Math.min(frame.total(), buffer.length * 2));
            frame.copyTo(buffer);
        }
        received += frame.size();
        if (received < frame.total()) return null;
        byte[] data = buffer;
        reset();
        if (!DeploymentFrame.digest(data).equals(frame.digest()))
            throw new IllegalArgumentException("Deployment checksum mismatch");
        return data;
    }

    private boolean sameTransfer(DeploymentFrame frame) {
        return first.session().equals(frame.session()) && first.operation().equals(frame.operation())
                && first.sequence() == frame.sequence() && first.action().equals(frame.action())
                && first.total() == frame.total() && first.digest().equals(frame.digest());
    }

    public void expire(int tick) {
        if (first != null && tick - started >= TIMEOUT) reset();
    }

    public void reset() {
        first = null;
        buffer = null;
        received = 0;
    }
}
