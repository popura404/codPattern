package com.cdp.codpattern.network.map;

import com.cdp.codpattern.network.map.DeploymentHandshake.Capability;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import java.util.*;

public final class DeploymentHandshakeTest {
    public static void main(String[] args) {
        var modes = new ArrayList<Capability>();
        for (int i = 0; i < 128; i++)
            modes.add(new Capability("sample_" + i, "c".repeat(64), EnumSet.allOf(Access.class)));
        var encoded = DeploymentHandshake.encode(modes);
        if (encoded[0] != 2) throw new AssertionError("Wrong negotiation version");
        byte[] old = encoded.clone();
        old[0] = 1;
        reject(() -> DeploymentHandshake.decode(old));
        reject(() -> DeploymentHandshake.decode(new byte[DeploymentHandshake.MAX + 1]));
        // Transport boundary, deliberately synthetic identifiers. Real fingerprints are hexadecimal.
        var full = new ArrayList<Capability>();
        for (int i = 0; i < 128; i++) {
            String name = "界".repeat(127) + (char) (0x4e00 + i);
            String hash = i == 127 ? "界".repeat(11) + "é" + "a".repeat(52) : "界".repeat(18) + "a".repeat(46);
            full.add(new Capability(name, hash, EnumSet.allOf(Access.class)));
        }
        var boundary = DeploymentHandshake.encode(full);
        if (boundary.length != DeploymentHandshake.MAX
                || !DeploymentHandshake.decode(boundary).values().containsAll(full)) throw new AssertionError(boundary.length);
        reject(() -> DeploymentHandshake.decode(Arrays.copyOf(boundary, boundary.length + 1)));
        var read = DeploymentHandshake.decode(encoded);
        if (read.size() != 128 || !read.values().containsAll(modes)) throw new AssertionError();
        reject(() -> DeploymentHandshake.decode(Arrays.copyOf(encoded, encoded.length + 1)));
        reject(() -> DeploymentHandshake.decode(Arrays.copyOf(encoded, encoded.length - 1)));
        reject(() -> DeploymentHandshake.decode(DeploymentHandshake.encode(List.of(modes.get(0), modes.get(0)))));
        for (int at : new int[]{0, 1, 3, 7}) {
            byte[] copy = encoded.clone();
            copy[at] ^= 1;
            reject(() -> DeploymentHandshake.decode(copy));
        }
        modes.add(modes.get(0));
        reject(() -> DeploymentHandshake.encode(modes));
        System.out.println("PASS negotiation, 128 entries " + encoded.length + " bytes, 65536-byte boundary, 11 invalid inputs rejected");
    }

    private static void reject(Runnable input) {
        try { input.run(); throw new AssertionError("Invalid negotiation accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
